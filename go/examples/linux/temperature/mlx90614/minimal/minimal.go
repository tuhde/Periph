//go:build linux && !tinygo

// MLX90614 minimal example — Linux host.
package main

import (
	"fmt"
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

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x5A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x5A) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	m := temperature.NewMLX90614Minimal(conn, uint8(addr)) // Create MLX90614 driver, (conn, address=0x5A) → *MLX90614Minimal

	for i := 0; i < 10; i++ {
		t, err := m.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
		must(err)
		report("object", t)
		sleep(1000)
	}
}
