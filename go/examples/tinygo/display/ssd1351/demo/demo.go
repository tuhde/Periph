//go:build tinygo

// SSD1351 demo example — TinyGo / Raspberry Pi Pico W.
//
// Waveshare 1.5inch RGB OLED. A colour test card: colour bars, gray and RGB ramps, master contrast fade, inverse flashes and a scroll.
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

	// --- Draw the test card into the framebuffer ---
	// Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
	// ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
	// shows that the whole 128 x 128 area is addressed.
	bars := []uint16{display.SSD1351White, display.SSD1351Yellow, display.SSD1351Cyan, display.SSD1351Green,
		display.SSD1351Magenta, display.SSD1351Red, display.SSD1351Blue, display.SSD1351Black}
	oled.Clear(display.SSD1351Black) // Fill framebuffer, (color)
	for x := 0; x < 128; x++ {
		oled.DrawRect(x, 1, 1, 62, bars[x/16], true) // Draw rectangle, (x, y, w, h, color, fill)
		g := uint8(x * 255 / 127)
		oled.DrawRect(x, 66, 1, 20, display.SSD1351RGB(g, g, g), true) // Draw rectangle, (x, y, w, h, color, fill)
	}
	for x := 0; x < 64; x++ {
		v := uint8(x * 255 / 63)
		oled.DrawRect(2*x, 88, 2, 12, display.SSD1351RGB(v, 0, 0), true)  // Draw rectangle, (x, y, w, h, color, fill)
		oled.DrawRect(2*x, 100, 2, 12, display.SSD1351RGB(0, v, 0), true) // Draw rectangle, (x, y, w, h, color, fill)
		oled.DrawRect(2*x, 112, 2, 14, display.SSD1351RGB(0, 0, v), true) // Draw rectangle, (x, y, w, h, color, fill)
	}
	oled.DrawRect(0, 0, 128, 128, display.SSD1351White, false) // Draw rectangle, (x, y, w, h, color, fill)
	oled.DrawLine(0, 0, 127, 127, display.SSD1351White)        // Software line, (x0, y0, x1, y1, color)

	// --- Send it once and time the transfer ---
	t0 := time.Now()
	must(oled.Show()) // Send framebuffer, () → error
	fmt.Println("show() took", time.Since(t0).Milliseconds(), "ms")
	time.Sleep(2 * time.Second)

	// --- Fade the master contrast down and back up ---
	for i := 0; i < 32; i++ {
		n := 16 - i
		if i >= 16 {
			n = i - 15
		}
		must(oled.SetMasterContrast(n)) // Master contrast, (n 1..16) n/16
		time.Sleep(80 * time.Millisecond)
	}

	// --- Flash the inverse mode twice ---
	for i := 0; i < 2; i++ {
		must(oled.SetDisplayMode(display.SSD1351ModeInverse)) // Display mode, (mode)
		time.Sleep(400 * time.Millisecond)
		must(oled.SetDisplayMode(display.SSD1351ModeNormal)) // Display mode, (mode)
		time.Sleep(400 * time.Millisecond)
	}

	// --- Scroll the test card ---
	// The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
	must(oled.ScrollHorizontal(true, 1, 0, 128, 1)) // Scroll setup, (right, columns, startRow, rows, interval 1..3)
	must(oled.ScrollStart())                        // Start scrolling, ()
	time.Sleep(5 * time.Second)
	must(oled.ScrollStop()) // Stop scrolling and redraw RAM, ()
	time.Sleep(time.Second)

	// --- Power down ---
	must(oled.Sleep(false)) // Sleep, (deep)
	must(conn.Close())
}
