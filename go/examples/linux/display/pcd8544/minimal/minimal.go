//go:build linux && !tinygo

// PCD8544 minimal example — Linux host (Raspberry Pi).
//
// 84 x 48 Nokia 5110 LCD module. Minimal use: a border and a diagonal on the 84 x 48 panel.
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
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
	lcd, err := display.NewPCD8544Minimal(conn, display.DefaultPCD8544Config()) // Create PCD8544 driver, (conn, config) → (*PCD8544Minimal, error)
	// contrast 60 (0..90), bias 3 (0..7), temperature coefficient 0 (0..3)
	must(err)

	lcd.Clear() // Clear framebuffer, ()
	for x := 0; x < 84; x++ {
		lcd.SetPixel(x, 0, true)   // Set pixel, (x 0..83, y 0..47, on)
		lcd.SetPixel(x, 47, true)  // Set pixel, (x 0..83, y 0..47, on)
		lcd.SetPixel(x, x/2, true) // Set pixel, (x 0..83, y 0..47, on)
	}
	for y := 0; y < 48; y++ {
		lcd.SetPixel(0, y, true)  // Set pixel, (x 0..83, y 0..47, on)
		lcd.SetPixel(83, y, true) // Set pixel, (x 0..83, y 0..47, on)
	}
	must(lcd.Show()) // Send framebuffer to the display, () → error
	must(conn.Close())
}
