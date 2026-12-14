//go:build linux && !tinygo

// GC9A01 minimal example — Linux host (Raspberry Pi).
//
// Round 240 x 240 TFT module. Fills, a rectangle, a pixel and a colour sweep.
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
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 10_000_000, dc, res, nil, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy=nil, wireMode)
	must(err)
	must(conn.SetBacklightPin(bl))                                  // Attach backlight, (pin) → error
	tft, err := display.NewGC9A01Minimal(conn, 0, true, true, true) // Create GC9A01 driver, (conn, rotation, mirrorX, invert, bgr) → (*GC9A01Minimal, error)
	must(err)

	must(tft.Fill(display.TFTBlue))                     // Fill screen, (color) → error
	must(tft.FillRect(70, 50, 100, 60, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	must(tft.DrawPixel(120, 120, display.TFTWhite))     // Set one pixel, (x, y, color) → error
	for n := 0; n < 256; n += 8 {
		color := display.TFTColor565(uint8(n), uint8(255-n), 128) // Pack RGB888, (r, g, b) → uint16 RGB565
		must(tft.FillRect(40, 130, 160, 40, color))               // Fill rectangle, (x, y, w, h, color) → error
		time.Sleep(50 * time.Millisecond)
	}
	must(conn.Close())
}
