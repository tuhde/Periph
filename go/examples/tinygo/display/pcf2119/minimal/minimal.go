//go:build tinygo

// PCF2119 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Configures machine.I2C1 on the Pico W with GP4 = SDA and GP5 = SCL (100 kHz, the chip's
// maximum). Prints two lines of text on a 2 x 16 display.
package main

import (
	"fmt"
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}); err != nil {
		panic(err)
	}

	conn := connection.NewI2CConnection(i2c, 0x3A, nil, nil) // Create I2C connection, (i2c, addr=0x3A) → (*I2CConnection)
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	// vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
	// (a board without external supply shows nothing while vlcd is 0).
	lcd, err := display.NewPCF2119Minimal(conn, display.PCF2119Variant2119, "A", 5.0) // Create PCF2119 driver, (connection, variant, charset, vlcd) → (*PCF2119Minimal, error) — 2 x 16, display on, cursor off
	chk(err)

	chk(lcd.PrintAt(0, 0, "Hello, Periph!")) // Write text, (col, row, text) → error
	chk(lcd.PrintAt(0, 1, "PCF2119 2 x 16")) // Write text, (col, row, text) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
