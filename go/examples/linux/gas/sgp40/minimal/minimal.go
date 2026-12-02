//go:build linux && !tinygo

// SGP40 minimal example — Linux host.
//
// Constructs the driver, then prints the raw signal and the VOC Index once per second.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x59"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x59) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSGP40Minimal(conn) // Create SGP40 driver, (connection) → (*SGP40Minimal, error)
	chk(err)
	chk(chip.Init()) // Read serial number, () → error

	for {
		r, err := chip.Read() // Measure VOC signal, () → (SGP40Measurement {VOCRaw ticks, VOCIndex}, error)
		if err != nil {
			fmt.Println("read failed:", err)
		} else {
			fmt.Printf("raw %d  VOC index %d\n", r.VOCRaw, r.VOCIndex)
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
