//go:build tinygo

// PCF2116 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Configures machine.I2C1 on the Pico W with GP4 = SDA and GP5 = SCL (100 kHz, the chip's
// maximum). Prints two lines of text on a 2 x 24 display.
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

	lcd, err := display.NewPCF2116Minimal(conn) // Create PCF2116 driver, (connection) → (*PCF2116Minimal, error) — 2 x 24, display on, cursor off
	chk(err)

	chk(lcd.PrintAt(0, 0, "Hello, Periph!")) // Write text, (col, row, text) → error
	chk(lcd.PrintAt(0, 1, "PCF2116 2 x 24")) // Write text, (col, row, text) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
