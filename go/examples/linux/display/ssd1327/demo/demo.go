//go:build linux && !tinygo

// SSD1327 demo example — Linux host.
//
// 1.5" 128 x 128 16-gray OLED module (SSD1327) on /dev/i2c-N. Wiring: SDA=GPIO2, SCL=GPIO3 (Raspberry Pi), VCC = 3V3;
// address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI). Demo: 16 gray bars with a border and diagonal, a contrast fade, inverse flashes, a gamma gray table, hardware scroll and sleep.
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

	drawRamp := func() {
		lcd.Clear(0) // Clear framebuffer, (gray 0..15)
		for g := 0; g < 16; g++ {
			lcd.DrawRect(g*8, 0, 8, 128, byte(g), true) // Draw filled rectangle, (x, y, w, h, gray, fill)
		}
		lcd.DrawRect(0, 0, 128, 128, 15, false) // Draw rectangle outline, (x, y, w, h, gray, fill)
		lcd.DrawLine(0, 0, 127, 127, 8)         // Draw line, (x0, y0, x1, y1, gray)
		must(lcd.Show())                        // Send framebuffer to the display, () → error
	}

	// --- 16 vertical gray bars ---
	// Bar g has gray level g, so the ramp shows the whole linear gray-scale table.
	drawRamp()

	// --- Fade the contrast down and back up ---
	for v := 255; v >= 0; v -= 5 {
		must(lcd.SetContrast(byte(v))) // Set contrast, (value 0..255) → error
		time.Sleep(20 * time.Millisecond)
	}
	for v := 0; v <= 255; v += 5 {
		must(lcd.SetContrast(byte(v)))
		time.Sleep(20 * time.Millisecond)
	}

	// --- Flash the inverse display twice ---
	for i := 0; i < 2; i++ {
		must(lcd.SetInvert(true)) // Invert display, (on) → error
		time.Sleep(400 * time.Millisecond)
		must(lcd.SetInvert(false)) // Invert display, (on) → error
		time.Sleep(400 * time.Millisecond)
	}

	// --- Gamma-corrected gray table ---
	// Squared pulse widths make the dark bars darker; the framebuffer is redrawn unchanged.
	gamma := make([]byte, 15)
	for i := range gamma {
		g := i + 1
		gamma[i] = byte(1 + g*g*27/196 + g)
	}
	must(lcd.SetGrayTable(gamma)) // Gray table, (15 strictly increasing widths 1..63, or nil) → error
	drawRamp()
	time.Sleep(2 * time.Second)
	must(lcd.SetGrayTable(nil)) // Gray table, (nil = linear) → error
	drawRamp()

	// --- Hardware horizontal scroll for five seconds ---
	must(lcd.SetScrollHorizontal(true, 0, 127, 0, 0, 63)) // Scroll setup, (right, startRow, endRow, interval 0..7, startCol, endCol) → error
	must(lcd.ScrollStart())                               // Start scrolling, () → error
	time.Sleep(5 * time.Second)
	must(lcd.ScrollStop()) // Stop scrolling and rewrite the RAM, () → error

	// --- Power down ---
	// Deep sleep switches the display and the internal VDD regulator off; the RAM is kept.
	must(lcd.Sleep(true)) // Enter sleep, (deep) → error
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
