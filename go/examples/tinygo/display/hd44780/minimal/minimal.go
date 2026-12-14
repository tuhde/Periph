//go:build tinygo

// HD44780 minimal example — TinyGo / Raspberry Pi Pico W (I2C1, GP4 = SDA, GP5 = SCL).
//
// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
package main

import (
	"fmt"
	"machine"
	"time"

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

	conn := connection.NewI2CConnection(i2c, 0x27, nil, nil) // Create I2C connection, (i2c, addr=0x27) → (*I2CConnection)
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	link := connection.NewPCF8574CharLcdConnection(conn)                      // Create backpack link, (conn) → *PCF8574CharLcdConnection
	lcd, err := display.NewHD44780Minimal(link, 16, 2, display.HD44780RomA00) // Create HD44780 driver, (connection, columns, rows, rom) → (*HD44780Minimal, error)
	chk(err)

	chk(lcd.PrintAt(0, 0, "Hello, world!")) // Write text, (col, row, text) → error
	for seconds := 0; seconds < 10; seconds++ {
		chk(lcd.PrintAt(0, 1, fmt.Sprintf("Uptime %d s", seconds))) // Write text, (col, row, text) → error
		time.Sleep(time.Second)
	}

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
