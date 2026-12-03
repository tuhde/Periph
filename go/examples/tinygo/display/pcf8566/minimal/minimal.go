//go:build tinygo

// PCF8566 minimal example — TinyGo (Raspberry Pi Pico W).
//
// Constructs the driver with the defaults (1:4 multiplex, 1/3 bias, display
// enabled, RAM cleared) and shows a four-digit counter once per second.
package main

import (
	"fmt"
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
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, display.PCF8566I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x3E) → *I2CConnection
	defer conn.Close()

	lcd, err := display.NewPCF8566Minimal(conn) // Create PCF8566 driver, (conn) → (*PCF8566Minimal, error)
	must(err)

	for n := 0; n < 20; n++ {
		v := n
		for pos := 3; pos >= 0; pos-- {
			must(lcd.SetDigit7seg(uint8(pos), display.PCF8566SevenSeg[v%10])) // Write one digit, (position 0–11, segments) → error
			v /= 10
		}
		fmt.Println(n)
		time.Sleep(time.Second)
	}
}
