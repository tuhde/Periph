//go:build tinygo

// SCD40 minimal example — TinyGo / Raspberry Pi Pico W.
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

	conn := connection.NewI2CConnection(i2c, 0x62, nil, nil) // Create I2C connection, (i2c, addr=0x62) → (*I2CConnection)

	chip, err := gas.NewSCD40Minimal(conn) // Create SCD40 driver, (connection) → (*SCD40Minimal, error)
	chk(err)
	chk(chip.Init()) // Stop, read serial, start periodic, () → error

	for {
		r, err := chip.Read() // Wait for the next sample, () → (SCD40Measurement {CO2Ppm ppm, TemperatureC °C, HumidityRH %RH}, error)
		if err != nil {
			fmt.Println("read failed:", err)
			continue
		}
		fmt.Printf("CO2 %.0f ppm  %.2f C  %.1f %%RH\n", r.CO2Ppm, r.TemperatureC, r.HumidityRH)
	}
}
