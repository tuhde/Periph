//go:build tinygo

// VEML6075 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Reads UVA, UVB and the UV index once a second (100 ms integration, normal
// dynamic, continuous mode).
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
	conn := connection.NewI2CConnection(machine.I2C1, light.VEML6075I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x10) → *I2CConnection
	defer conn.Close()

	sensor, err := light.NewVEML6075Minimal(conn) // Create VEML6075 driver, (conn) → (*VEML6075Minimal, error)
	must(err)
	for i := 0; i < 20; i++ {
		r, err := sensor.Read() // Read UV, () → (VEML6075Reading{UVA, UVB, UVIndex}, error)
		must(err)
		show("uva", r.UVA, "uvb", r.UVB, "uv_index", r.UVIndex)
		time.Sleep(time.Second)
	}
}
