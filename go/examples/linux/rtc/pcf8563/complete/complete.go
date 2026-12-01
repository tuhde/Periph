//go:build linux && !tinygo

// PCF8563 complete example — Linux host.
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

	conn, err := connection.NewI2CConnection(bus, rtc.PCF8563Address, nil, nil) // Create I2C connection, (bus=1, addr=0x51) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewPCF8563Full(conn) // Create PCF8563 Full driver, (conn) → (*PCF8563Full, error)
	must(err)                              // reads the control registers as a bus check; no writes

	must(clock.SetDatetime(2026, 9, 23, 3, 14, 30, 0)) // Write clock/calendar, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → error
	// one burst 0x02–0x08; clears VL, C = 0
	year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)                                                             // one burst read; the counters are frozen during the access
	valid, err := clock.ClockValid()                                      // Query clock integrity, () → (bool, error)
	must(err)                                                             // false after power-up or a brown-out (VL = 1)
	must(clock.ClearVL())                                                 // Clear voltage-low flag, () → error
	// rewrites the seconds value unchanged
	must(clock.Stop()) // Stop the clock, () → error
	// STOP = 1; CLKOUT at 32.768 kHz keeps running
	must(clock.Start()) // Release the clock, () → error

	must(clock.SetAlarm(rtc.PCF8563Alarm{Minute: 0, Hour: 9, Day: rtc.PCF8563AlarmDisabled, Weekday: rtc.PCF8563AlarmDisabled})) // Configure alarm, (PCF8563Alarm; PCF8563AlarmDisabled = ignore) → error
	// fires daily at 09:00
	alarm, err := clock.GetAlarm() // Read alarm, () → (PCF8563Alarm, error)
	must(err)                      // disabled fields decode as PCF8563AlarmDisabled
	af, err := clock.AlarmFlag()   // Read alarm flag, () → (bool, error)
	must(err)
	must(clock.ClearAlarmFlag()) // Clear alarm flag, () → error
	// writes AF = 0 and TF = 1 (unchanged)
	must(clock.DisableAlarm()) // Disable alarm, () → error
	// all AE_x = 1 and AIE = 0

	must(clock.ConfigureTimer(10, rtc.PCF8563Clock1Hz, false)) // Start countdown timer, (value 1–255, sourceClock, pulsed) → error
	// 10 / 1 Hz = 10 s period, then TF is set
	remaining, err := clock.ReadTimer() // Read timer counter, () → (uint8, error)
	must(err)                           // live value, read twice until consistent
	tf, err := clock.TimerFlag()        // Read timer flag, () → (bool, error)
	must(err)
	must(clock.ClearTimerFlag()) // Clear timer flag, () → error
	must(clock.DisableTimer())   // Stop timer, () → error
	// TE = 0, TD = 11 (1/60 Hz) for power saving

	must(clock.SetClockOutput(1)) // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → error
	// 1 Hz square wave on the open-drain CLKOUT pin
	must(clock.SetClockOutput(0)) // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → error
	// 0 = high impedance, saves power
	must(clock.SetCentury(0)) // Write century bit, (value 0|1) → error
	// toggled by the chip at the 99 → 00 rollover

	must(clock.OnInterrupt(func(flags uint8) { fmt.Printf("interrupt flags=0x%02X\n", flags) })) // Subscribe to interrupts, (callback, intPin...) → error
	// falls back to 1 s polling when no INT pin is wired
	must(clock.EnableInterrupt(rtc.PCF8563SourceAlarm | rtc.PCF8563SourceTimer)) // Enable sources, (source) → error
	// sets AIE and TIE
	flags, err := clock.PollInterrupt()                                           // Poll & clear flags, () → (uint8, error)
	must(err)                                                                     // returns AF/TF and clears the ones that were set
	must(clock.DisableInterrupt(rtc.PCF8563SourceAlarm | rtc.PCF8563SourceTimer)) // Disable sources, (source) → error
	must(clock.OffInterrupt())                                                    // Unsubscribe, () → error

	fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d valid=%v\n", year, month, day, hour, minute, second, valid)
	fmt.Printf("alarm %+v af=%v timer=%d tf=%v flags=0x%02X\n", alarm, af, remaining, tf, flags)
}
