//go:build tinygo

// ST7789 minimal example — TinyGo / Raspberry Pi Pico W.
//
// 240 x 320 IPS TFT module. Fills, a rectangle, a pixel and a colour sweep.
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
		Frequency: 32_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	bl := connection.NewGpioOutputPin(machine.GP22)                                                                               // Create backlight pin, (pin=GP22) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
	must(err)
	must(conn.SetBacklightPin(bl))                                               // Attach backlight, (pin) → error
	tft, err := display.NewST7789Minimal(conn, 240, 320, -1, -1, 0, true, false) // Create ST7789 driver, (conn, width, height, xOffset, yOffset, rotation, invert, bgr) → (*ST7789Minimal, error)
	must(err)

	must(tft.Fill(display.TFTBlue))                     // Fill screen, (color) → error
	must(tft.FillRect(20, 20, 100, 60, display.TFTRed)) // Fill rectangle, (x, y, w, h, color) → error
	must(tft.DrawPixel(120, 160, display.TFTWhite))     // Set one pixel, (x, y, color) → error
	for n := 0; n < 256; n += 8 {
		color := display.TFTColor565(uint8(n), uint8(255-n), 128) // Pack RGB888, (r, g, b) → uint16 RGB565
		must(tft.FillRect(20, 100, 200, 40, color))               // Fill rectangle, (x, y, w, h, color) → error
		time.Sleep(50 * time.Millisecond)
	}
}
