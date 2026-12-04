//go:build tinygo

// MLX90640 minimal example — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"
	"math"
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

// stats returns the minimum, maximum and hotspot index of the valid pixels.
func stats(frame []float32) (lo, hi float32, hot int) {
	lo, hi = float32(math.Inf(1)), float32(math.Inf(-1))
	for i, t := range frame {
		if t != t {
			continue
		}
		if t < lo {
			lo = t
		}
		if t > hi {
			hi, hot = t, i
		}
	}
	return
}

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnectionWithWidth(machine.I2C0, temperature.MLX90640I2CAddress, 2, nil, nil) // Create I2C connection, (i2c, addr=0x33, regBytes=2) → *I2CConnection

	m, err := temperature.NewMLX90640Minimal(conn) // Create MLX90640 driver, (conn) → (*MLX90640Minimal, error)
	must(err)

	for i := 0; i < 10; i++ {
		frame, err := m.ReadFrame() // Read frame, () → ([]float32 768 °C row-major 24 × 32, error)
		must(err)
		lo, hi, _ := stats(frame)
		report("min", lo)
		report("max", hi)
		report("centre", frame[12*32+16])
		amb, err := m.ReadAmbient() // Read ambient, () → (float32 °C, error)
		must(err)
		report("ambient", amb)
	}
}
