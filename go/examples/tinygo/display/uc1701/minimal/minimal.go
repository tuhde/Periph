//go:build tinygo

// UC1701 minimal example — TinyGo / Raspberry Pi Pico W.
//
// 102 x 64 monochrome LCD (EA DOGS102). Minimal use: a border and a diagonal on the 102 x 64 panel.
// Wiring: SDA=GP19 (SPI0 TX), SCK=GP18, CS0=GP17, CD=GP20, RST=GP21.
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
}
