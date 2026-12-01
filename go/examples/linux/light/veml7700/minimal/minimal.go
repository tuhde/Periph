//go:build linux && !tinygo

// VEML7700 minimal example — Linux host.
//
// Reads the illuminance once a second (gain ×1, 100 ms integration time,
// power saving off).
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

	conn, err := connection.NewI2CConnection(bus, light.VEML7700I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x10) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVEML7700Minimal(conn) // Create VEML7700 driver, (conn) → (*VEML7700Minimal, error)
	must(err)
	for i := 0; i < 20; i++ {
		lux, err := sensor.ReadLux() // Read illuminance, () → (float32 lx, error)
		must(err)
		show("lux", lux)
		time.Sleep(time.Second)
	}
}
