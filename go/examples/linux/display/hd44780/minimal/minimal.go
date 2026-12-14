//go:build linux && !tinygo

// HD44780 minimal example — Linux host.
//
// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x27"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x27) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	link := connection.NewPCF8574CharLcdConnection(conn)                      // Create backpack link, (conn) → *PCF8574CharLcdConnection
	lcd, err := display.NewHD44780Minimal(link, 16, 2, display.HD44780RomA00) // Create HD44780 driver, (connection, columns, rows, rom) → (*HD44780Minimal, error)
	chk(err)

	chk(lcd.PrintAt(0, 0, "Hello, world!")) // Write text, (col, row, text) → error
	for seconds := 0; seconds < 10; seconds++ {
		chk(lcd.PrintAt(0, 1, fmt.Sprintf("Uptime %d s", seconds))) // Write text, (col, row, text) → error
		time.Sleep(time.Second)
	}

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
