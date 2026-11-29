//go:build linux && !tinygo

// TEA5767 minimal example — Linux host.
//
// Constructs the driver at 100.0 MHz, then seeks the next station every 3 seconds, wrapping to 87.5 MHz at the top of the band.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x60"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x60) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	fm, err := comms.NewTEA5767Minimal(conn, 100.0) // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz) → (*TEA5767Minimal, error)
	if err != nil {
		panic(err)
	}

	for {
		freq, err := fm.Seek(true) // Seek next station, (up=true) → (*float64 MHz, error)
		if err != nil {
			panic(err)
		}
		if freq == nil {
			_ = fm.SetFrequency(87.5) // Tune to frequency, (frequency_mhz MHz) → error
		} else {
			fmt.Printf("%.2f MHz\n", *freq)
		}
		time.Sleep(3 * time.Second)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
