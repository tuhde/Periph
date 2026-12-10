//go:build linux && !tinygo

// SSD1327 complete example — Linux host.
//
// 1.5" 128 x 128 16-gray OLED module (SSD1327) on /dev/i2c-N. Wiring: SDA=GPIO2, SCL=GPIO3 (Raspberry Pi), VCC = 3V3;
// address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). Complete use: drawing, bitmaps, partial update, contrast, modes, flip, scroll and sleep.
package main

import (
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3C"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3C) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	lcd, err := display.NewSSD1327Full(conn, 0, 0, 0x00) // Create SSD1327 driver, (conn, width=128, height=128, remap=0x00) → (*SSD1327Full, error)
	if err != nil {
		panic(err)
	}

	lcd.Clear(0)                                                                             // Clear framebuffer, (gray 0..15)
	lcd.Fill(3)                                                                              // Fill framebuffer, (gray 0..15)
	lcd.SetPixel(64, 64, 15)                                                                 // Set pixel, (x, y, gray 0..15)
	println(lcd.GetPixel(64, 64))                                                            // Read framebuffer pixel, (x, y) → gray 0..15
	lcd.DrawLine(0, 0, 127, 127, 15)                                                         // Draw line, (x0, y0, x1, y1, gray)
	lcd.DrawRect(10, 10, 50, 30, 12, false)                                                  // Draw rectangle outline, (x, y, w, h, gray, fill)
	lcd.DrawRect(70, 10, 50, 30, 8, true)                                                    // Draw filled rectangle, (x, y, w, h, gray, fill)
	must(lcd.Blit(10, 60, []byte{0x3C, 0x42, 0x81, 0x81, 0x81, 0x81, 0x42, 0x3C}, 8, 8, 15)) // Copy 1-bpp bitmap, (x, y, data, w, h, gray) → error
	must(lcd.BlitGray(30, 60, []byte{0x10, 0x32, 0x54, 0x76}, 8, 1))                         // Copy 4-bpp bitmap, (x, y, data, w, h) → error
	must(lcd.Show())                                                                         // Send framebuffer to the display, () → error
	lcd.DrawRect(100, 100, 20, 20, 15, true)
	must(lcd.ShowRegion(100, 100, 20, 20)) // Send a window only, (x, y, w, h) → error

	must(lcd.SetContrast(0x40)) // Set contrast, (value 0..255) → error
	must(lcd.SetInvert(true))   // Invert display, (on) → error
	time.Sleep(500 * time.Millisecond)
	must(lcd.SetInvert(false))
	must(lcd.SetAllOn(1)) // Test modes, (mode 0 normal, 1 all GS15, 2 all GS0) → error
	time.Sleep(500 * time.Millisecond)
	must(lcd.SetAllOn(0))
	must(lcd.SetFlip(true, false)) // Mirror the picture, (horizontal, vertical) → error
	time.Sleep(500 * time.Millisecond)
	must(lcd.SetFlip(false, false))
	must(lcd.SetRemap(0x00))                                                             // Raw re-map byte, (value) → error
	must(lcd.SetStartLine(0))                                                            // Display start line, (line 0..127) → error
	must(lcd.SetDisplayOffset(0))                                                        // Display offset, (offset 0..127) → error
	must(lcd.SetMultiplex(128))                                                          // Multiplex ratio, (ratio 16..128) → error
	must(lcd.SetClock(1, 0))                                                             // Clock, (divide 1..16, osc 0..15) → error
	must(lcd.SetPhaseLength(4, 7))                                                       // Phase length, (phase1 1..15, phase2 1..15) → error
	must(lcd.SetSecondPrecharge(false, 4))                                               // Second pre-charge, (enable, period 1..15) → error
	must(lcd.SetPrechargeVoltage(5))                                                     // Pre-charge voltage, (value 0..8) → error
	must(lcd.SetVcomh(5))                                                                // VCOMH level, (value 0..7) → error
	must(lcd.SetGrayTable([]byte{1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28})) // Gray table, (15 strictly increasing widths 1..63, or nil) → error
	must(lcd.SetGrayTable(nil))                                                          // Linear gray table
	must(lcd.SetVddRegulator(true))                                                      // VDD regulator, (internal) → error
	must(lcd.SetExternalVSL(false))                                                      // External VSL, (external) → error
	must(lcd.SetGPIO(2))                                                                 // GPIO pins, (mode 0..3) → error
	must(lcd.SetCommandLock(false))                                                      // Command lock, (lock) → error
	must(lcd.SendCommand(0x84))                                                          // Raw command bytes, (bytes...) → error
	must(lcd.SetDisplay(true))                                                           // Display on/off, (on) → error

	must(lcd.SetScrollHorizontal(true, 0, 127, 0, 0, 63)) // Scroll setup, (right, startRow, endRow, interval 0..7, startCol, endCol) → error
	must(lcd.ScrollStart())                               // Start scrolling, () → error
	time.Sleep(3 * time.Second)
	must(lcd.ScrollStop()) // Stop scrolling and rewrite the RAM, () → error
	must(lcd.Sleep(true))  // Enter sleep, (deep) → error
	time.Sleep(time.Second)
	must(lcd.Wake()) // Leave sleep, () → error
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
