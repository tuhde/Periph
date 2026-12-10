//go:build tinygo

// SSD1351 complete example — TinyGo / Raspberry Pi Pico W.
//
// Waveshare 1.5inch RGB OLED. Every Full method.
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CS=GP17, DC=GP20, RST=GP21 (no BUSY line).
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	must(machine.SPI0.Configure(machine.SPIConfig{
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Frequency: 8_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	oled, err := display.NewSSD1351Full(conn, 128, 128, 0x44) // Create SSD1351 driver, (conn, width, height, remap) → (*SSD1351Full, error)
	must(err)

	oled.Clear(display.SSD1351Black)                           // Fill framebuffer, (color)
	oled.Fill(display.SSD1351Blue)                             // Fill framebuffer, (color)
	oled.DrawRect(0, 0, 128, 128, display.SSD1351White, false) // Draw rectangle, (x, y, w, h, color, fill)
	oled.DrawRect(8, 8, 40, 30, display.SSD1351Red, true)      // Draw rectangle, (x, y, w, h, color, fill)
	oled.DrawLine(0, 0, 127, 127, display.SSD1351Green)        // Software line, (x0, y0, x1, y1, color)
	oled.DrawLine(0, 127, 127, 0, display.SSD1351Cyan)         // Software line, (x0, y0, x1, y1, color)
	sprite := make([]byte, 128)
	for i := 0; i < 64; i++ {
		c := display.SSD1351Magenta
		if ((i/8)+(i%8))&1 == 1 {
			c = display.SSD1351Yellow
		}
		sprite[2*i], sprite[2*i+1] = byte(c>>8), byte(c)
	}
	oled.Blit(90, 10, sprite, 8, 8)              // Copy RGB565 bitmap, (x, y, data, w, h)
	oled.SetPixel(64, 64, display.SSD1351White)  // Set one pixel, (x, y, color)
	fmt.Printf("%#04x\n", oled.GetPixel(64, 64)) // Read framebuffer pixel, (x, y) → uint16
	must(oled.Show())                            // Send framebuffer, () → error
	time.Sleep(2 * time.Second)

	oled.Fill(display.SSD1351Black)                           // Fill framebuffer, (color)
	oled.DrawRect(40, 40, 48, 48, display.SSD1351White, true) // Draw rectangle, (x, y, w, h, color, fill)
	must(oled.ShowRegion(32, 32, 64, 64))                     // Send region, (x, y, w, h) → error
	time.Sleep(2 * time.Second)

	must(oled.SetDisplayMode(display.SSD1351ModeInverse)) // Display mode, (mode)
	time.Sleep(1500 * time.Millisecond)
	must(oled.SetDisplayMode(display.SSD1351ModeOn)) // Display mode, (mode)
	time.Sleep(time.Second)
	must(oled.SetDisplayMode(display.SSD1351ModeOff)) // Display mode, (mode)
	time.Sleep(time.Second)
	must(oled.SetDisplayMode(display.SSD1351ModeNormal)) // Display mode, (mode)

	must(oled.SetContrast(0x30, 0x30, 0x30)) // Channel contrast, (a, b, c) 0..255
	time.Sleep(time.Second)
	must(oled.SetContrast(0x8A, 0x51, 0x8A)) // Channel contrast, (a, b, c) 0..255
	must(oled.SetMasterContrast(4))          // Master contrast, (n 1..16) n/16
	time.Sleep(time.Second)
	must(oled.SetMasterContrast(16)) // Master contrast, (n 1..16) n/16

	must(oled.SetFlip(true, false)) // Mirror, (horizontal, vertical)
	must(oled.Show())               // Send framebuffer, () → error
	time.Sleep(1500 * time.Millisecond)
	must(oled.SetFlip(false, false)) // Mirror, (horizontal, vertical)
	must(oled.SetColorOrder(false))  // Colour sequence, (bgr)
	must(oled.Show())                // Send framebuffer, () → error
	time.Sleep(1500 * time.Millisecond)
	must(oled.SetColorOrder(true)) // Colour sequence, (bgr)
	must(oled.SetStartLine(32))    // RAM row shown at COM0, (line 0..127)
	time.Sleep(time.Second)
	must(oled.SetStartLine(0))           // RAM row shown at COM0, (line 0..127)
	must(oled.SetDisplayOffset(0))       // Vertical COM shift, (offset 0..127)
	must(oled.SetMultiplex(128))         // Multiplex ratio, (ratio 16..128)
	must(oled.SetClock(0, 15))           // Clock, (divideCode 0..10, osc 0..15)
	must(oled.SetPhaseLength(2, 8))      // Phase lengths, (phase1, phase2)
	must(oled.SetSecondPrecharge(8))     // Second pre-charge, (period 1..15)
	must(oled.SetPrechargeVoltage(0x17)) // Pre-charge voltage, (value 0..31)
	must(oled.SetVcomh(5))               // VCOMH, (value 0..7)
	must(oled.SetGrayLinear())           // Linear gray table, ()
	must(oled.SetVSL(false))             // VSL source, (internal)
	must(oled.SetVddRegulator(true))     // VDD regulator, (internal)
	must(oled.SetGPIO(0, 0))             // GPIO modes, (gpio0, gpio1)
	must(oled.SetCommandLock(false))     // Command lock, (lock)

	must(oled.ScrollHorizontal(true, 1, 0, 128, 1)) // Scroll setup, (right, columns, startRow, rows, interval 1..3)
	must(oled.ScrollStart())                        // Start scrolling, ()
	time.Sleep(4 * time.Second)
	must(oled.ScrollStop()) // Stop scrolling and redraw RAM, ()

	must(oled.Sleep(false)) // Sleep, (deep)
	time.Sleep(time.Second)
	must(oled.Wake())            // Wake, ()
	must(oled.SendCommand(0xA6)) // Raw command, (command, params...)
	must(oled.DisplayOff())      // Display off, ()
	must(conn.Close())
}
