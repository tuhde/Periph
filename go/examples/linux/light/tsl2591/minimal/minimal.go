//go:build linux && !tinygo

// TSL2591 minimal example — Linux host.
//
// Reads the illuminance once a second (medium gain ≈ 25×, 100 ms, continuous).
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.TSL2591I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x29) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewTSL2591Minimal(conn) // Create TSL2591 driver, (conn) → (*TSL2591Minimal, error)
	must(err)
	for i := 0; i < 10; i++ {
		lx, err := sensor.Read() // Read illuminance, () → (float32 lux, error)
		must(err)
		fmt.Println(lx, "lx")
		time.Sleep(time.Second)
	}
}
