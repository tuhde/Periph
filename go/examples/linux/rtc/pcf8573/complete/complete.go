//go:build linux && !tinygo

// PCF8573 complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
	"github.com/tuhde/Periph/go/periph/connection"
)

// Exercises every public method of the PCF8573 Full driver.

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

	clock := rtc.NewPCF8573Full(conn) // Create PCF8573 Full driver, (conn) → *PCF8573Full
	// no bus access in the constructor

	must(clock.SetTime(rtc.PCF8573Time{Month: 9, Day: 23, Hour: 14, Minute: 30})) // Set the clock, (PCF8573Time) → error
	// one execute-address write, then prescaler reset; clears POWF
	now, err := clock.GetTime()        // Read the clock, () → (PCF8573Time, error)
	must(err)                          // no seconds, weekday or year on this chip
	failed, err := clock.PowerFailed() // Read the power-fail flag, () → (bool, error)
	must(err)                          // latched; the counters are undefined after a power failure
	must(clock.ClearPowerFailed())     // Clear the power-fail flag, () → error
	// rewrites the time counter unchanged
	flags, err := clock.ReadFlags() // Read the flags byte, () → (PCF8573Flags{NODA, COMP, POWF, SecLevel, MinLevel}, error)
	must(err)                       // SecLevel / MinLevel are the SEC and MIN output levels

	must(clock.SetAlarm(rtc.PCF8573Time{Month: 9, Day: 24, Hour: 7, Minute: 0})) // Set the alarm, (PCF8573Time) → error
	// compared with the time counter once per minute
	alarm, err := clock.GetAlarm() // Read the alarm, () → (PCF8573Time, error)
	must(err)
	must(clock.SetCompareDate(false)) // Select date compare, (compareDate bool) → error
	// false sets NODA: hours and minutes only, every day
	alarmSet, err := clock.AlarmFlag() // Read the alarm flag, () → (bool, error)
	must(err)                          // COMP; the COMP output is high while it is set
	must(clock.ClearAlarmFlag())       // Clear the alarm flag, () → error
	// control 0x60

	must(clock.AdjustTime()) // Round to the nearest minute, () → error
	// seconds < 30: −seconds, ≥ 30: carry into the minutes
	must(clock.ResetPrescaler()) // Restart the seconds, () → error
	// seconds count from 0, no minute carry
	must(clock.SetDay(29)) // Write the days counter, (day 1–31) → error
	// inserts 29 February in a leap year

	must(clock.OnInterrupt(func(f uint8) { fmt.Printf("alarm, flags=0x%02X\n", f) })) // Subscribe to alarms, (callback, intPin...) → error
	// COMP rising edge, or 1 s polling without a pin
	fired, err := clock.PollInterrupt() // Poll & clear COMP, () → (bool, error)
	must(err)
	must(clock.OffInterrupt()) // Unsubscribe, () → error

	fmt.Printf("time %+v power failed %v flags %+v\n", now, failed, flags)
	fmt.Printf("alarm %+v comp %v fired %v\n", alarm, alarmSet, fired)
}
