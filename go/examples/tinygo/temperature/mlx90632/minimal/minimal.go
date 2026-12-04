//go:build tinygo

// MLX90632 minimal example — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

// report prints a value in milli-units (TinyGo's println has no float formatting).
func report(label string, v float32) { println(label, "(milli)", int32(v*1000)) }

func show(label string, v uint64) { println(label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnectionWithWidth(machine.I2C0, temperature.MLX90632I2CAddress, 2, nil, nil) // Create I2C connection, (i2c, addr=0x3A, regBytes=2) → *I2CConnection
	defer conn.Close()

	m, err := temperature.NewMLX90632Minimal(conn) // Create MLX90632 driver, (conn) → (*MLX90632Minimal, error)
	must(err)

	for i := 0; i < 10; i++ {
		obj, amb, err := m.Read() // Read temperatures, () → (object °C, ambient °C, error)
		must(err)
		report("object", obj)
		report("ambient", amb)
		sleep(1000)
	}
}
