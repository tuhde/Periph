//go:build tinygo

// ITG3200 minimal example — TinyGo (Raspberry Pi Pico W).
package main

import (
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

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

// TinyGo's println has no float formatting: values are printed in milli-units.
func report3(label string, x, y, z float32) {
	println(label, "(milli)", int32(x*1000), int32(y*1000), int32(z*1000))
}
func report(label string, v float32) { println(label, "(milli)", int32(v*1000)) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, gyroscope.ITG3200I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x68) → *I2CConnection
	defer conn.Close()

	g, err := gyroscope.NewITG3200Minimal(conn) // Create ITG3200 driver, (conn) → (*ITG3200Minimal, error); writes the defaults
	must(err)

	for i := 0; i < 50; i++ {
		x, y, z, err := g.ReadGyro() // Read angular rates, () → (x, y, z float32 °/s, error)
		must(err)
		report3("rates", x, y, z)
		sleep(100)
	}
}
