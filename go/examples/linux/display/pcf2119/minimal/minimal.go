//go:build linux && !tinygo

// PCF2119 minimal example — Linux host.
//
// Prints two lines of text on a 2 x 16 display.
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

	// vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
	// (a board without external supply shows nothing while vlcd is 0).
	lcd, err := display.NewPCF2119Minimal(conn, display.PCF2119Variant2119, "A", 5.0) // Create PCF2119 driver, (connection, variant, charset, vlcd) → (*PCF2119Minimal, error) — 2 x 16, display on, cursor off
	chk(err)

	chk(lcd.PrintAt(0, 0, "Hello, Periph!")) // Write text, (col, row, text) → error
	chk(lcd.PrintAt(0, 1, "PCF2119 2 x 16")) // Write text, (col, row, text) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
