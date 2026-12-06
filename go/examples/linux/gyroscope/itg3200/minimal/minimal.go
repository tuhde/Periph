//go:build linux && !tinygo

// ITG3200 minimal example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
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

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func report3(label string, x, y, z float32) { fmt.Printf("%s %.3f %.3f %.3f\n", label, x, y, z) }
func report(label string, v float32)        { fmt.Printf("%s %.3f\n", label, v) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x68"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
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
