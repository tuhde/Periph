//go:build linux && !tinygo

// VCNL4200 minimal example — Linux host.
//
// Reads proximity and ambient light five times a second (ALS 50 ms, PS 16 bit,
// duty 1/160, 50 mA IRED).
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

func show(a ...interface{}) { fmt.Println(a...) }

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.VCNL4200I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x51) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVCNL4200Minimal(conn) // Create VCNL4200 driver, (conn) → (*VCNL4200Minimal, error)
	must(err)
	for i := 0; i < 50; i++ {
		proximity, err := sensor.ReadProximity() // Read proximity, () → (uint16 counts, error)
		must(err)
		lux, err := sensor.ReadLux() // Read ambient light, () → (float32 lux, error)
		must(err)
		show("proximity", proximity, "lux", lux)
		time.Sleep(200 * time.Millisecond)
	}
}
