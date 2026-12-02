//go:build linux && !tinygo

// PCF2116 minimal example — Linux host.
//
// Prints two lines of text on a 2 x 24 display.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3A"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3A) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	lcd, err := display.NewPCF2116Minimal(conn) // Create PCF2116 driver, (connection) → (*PCF2116Minimal, error) — 2 x 24, display on, cursor off
	chk(err)

	chk(lcd.PrintAt(0, 0, "Hello, Periph!")) // Write text, (col, row, text) → error
	chk(lcd.PrintAt(0, 1, "PCF2116 2 x 24")) // Write text, (col, row, text) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
