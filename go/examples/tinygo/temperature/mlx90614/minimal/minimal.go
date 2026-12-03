//go:build tinygo

// MLX90614 minimal example — TinyGo (Raspberry Pi Pico W).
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
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz}) // SMBus: 100 kHz max
	addr := temperature.MLX90614I2CAddress
	conn := connection.NewI2CConnection(machine.I2C0, addr, nil, nil) // Create I2C connection, (i2c, addr=0x5A) → *I2CConnection
	defer conn.Close()

	m := temperature.NewMLX90614Minimal(conn, addr) // Create MLX90614 driver, (conn, address=0x5A) → *MLX90614Minimal

	for i := 0; i < 10; i++ {
		t, err := m.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
		must(err)
		report("object", t)
		sleep(1000)
	}
}
