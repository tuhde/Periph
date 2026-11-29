//go:build linux && !tinygo

// DS1371 minimal example — Linux host.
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

func iso(year, month, day, hour, minute, second int) string {
	return fmt.Sprintf("%04d-%02d-%02dT%02d:%02d:%02dZ", year, month, day, hour, minute, second)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.DS1371Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewDS1371Minimal(conn) // Create DS1371 driver, (conn) → (*DS1371Minimal, error)
	must(err)

	for i := 0; i < 10; i++ {
		seconds, err := clock.GetSeconds() // Read 32-bit counter, () → (uint32 s since 1970-01-01 UTC, error)
		must(err)
		year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read UTC date/time, () → (year, month, day, weekday, hour, minute, second int, error)
		must(err)
		fmt.Printf("%d  %s\n", seconds, iso(year, month, day, hour, minute, second))
		time.Sleep(1 * time.Second)
	}
}
