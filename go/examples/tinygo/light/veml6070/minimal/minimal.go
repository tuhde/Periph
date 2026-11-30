//go:build tinygo

// VEML6070 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver, then reads the UVA value five times per second.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	i2c := machine.I2C1
	chk(i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}))

	conn := connection.NewI2CConnection(i2c, 0x38, nil, nil)    // Create I2C connection, (i2c, addr=0x38) → *I2CConnection
	connMSB := connection.NewI2CConnection(i2c, 0x39, nil, nil) // Create I2C connection, (i2c, addr=0x39) → *I2CConnection

	chip := light.NewVEML6070Minimal(conn, connMSB) // Create VEML6070 driver, (conn, connMSB) → *VEML6070Minimal
	chk(chip.Init())                                // Start at 1T, ACK off, () → error

	for {
		time.Sleep(200 * time.Millisecond) // at least one refresh time (125 ms at RSET 300 kΩ)
		steps, err := chip.ReadUva()       // Read UVA, () → (uint16 steps, error)
		chk(err)
		fmt.Printf("UVA %d steps\n", steps)
	}
}
