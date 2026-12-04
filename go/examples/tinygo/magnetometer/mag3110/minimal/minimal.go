//go:build tinygo

// MAG3110 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver, then prints the magnetic field in µT five times per second.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/magnetometer"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

var _ = fmt.Sprint
var _ = time.Second

func main() {
	i2c := machine.I2C1
	chk(i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}))

	conn := connection.NewI2CConnection(i2c, magnetometer.MAG3110Address, nil, nil) // Create I2C connection, (i2c, addr=0x0E) → (*I2CConnection)

	chip, err := magnetometer.NewMAG3110Minimal(conn) // Create MAG3110 driver, (connection) → (*MAG3110Minimal, error)
	chk(err)
	chk(chip.Init()) // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → error

	for {
		x, y, z, err := chip.ReadField() // Read magnetic field, () → (x, y, z float64 µT, error)
		if err != nil {
			fmt.Println("read failed:", err)
		} else {
			fmt.Printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z)
		}
		time.Sleep(200 * time.Millisecond)
	}
}
