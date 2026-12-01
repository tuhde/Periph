//go:build linux && !tinygo

// PCF8573 minimal example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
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

	conn, err := connection.NewI2CConnection(bus, rtc.PCF8573Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock := rtc.NewPCF8573Minimal(conn) // Create PCF8573 driver, (conn) → *PCF8573Minimal

	for i := 0; i < 10; i++ {
		t, err := clock.GetTime() // Read the clock, () → (PCF8573Time{Month, Day, Hour, Minute}, error)
		must(err)
		fmt.Printf("%02d-%02d %02d:%02d\n", t.Month, t.Day, t.Hour, t.Minute)
		time.Sleep(1 * time.Second)
	}
}
