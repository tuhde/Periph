//go:build linux && !tinygo

// PCF8573 demo example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
	"github.com/tuhde/Periph/go/periph/connection"
)

// Minute alarm clock: checks the power-fail flag and sets the clock if it is
// set, prints the time for 10 s, arms an alarm for the next full minute
// (hours and minutes only) and reports it when COMP fires, then rounds the
// time with AdjustTime and restarts the seconds with ResetPrescaler.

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

func fmtTime(t rtc.PCF8573Time) string {
	return fmt.Sprintf("%02d-%02d %02d:%02d", t.Month, t.Day, t.Hour, t.Minute)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.PCF8573Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock := rtc.NewPCF8573Full(conn) // Create PCF8573 Full driver, (conn) → *PCF8573Full

	// --- Has the clock kept time? ---
	// POWF is latched after a power failure; the counters are undefined then.
	failed, err := clock.PowerFailed() // Read the power-fail flag, () → (bool, error)
	must(err)
	fmt.Println("power failed:", failed)
	if failed {
		n := time.Now()
		must(clock.SetTime(rtc.PCF8573Time{Month: int(n.Month()), Day: n.Day(), Hour: n.Hour(), Minute: n.Minute()})) // Set the clock, (PCF8573Time) → error
		fmt.Println("clock set from the host time")
		flags, err := clock.ReadFlags() // Read the flags byte, () → (PCF8573Flags, error)
		must(err)
		fmt.Printf("flags %+v\n", flags)
	}

	// --- Show the time ---
	// The chip has no seconds register, so the minute changes without warning.
	for i := 0; i < 10; i++ {
		t, err := clock.GetTime() // Read the clock, () → (PCF8573Time, error)
		must(err)
		fmt.Println(fmtTime(t))
		time.Sleep(1 * time.Second)
	}

	// --- Alarm at the next full minute ---
	// With NODA set only hours and minutes are compared; COMP is set 4 ms
	// after the minute counter advances and stays set until cleared.
	t, err := clock.GetTime() // Read the clock, () → (PCF8573Time, error)
	must(err)
	alarm := t
	alarm.Minute = (t.Minute + 1) % 60
	if alarm.Minute == 0 {
		alarm.Hour = (t.Hour + 1) % 24
	}
	must(clock.ClearAlarmFlag())      // Clear the alarm flag, () → error
	must(clock.SetAlarm(alarm))       // Set the alarm, (PCF8573Time) → error
	must(clock.SetCompareDate(false)) // Select date compare, (compareDate bool) → error
	alarm, err = clock.GetAlarm()     // Read the alarm, () → (PCF8573Time, error)
	must(err)
	fmt.Println("alarm set for", fmtTime(alarm))

	events := make(chan uint8, 1)
	must(clock.OnInterrupt(func(f uint8) { // Subscribe to alarms, (callback, intPin...) → error
		select {
		case events <- f:
		default:
		}
	}))
	fired := false
	deadline := time.Now().Add(65 * time.Second)
	for !fired && time.Now().Before(deadline) {
		select {
		case <-events:
			fired = true
		default:
			polled, err := clock.PollInterrupt() // Poll & clear COMP, () → (bool, error)
			must(err)
			fired = polled
		}
		time.Sleep(500 * time.Millisecond)
	}
	must(clock.OffInterrupt()) // Unsubscribe, () → error
	t, err = clock.GetTime()
	must(err)
	if fired {
		fmt.Println("ALARM at", fmtTime(t))
	} else {
		fmt.Println("no alarm within 65 s")
	}
	flag, err := clock.AlarmFlag() // Read the alarm flag, () → (bool, error)
	must(err)
	fmt.Println("alarm flag now:", flag)
	must(clock.ClearAlarmFlag()) // Clear the alarm flag, () → error

	// --- Trim the time ---
	// AdjustTime rounds to the nearest minute; ResetPrescaler restarts the
	// seconds at 0 (call it on a known second boundary).
	must(clock.AdjustTime())      // Round to the nearest minute, () → error
	must(clock.ResetPrescaler())  // Restart the seconds, () → error
	after, err := clock.GetTime() // Read the clock, () → (PCF8573Time, error)
	must(err)
	fmt.Println("after adjust:", fmtTime(after))

	// --- Leap day ---
	// There is no year register: in a leap year write 29 February yourself on
	// 28 February before midnight. Here only the current day is rewritten.
	must(clock.SetDay(after.Day))  // Write the days counter, (day 1–31) → error
	must(clock.ClearPowerFailed()) // Clear the power-fail flag, () → error
	fmt.Println("done")
}
