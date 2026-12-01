//go:build linux && !tinygo

// BU9796 minimal example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, display.BU9796Address, nil, nil) // Create I2C connection, (bus=1, addr=0x3E) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	lcd := display.NewBU9796Minimal(conn) // Create BU9796 driver, (conn) → *BU9796Minimal
	must(lcd.Init())                      // Run start sequence, () → error

	for seg := 0; seg < display.BU9796Segments; seg++ {
		must(lcd.SetSegment(seg, 0, true)) // Set one segment, (seg 0–14, com 0–7, on bool) → error
		fmt.Printf("segment %d on\n", seg)
		time.Sleep(200 * time.Millisecond)
	}
	must(lcd.Clear()) // Clear all segments, () → error
}
