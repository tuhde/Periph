//go:build linux && !tinygo

// MLX90640 minimal example — Linux host.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
	"github.com/tuhde/Periph/go/periph/connection"
)

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func report(label string, v float32) { fmt.Printf("%s %.2f\n", label, v) }

func show(label string, v uint64) { fmt.Printf("%s 0x%X\n", label, v) }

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
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x33"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create I2C connection, (bus=1, addr=0x33, regBytes=2) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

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
