//go:build tinygo

// TSL2591 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Reads the illuminance once a second (medium gain ≈ 25×, 100 ms, continuous).
package main

import (
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	machine.I2C1.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz, SDA: machine.GP4, SCL: machine.GP5})
	conn := connection.NewI2CConnection(machine.I2C1, light.TSL2591I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x29) → *I2CConnection
	defer conn.Close()

	sensor, err := light.NewTSL2591Minimal(conn) // Create TSL2591 driver, (conn) → (*TSL2591Minimal, error)
	must(err)
	for i := 0; i < 10; i++ {
		lx, err := sensor.Read() // Read illuminance, () → (float32 lux, error)
		must(err)
		println(lx, "lx")
		time.Sleep(time.Second)
	}
}
