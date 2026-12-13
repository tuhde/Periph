//go:build linux && !tinygo

// ST7735 minimal example — Linux host (Raspberry Pi).
//
// 1.8" 128 x 160 TFT module. Fills, a rectangle, a pixel and a colour sweep.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
package main

import (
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
	dc, err := connection.NewGpioOutputPin(25) // Create D/C# pin, (line=25) → (*GpioOutputPin, error)
	must(err)
	res, err := connection.NewGpioOutputPin(17) // Create RES# pin, (line=17) → (*GpioOutputPin, error)
	must(err)
	bl, err := connection.NewGpioOutputPin(24) // Create backlight pin, (line=24) → (*GpioOutputPin, error)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 15_000_000, dc, res, nil, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy=nil, wireMode)
	must(err)
	must(conn.SetBacklightPin(bl))                                      // Attach backlight, (pin) → error
	tft, err := display.NewST7735Minimal(conn, display.ST7735Options{}) // Create ST7735 driver, (conn, ST7735Options{Panel, Rotation, Width, Height, XOffset, YOffset, Invert, BGR}) → (*ST7735Minimal, error)
	must(err)

	must(tft.Fill(display.TFTBlue))                    // Fill screen, (color) → error
	must(tft.FillRect(20, 20, 60, 40, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	must(tft.DrawPixel(64, 80, display.TFTWhite))      // Set one pixel, (x, y, color) → error
	for n := 0; n < 256; n += 8 {
		color := display.TFTColor565(uint8(n), uint8(255-n), 128) // Pack RGB888, (r, g, b) → uint16 RGB565
		must(tft.FillRect(14, 90, 100, 40, color))                // Fill rectangle, (x, y, w, h, color) → error
		time.Sleep(50 * time.Millisecond)
	}
	must(conn.Close())
}
