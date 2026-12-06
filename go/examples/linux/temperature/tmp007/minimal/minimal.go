//go:build linux && !tinygo

// TMP007 minimal example — Linux host.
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

func report(label string, v float32) { fmt.Printf("%s %.3f\n", label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x40"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x40) → (*I2CConnection, error)
	must(err)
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
