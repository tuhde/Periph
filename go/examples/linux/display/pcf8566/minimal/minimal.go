//go:build linux && !tinygo

// PCF8566 minimal example — Linux host.
//
// Constructs the driver with the defaults (1:4 multiplex, 1/3 bias, display
// enabled, RAM cleared) and shows a four-digit counter once per second.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	conn, err := connection.NewI2CConnection(bus, display.PCF8566I2CAddress, nil, nil) // Create I2C connection, (bus, addr=0x3E) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	lcd, err := display.NewPCF8566Minimal(conn) // Create PCF8566 driver, (conn) → (*PCF8566Minimal, error)
	must(err)

	for n := 0; n < 20; n++ {
		v := n
		for pos := 3; pos >= 0; pos-- {
			must(lcd.SetDigit7seg(uint8(pos), display.PCF8566SevenSeg[v%10])) // Write one digit, (position 0–11, segments) → error
			v /= 10
		}
		fmt.Println(n)
		time.Sleep(time.Second)
	}
}
