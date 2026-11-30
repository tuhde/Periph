//go:build linux && !tinygo

// VEML6070 minimal example — Linux host.
//
// Constructs the driver, then reads the UVA value five times per second.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	chk(err)

	conn, err := connection.NewI2CConnection(bus, 0x38, nil, nil) // Create I2C connection, (bus=1, addr=0x38) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()
	connMSB, err := connection.NewI2CConnection(bus, 0x39, nil, nil) // Create I2C connection, (bus=1, addr=0x39) → (*I2CConnection, error)
	chk(err)
	defer connMSB.Close()

	chip := light.NewVEML6070Minimal(conn, connMSB) // Create VEML6070 driver, (conn, connMSB) → *VEML6070Minimal
	chk(chip.Init())                                // Start at 1T, ACK off, () → error

	for {
		time.Sleep(200 * time.Millisecond) // at least one refresh time (125 ms at RSET 300 kΩ)
		steps, err := chip.ReadUva()       // Read UVA, () → (uint16 steps, error)
		chk(err)
		fmt.Printf("UVA %d steps\n", steps)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
