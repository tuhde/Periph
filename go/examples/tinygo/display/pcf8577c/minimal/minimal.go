//go:build tinygo

// PCF8577C minimal example — TinyGo (Raspberry Pi Pico W).
//
// Constructs the driver with the defaults (direct drive, bank A, all segments off) and
// lights S1…S32 one after the other.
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
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, display.PCF8577CI2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x3A) → *I2CConnection
	defer conn.Close()

	lcd, err := display.NewPCF8577CMinimal(conn) // Create PCF8577C driver, (conn) → (*PCF8577CMinimal, error)
	must(err)

	for s := 1; s <= 32; s++ {
		must(lcd.SetSegment(uint8(s), true)) // Set segment, (segment 1–32, on=true) → error
		time.Sleep(100 * time.Millisecond)
		must(lcd.SetSegment(uint8(s), false)) // Set segment, (segment 1–32, on=true) → error
	}
	must(lcd.Clear()) // Clear display, () → error
}
