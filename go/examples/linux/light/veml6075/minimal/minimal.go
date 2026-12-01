//go:build linux && !tinygo

// VEML6075 minimal example — Linux host.
//
// Reads UVA, UVB and the UV index once a second (100 ms integration, normal
// dynamic, continuous mode).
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

	conn, err := connection.NewI2CConnection(bus, light.VEML6075I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x10) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVEML6075Minimal(conn) // Create VEML6075 driver, (conn) → (*VEML6075Minimal, error)
	must(err)
	for i := 0; i < 20; i++ {
		r, err := sensor.Read() // Read UV, () → (VEML6075Reading{UVA, UVB, UVIndex}, error)
		must(err)
		show("uva", r.UVA, "uvb", r.UVB, "uv_index", r.UVIndex)
		time.Sleep(time.Second)
	}
}
