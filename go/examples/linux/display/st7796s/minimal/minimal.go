//go:build linux && !tinygo

// ST7796S minimal example — Linux host (Raspberry Pi).
//
// 320 x 480 TFT module. Fills, a rectangle, a pixel and a colour sweep.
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
	must(conn.SetBacklightPin(bl))                                    // Attach backlight, (pin) → error
	tft, err := display.NewST7796SMinimal(conn, 0, true, false, true) // Create ST7796S driver, (conn, rotation, mirrorX, invert, bgr) → (*ST7796SMinimal, error)
	must(err)

	must(tft.Fill(display.TFTBlue))                      // Fill screen, (color) → error
	must(tft.FillRect(40, 40, 160, 100, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	must(tft.DrawPixel(160, 240, display.TFTWhite))      // Set one pixel, (x, y, color) → error
	for n := 0; n < 256; n += 8 {
		color := display.TFTColor565(uint8(n), uint8(255-n), 128) // Pack RGB888, (r, g, b) → uint16 RGB565
		must(tft.FillRect(40, 180, 240, 60, color))               // Fill rectangle, (x, y, w, h, color) → error
		time.Sleep(50 * time.Millisecond)
	}
	must(conn.Close())
}
