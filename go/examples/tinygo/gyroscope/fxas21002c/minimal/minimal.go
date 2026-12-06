//go:build tinygo

// FXAS21002C minimal example — TinyGo (Raspberry Pi Pico W).
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, 0x20, nil, nil) // Create I2C connection, (i2c, addr=0x20) → *I2CConnection
	defer conn.Close()

	gyro, err := gyroscope.NewFXAS21002CMinimal(conn) // Create FXAS21002C driver, (connection) → (*FXAS21002CMinimal, error)
	must(err)

	for {
		x, y, z, err := gyro.Gyro() // Read angular rate, () → (float32, float32, float32, error) rad/s
		must(err)
		fmt.Printf("x=%.3f y=%.3f z=%.3f rad/s\n", x, y, z)
		time.Sleep(100 * time.Millisecond)
	}
}
