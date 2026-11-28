//go:build tinygo

// SCD30 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver, then prints CO₂, temperature and humidity of every sample.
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

	conn := connection.NewI2CConnection(i2c, 0x61, nil, nil) // Create I2C connection, (i2c, addr=0x61) → (*I2CConnection)

	chip, err := gas.NewSCD30Minimal(conn) // Create SCD30 driver, (connection) → (*SCD30Minimal, error)
	chk(err)
	chk(chip.Init()) // Read firmware/interval, start measuring, () → error

	for {
		r, err := chip.Read() // Wait for the next sample, () → (SCD30Measurement {CO2Ppm ppm, TemperatureC °C, HumidityRH %RH}, error)
		if err != nil {
			fmt.Println("read failed:", err)
			continue
		}
		fmt.Printf("CO2 %.0f ppm  %.2f C  %.1f %%RH\n", r.CO2Ppm, r.TemperatureC, r.HumidityRH)
	}
}
