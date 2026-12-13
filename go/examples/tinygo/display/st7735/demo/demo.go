//go:build tinygo

// ST7735 demo: test card and motion — TinyGo / Raspberry Pi Pico W.
//
// 1.8" 128 x 160 TFT module. Colour bars, ramps and frame check colours and preset; then partial redraw,
// hardware scrolling and all four rotations on a 128 x 160 panel.
// Wiring: SDA=GP19 (SPI0 TX), SCL=GP18, CS=GP17, DC=GP20, RES=GP21, BL=GP22.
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

const panel = display.ST7735Green128x160 // other presets work unchanged

// frame draws a white one-pixel frame and both diagonals; a shifted picture means the wrong preset.
func frame(tft *display.ST7735Full) {
	w, h := tft.Width(), tft.Height()
	must(tft.DrawRect(0, 0, w, h, display.TFTWhite, false)) // Rectangle outline, (x, y, w, h, color, fill) → error
	must(tft.DrawLine(0, 0, w-1, h-1, display.TFTWhite))    // Line, (x0, y0, x1, y1, color) → error
	must(tft.DrawLine(0, h-1, w-1, 0, display.TFTWhite))    // Line, (x0, y0, x1, y1, color) → error
}

func main() {
	must(machine.SPI0.Configure(machine.SPIConfig{
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Frequency: 15_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	bl := connection.NewGpioOutputPin(machine.GP22)                                                                               // Create backlight pin, (pin=GP22) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	must(conn.SetBacklightPin(bl))                                               // Attach backlight, (pin) → error
	tft, err := display.NewST7735Full(conn, display.ST7735Options{Panel: panel}) // Create ST7735 driver, (conn, ST7735Options{Panel, Rotation, Width, Height, XOffset, YOffset, Invert, BGR}) → (*ST7735Full, error)
	must(err)
	w, h := tft.Width(), tft.Height()

	start := time.Now()
	must(tft.Fill(display.TFTBlack)) // Fill screen, (color) → error
	fmt.Println("full-screen fill:", time.Since(start).Milliseconds(), "ms")

	// Eight vertical colour bars in the top half
	bar := w / 8
	for i, color := range []uint16{display.TFTWhite, display.TFTYellow, display.TFTCyan, display.TFTGreen,
		display.TFTMagenta, display.TFTRed, display.TFTBlue, display.TFTBlack} {
		must(tft.FillRect(i*bar, 0, bar, h/2, color)) // Fill rectangle, (x, y, w, h, color) → error
	}

	// Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
	rampHeight := h / 8
	row := make([]uint16, w)
	for band, mask := range [][3]int{{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 1}} {
		for x := range row {
			level := x * 255 / (w - 1)
			row[x] = display.TFTColor565(uint8(level*mask[0]), uint8(level*mask[1]), uint8(level*mask[2]))
		}
		must(tft.BeginPixels(0, h/2+band*rampHeight, w, rampHeight)) // Open memory write, (x, y, w, h) → error
		for i := 0; i < rampHeight; i++ {
			must(tft.WritePixels16(row)) // Append pixels, (pixels) → error
		}
		must(tft.EndPixels()) // Close memory write, () → error
	}
	frame(tft)
	time.Sleep(2 * time.Second)

	// Bouncing 24 x 24 square: only its old position is erased
	const size = 24
	x, y, dx, dy := 1, 1, 3, 2
	for i := 0; i < 200; i++ {
		oldX, oldY := x, y
		if x+dx < 0 || x+dx > w-size {
			dx = -dx
		}
		if y+dy < 0 || y+dy > h-size {
			dy = -dy
		}
		x += dx
		y += dy
		must(tft.FillRect(oldX, oldY, size, size, display.TFTBlack)) // Fill rectangle, (x, y, w, h, color) → error
		must(tft.FillRect(x, y, size, size, display.TFTYellow))      // Fill rectangle, (x, y, w, h, color) → error
		time.Sleep(10 * time.Millisecond)
	}

	// Scroll the whole picture once around in hardware
	must(tft.SetScrollArea(0, 0)) // Scroll areas, (top, bottom) → error
	for offset := 0; offset <= h; offset++ {
		must(tft.Scroll(offset)) // Scroll, (offset) → error
		time.Sleep(8 * time.Millisecond)
	}
	must(tft.ScrollOff()) // Leave scroll mode, () → error

	// All four orientations, each with the frame and a corner mark at the logical origin
	for rotation := 0; rotation < 4; rotation++ {
		must(tft.SetRotation(rotation))  // Orientation, (rotation 0..3) → error
		must(tft.Fill(display.TFTBlack)) // Fill screen, (color) → error
		frame(tft)
		must(tft.FillRect(4, 4, 24, 12, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
		time.Sleep(1500 * time.Millisecond)
	}

	must(tft.Sleep()) // Sleep, () → error
}
