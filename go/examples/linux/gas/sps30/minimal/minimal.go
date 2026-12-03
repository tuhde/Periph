//go:build linux && !tinygo

// SPS30 minimal example — Linux host.
//
// Constructs the driver, then prints the four mass concentrations once per second.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x69"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x69) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSPS30Minimal(conn) // Create SPS30 driver, (connection) → (*SPS30Minimal, error)
	chk(err)
	chk(chip.Init()) // Read article code, start measurement, () → error

	for {
		r, err := chip.Read() // Wait for next sample, () → (SPS30Mass {PM1_0, PM2_5, PM4_0, PM10} µg/m³, error)
		if err != nil {
			fmt.Println("read failed:", err)
			time.Sleep(time.Second)
			continue
		}
		fmt.Printf("PM1.0 %.1f  PM2.5 %.1f  PM4.0 %.1f  PM10 %.1f ug/m3\n", r.PM1_0, r.PM2_5, r.PM4_0, r.PM10)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
