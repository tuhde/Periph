//go:build linux && !tinygo

// ST7032 minimal example — Linux host.
//
// Blank or solid display? Check contrast (SetContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3E"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3E) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	link := connection.NewI2CCharLcdConnection(conn) // Create I2C character LCD link, (conn) → *I2CCharLcdConnection
	lcd, err := display.NewST7032Minimal(link)       // Create ST7032 driver, (connection) → (*ST7032Minimal, error)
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
