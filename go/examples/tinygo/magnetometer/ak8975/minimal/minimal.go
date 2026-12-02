//go:build tinygo

// AK8975 minimal example — TinyGo / Raspberry Pi Pico W.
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

	conn := connection.NewI2CConnection(i2c, 0x0C, nil, nil) // Create I2C connection, (i2c, addr=0x0C) → (*I2CConnection)

	chip, err := magnetometer.NewAK8975Minimal(conn) // Create AK8975 driver, (connection) → (*AK8975Minimal, error)
	chk(err)
	chk(chip.Init()) // Check WIA, read the fuse-ROM sensitivity, () → error

	for {
		x, y, z, err := chip.ReadField() // Measure magnetic field, () → (x, y, z float64 µT, error)
		if err != nil {
			fmt.Println("read failed:", err)
		} else {
			fmt.Printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z)
		}
		time.Sleep(200 * time.Millisecond)
	}
}
