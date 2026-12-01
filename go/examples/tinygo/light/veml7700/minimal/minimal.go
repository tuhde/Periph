//go:build tinygo

// VEML7700 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Reads the illuminance once a second (gain ×1, 100 ms integration time,
// power saving off).
package main

import (
	"fmt"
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

func show(a ...interface{}) { fmt.Println(a...) }

func main() {
	machine.I2C1.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz, SDA: machine.GP4, SCL: machine.GP5})
	conn := connection.NewI2CConnection(machine.I2C1, light.VEML7700I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x10) → *I2CConnection
	defer conn.Close()

	sensor, err := light.NewVEML7700Minimal(conn) // Create VEML7700 driver, (conn) → (*VEML7700Minimal, error)
	must(err)
	for i := 0; i < 20; i++ {
		lux, err := sensor.ReadLux() // Read illuminance, () → (float32 lx, error)
		must(err)
		show("lux", lux)
		time.Sleep(time.Second)
	}
}
