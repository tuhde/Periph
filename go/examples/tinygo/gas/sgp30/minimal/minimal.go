//go:build tinygo

// SGP30 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver, then prints CO₂eq and TVOC once per second.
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

	conn := connection.NewI2CConnection(i2c, 0x58, nil, nil) // Create I2C connection, (i2c, addr=0x58) → (*I2CConnection)

	chip, err := gas.NewSGP30Minimal(conn) // Create SGP30 driver, (connection) → (*SGP30Minimal, error)
	chk(err)
	chk(chip.Init()) // Read serial ID, Init_air_quality, () → error

	for {
		r, err := chip.Read() // Measure air quality, () → (SGP30Measurement {CO2eqPpm ppm, TVOCPpb ppb}, error)
		if err != nil {
			fmt.Println("read failed:", err)
		} else {
			fmt.Printf("CO2eq %d ppm  TVOC %d ppb\n", r.CO2eqPpm, r.TVOCPpb)
		}
		time.Sleep(time.Second)
	}
}
