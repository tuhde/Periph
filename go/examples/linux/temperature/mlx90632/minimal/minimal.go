//go:build linux && !tinygo

// MLX90632 minimal example — Linux host.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create I2C connection, (bus=1, addr=0x3A, regBytes=2) → (*I2CConnection, error)
	must(err)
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
