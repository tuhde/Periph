//go:build tinygo

// TMP007 minimal example — TinyGo (Raspberry Pi Pico W).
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

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, temperature.TMP007I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x40) → *I2CConnection
	defer conn.Close()

	m, err := temperature.NewTMP007Minimal(conn) // Create TMP007 driver, (conn) → (*TMP007Minimal, error)
	must(err)                                    // checks DEVICE_ID == 0x0078

	for i := 0; i < 60; i++ {
		obj, err := m.ObjectTemperature() // Read object temperature, () → (float32 °C, error)
		must(err)
		die, err := m.DieTemperature() // Read die temperature, () → (float32 °C, error)
		must(err)
		report("object", obj)
		report("die", die)
		sleep(1000)
	}
}
