//go:build tinygo

// SPS30 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver, then prints the four mass concentrations once per second.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gas"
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

	conn := connection.NewI2CConnection(i2c, 0x69, nil, nil) // Create I2C connection, (i2c, addr=0x69) → (*I2CConnection)

	chip, err := gas.NewSPS30Minimal(conn) // Create SPS30 driver, (connection) → (*SPS30Minimal, error)
	chk(err)
	chk(chip.Init()) // Read article code, start measurement, () → error

	for {
		r, err := chip.Read() // Wait for next sample, () → (SPS30Mass {PM1_0, PM2_5, PM4_0, PM10} µg/m³, error)
		if err != nil {
			fmt.Println("read failed:", err)
			time.Sleep(time.Second)
			continue
		}
		fmt.Printf("PM1.0 %.1f  PM2.5 %.1f  PM4.0 %.1f  PM10 %.1f ug/m3\n", r.PM1_0, r.PM2_5, r.PM4_0, r.PM10)
	}
}
