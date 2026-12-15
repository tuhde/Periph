//go:build tinygo

// Si4703 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Constructs the driver and loops seeking to the next station every 3 seconds.
// The chip must have been reset into 2-wire mode since power-on (see comms.Si4703Reset2Wire).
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

	conn := connection.NewI2CConnection(i2c, 0x10, nil, nil) // Create I2C connection, (i2c, addr=0x10) → *I2CConnection
	fm, err := comms.NewSi4703Minimal(conn, 100.0, 8, false) // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → (*Si4703Minimal, error)
	if err != nil {
		panic(err)
	}

	for {
		if freq, err := fm.Seek(true); err != nil { // Seek to next station, (up=true) → (*float64 MHz, error)
			panic(err)
		} else if freq != nil {
			fmt.Printf("%.2f MHz\n", *freq)
		}
		time.Sleep(3 * time.Second)
	}
}
