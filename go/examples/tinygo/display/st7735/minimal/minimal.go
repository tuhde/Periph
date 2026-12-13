//go:build tinygo

// ST7735 minimal example — TinyGo / Raspberry Pi Pico W.
//
// 1.8" 128 x 160 TFT module. Fills, a rectangle, a pixel and a colour sweep.
// Wiring: SDA=GP19 (SPI0 TX), SCL=GP18, CS=GP17, DC=GP20, RES=GP21, BL=GP22.
package main

import (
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
		Frequency: 15_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	bl := connection.NewGpioOutputPin(machine.GP22)                                                                               // Create backlight pin, (pin=GP22) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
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
}
