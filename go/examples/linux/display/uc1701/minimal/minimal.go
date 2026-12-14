//go:build linux && !tinygo

// UC1701 minimal example — Linux host (Raspberry Pi).
//
// 102 x 64 monochrome LCD (EA DOGS102). Minimal use: a border and a diagonal on the 102 x 64 panel.
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCK=GPIO11, CS0=GPIO8 (CE0), CD=GPIO25, RST=GPIO17.
package main

import (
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
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, nil, connection.WireModeSimplex) // Create display connection, (bus, device, speedHz, dc, res, busy=nil, wireMode)
	must(err)
	lcd, err := display.NewUC1701Minimal(conn, display.DefaultUC1701Config()) // Create UC1701 driver, (conn, config) → (*UC1701Minimal, error)
	// width 102, height 64, column offset 30, bias 9, ratio 7, contrast 16
	must(err)

	lcd.Clear() // Clear framebuffer, ()
	for x := 0; x < 102; x++ {
		lcd.SetPixel(x, 0, true)   // Set pixel, (x 0..101, y 0..63, on)
		lcd.SetPixel(x, 63, true)  // Set pixel, (x 0..101, y 0..63, on)
		lcd.SetPixel(x, x/2, true) // Set pixel, (x 0..101, y 0..63, on)
	}
	for y := 0; y < 64; y++ {
		lcd.SetPixel(0, y, true)   // Set pixel, (x 0..101, y 0..63, on)
		lcd.SetPixel(101, y, true) // Set pixel, (x 0..101, y 0..63, on)
	}
	must(lcd.Show()) // Send framebuffer to the display, () → error
	must(conn.Close())
}
