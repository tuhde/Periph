//go:build linux && !tinygo

// FXAS21002C minimal example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x20"), 0, 8)
	must(err)
	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x20) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	gyro, err := gyroscope.NewFXAS21002CMinimal(conn) // Create FXAS21002C driver, (connection) → (*FXAS21002CMinimal, error)
	must(err)

	for {
		x, y, z, err := gyro.Gyro() // Read angular rate, () → (float32, float32, float32, error) rad/s
		must(err)
		fmt.Printf("x=%.3f y=%.3f z=%.3f rad/s\n", x, y, z)
		time.Sleep(100 * time.Millisecond)
	}
}
