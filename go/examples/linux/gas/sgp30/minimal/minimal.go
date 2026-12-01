//go:build linux && !tinygo

// SGP30 minimal example — Linux host.
//
// Constructs the driver, then prints CO₂eq and TVOC once per second.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gas"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

var _ = fmt.Sprint
var _ = time.Second

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	chk(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x58"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x58) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSGP30Minimal(conn) // Create SGP30 driver, (connection) → (*SGP30Minimal, error)
	chk(err)
	chk(chip.Init()) // Read serial ID, Init_air_quality, () → error

	for {
		r, err := chip.Read() // Measure air quality, () → (SGP30Measurement {CO2eqPpm ppm, TVOCPpb ppb}, error)
		if err != nil {
			fmt.Println("read failed:", err)
		} else {
			fmt.Printf("CO2eq %d ppm  TVOC %d ppb\n", r.CO2eqPpm, r.TVOCPpb)
		}
		time.Sleep(time.Second)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
