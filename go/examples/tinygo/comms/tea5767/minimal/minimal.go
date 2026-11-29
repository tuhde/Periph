//go:build tinygo

// TEA5767 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Configures machine.I2C1 on the Pico W with GP4 = SDA and GP5 = SCL.
// Constructs the driver at 100.0 MHz, then seeks the next station every 3 seconds, wrapping to 87.5 MHz at the top of the band.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 400_000,
	}); err != nil {
		panic(err)
	}

	conn := connection.NewI2CConnection(i2c, 0x60, nil, nil) // Create I2C connection, (i2c, addr=0x60) → (*I2CConnection)

	fm, err := comms.NewTEA5767Minimal(conn, 100.0) // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz) → (*TEA5767Minimal, error)
	if err != nil {
		panic(err)
	}

	for {
		freq, err := fm.Seek(true) // Seek next station, (up=true) → (*float64 MHz, error)
		if err != nil {
			println("seek:", err.Error())
			continue
		}
		if freq == nil {
			_ = fm.SetFrequency(87.5) // Tune to frequency, (frequency_mhz MHz) → error
		} else {
			fmt.Printf("%.2f MHz\n", *freq)
		}
		time.Sleep(3 * time.Second)
	}
}
