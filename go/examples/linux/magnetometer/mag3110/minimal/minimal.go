//go:build linux && !tinygo

// MAG3110 minimal example — Linux host.
//
// Constructs the driver, then prints the magnetic field in µT five times per second.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/magnetometer"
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x0E"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x0E) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := magnetometer.NewMAG3110Minimal(conn) // Create MAG3110 driver, (connection) → (*MAG3110Minimal, error)
	chk(err)
	chk(chip.Init()) // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → error

	for {
		x, y, z, err := chip.ReadField() // Read magnetic field, () → (x, y, z float64 µT, error)
		if err != nil {
			fmt.Println("read failed:", err)
		} else {
			fmt.Printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z)
		}
		time.Sleep(200 * time.Millisecond)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
