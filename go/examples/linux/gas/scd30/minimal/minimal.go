//go:build linux && !tinygo

// SCD30 minimal example — Linux host.
//
// Constructs the driver, then prints CO₂, temperature and humidity of every sample.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x61"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x61) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSCD30Minimal(conn) // Create SCD30 driver, (connection) → (*SCD30Minimal, error)
	chk(err)
	chk(chip.Init()) // Read firmware/interval, start measuring, () → error

	for {
		r, err := chip.Read() // Wait for the next sample, () → (SCD30Measurement {CO2Ppm ppm, TemperatureC °C, HumidityRH %RH}, error)
		if err != nil {
			fmt.Println("read failed:", err)
			continue
		}
		fmt.Printf("CO2 %.0f ppm  %.2f C  %.1f %%RH\n", r.CO2Ppm, r.TemperatureC, r.HumidityRH)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
