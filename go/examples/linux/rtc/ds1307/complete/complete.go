//go:build linux && !tinygo

// DS1307 complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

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

	conn, err := connection.NewI2CConnection(bus, rtc.DS1307Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewDS1307Full(conn) // Create DS1307 Full driver, (conn) → (*DS1307Full, error)
	must(err)
	// reads SECONDS once, no writes

	must(clock.SetDatetime(2026, 11, 29, 7, 14, 30, 0)) // Set clock/calendar, (year 2000–2099, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → error
	// one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)
	// one burst read of 0x00–0x06; hour is always 0–23
	running, err := clock.IsRunning() // Query oscillator, () → (bool, error)
	must(err)
	// true when SECONDS.CH = 0
	valid, err := clock.Valid() // Query time validity, () → (bool, error)
	must(err)
	// false after a first power-up or a lost backup cell
	must(clock.Halt()) // Stop the oscillator, () → error
	// CH = 1: minimises the backup current
	must(clock.Start()) // Start the oscillator, () → error
	// CH = 0, the seconds value is kept

	must(clock.SetTime(9, 5, 0)) // Set the time, (hour 0–23, minute, second) → error
	// keeps CH and the current 12/24-hour mode
	h, m, s, err := clock.GetTime() // Read the time, () → (hour, minute, second int, error)
	must(err)
	must(clock.SetDate(2026, 11, 30, 1)) // Set the date, (year, month, day, weekday 1=Mon…7=Sun) → error
	y, mo, d, wd, err := clock.GetDate() // Read the date, () → (year, month, day, weekday int, error)
	must(err)

	must(clock.SetHourMode(true)) // Select 12/24-hour mode, (hour12 bool) → error
	// re-enters the current hour in the new format
	must(clock.SetHourMode(false)) // Back to 24-hour mode, (hour12 bool) → error

	must(clock.SetSquareWave(1)) // Enable square wave, (frequencyHz 1|4096|8192|32768|0=off) → error
	// SQWE = 1; open-drain SQW/OUT needs a pull-up
	must(clock.SetSquareWave(0)) // Disable square wave, (0) → error
	// SQWE = 0, the pin follows OUT
	must(clock.SetOutput(true)) // Drive SQW/OUT as a level, (level bool) → error
	// SQWE = 0, OUT = 1: open drain released
	control, err := clock.GetControl() // Read CONTROL, () → (uint8, error)
	must(err)
	// OUT bit 7, SQWE bit 4, RS bits 1:0

	must(clock.WriteRAM(0, []byte("Periph"))) // Write battery-backed RAM, (address 0–55, data []byte) → error
	// starts at register 0x08 + address, no wrap past 55
	data, err := clock.ReadRAM(0, 6) // Read battery-backed RAM, (address 0–55, length) → ([]byte, error)
	must(err)

	fmt.Printf("%04d-%02d-%02d wd=%d %02d:%02d:%02d running=%v valid=%v\n", year, month, day, weekday, hour, minute, second, running, valid)
	fmt.Printf("time %02d:%02d:%02d date %04d-%02d-%02d wd=%d\n", h, m, s, y, mo, d, wd)
	fmt.Printf("CONTROL=0x%02X RAM=%s\n", control, data)
}
