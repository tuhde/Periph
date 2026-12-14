//go:build tinygo

// PCD8544 minimal example — TinyGo / Raspberry Pi Pico W.
//
// 84 x 48 Nokia 5110 LCD module. Minimal use: a border and a diagonal on the 84 x 48 panel.
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CE=GP17, DC=GP20, RST=GP21.
package main

import (
	"machine"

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
		Frequency: 4_000_000,
		Mode:      0,
	}))
	dc := connection.NewGpioOutputPin(machine.GP20)                                                                               // Create D/C# pin, (pin=GP20) → *GpioOutputPin
	res := connection.NewGpioOutputPin(machine.GP21)                                                                              // Create RES# pin, (pin=GP21) → *GpioOutputPin
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex) // Create display connection, (spi, cs, dc, res, busy=nil, wireMode)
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
}
