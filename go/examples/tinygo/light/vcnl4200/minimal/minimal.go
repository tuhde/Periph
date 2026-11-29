//go:build tinygo

// VCNL4200 minimal example — TinyGo / Raspberry Pi Pico W.
//
// Reads proximity and ambient light five times a second (ALS 50 ms, PS 16 bit,
// duty 1/160, 50 mA IRED).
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
	conn := connection.NewI2CConnection(machine.I2C1, light.VCNL4200I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x51) → *I2CConnection
	defer conn.Close()

	sensor, err := light.NewVCNL4200Minimal(conn) // Create VCNL4200 driver, (conn) → (*VCNL4200Minimal, error)
	must(err)
	for i := 0; i < 50; i++ {
		proximity, err := sensor.ReadProximity() // Read proximity, () → (uint16 counts, error)
		must(err)
		lux, err := sensor.ReadLux() // Read ambient light, () → (float32 lux, error)
		must(err)
		show("proximity", proximity, "lux", lux)
		time.Sleep(200 * time.Millisecond)
	}
}
