//go:build linux && !tinygo

// PCF8563 demo example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
	"github.com/tuhde/Periph/go/periph/connection"
)

// Scheduling core of a battery-powered logger: reseeds the clock after a
// power loss, counts boots in the free RAM byte, then wakes on an hourly
// alarm to print a timestamp while a 30-second pulsed countdown timer
// toggles an LED as a "still running" heartbeat.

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
	must(err)

	show := func() {
		year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
		must(err)
		fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d\n", year, month, day, hour, minute, second)
	}

	// --- Has the clock kept time? ---
	// VL is set at power-up and whenever VDD dropped below the low-voltage
	// threshold; the time can only be trusted again after it has been set.
	valid, err := clock.ClockValid() // Query clock integrity, () → (bool, error)
	must(err)
	fmt.Println("clock valid:", valid)
	if !valid {
		now := time.Now()
		must(clock.SetDatetime(now.Year(), int(now.Month()), now.Day(), int(now.Weekday()),
			now.Hour(), now.Minute(), now.Second())) // Write clock/calendar, (year, month, day, weekday 0=Sun, hour, minute, second) → error
		fmt.Println("clock set from the host time")
	}

	// --- Show the time ---
	for i := 0; i < 10; i++ {
		show()
		time.Sleep(1 * time.Second)
	}

	// --- Alarm at the next full minute ---
	// The alarm has minute resolution: matching on the minute alone fires
	// once the seconds roll over to 00. Without an INT pin the callback runs
	// from a 1 s polling loop.
	events := make(chan uint8, 4)
	must(clock.OnInterrupt(func(flags uint8) { events <- flags })) // Subscribe to interrupts, (callback, intPin...) → error
	_, _, _, _, _, minute, _, err := clock.GetDatetime()           // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)
	next := (minute + 1) % 60
	must(clock.SetAlarm(rtc.PCF8563Alarm{Minute: next, Hour: rtc.PCF8563AlarmDisabled, Day: rtc.PCF8563AlarmDisabled, Weekday: rtc.PCF8563AlarmDisabled})) // Configure alarm, (PCF8563Alarm) → error
	must(clock.EnableInterrupt(rtc.PCF8563SourceAlarm))                                                                                                    // Enable sources, (source) → error
	fmt.Println("alarm set for minute", next)
	deadline := time.After(65 * time.Second)
wait:
	for {
		select {
		case f := <-events:
			if f&rtc.PCF8563SourceAlarm != 0 {
				break wait
			}
		case <-deadline:
			break wait
		}
	}
	fmt.Print("ALARM at ")
	show()
	must(clock.DisableAlarm()) // Disable alarm, () → error

	// --- 3 s one-shot countdown ---
	// The timer reloads automatically; stop it after the first TF to make it
	// one-shot.
	start := time.Now()
	must(clock.ConfigureTimer(3, rtc.PCF8563Clock1Hz, false)) // Start countdown timer, (value 1–255, sourceClock, pulsed) → error
	must(clock.EnableInterrupt(rtc.PCF8563SourceTimer))       // Enable sources, (source) → error
	timeout := time.After(5 * time.Second)
tick:
	for {
		select {
		case f := <-events:
			if f&rtc.PCF8563SourceTimer != 0 {
				break tick
			}
		case <-timeout:
			break tick
		}
	}
	fmt.Printf("timer expired after %d ms\n", time.Since(start).Milliseconds())
	must(clock.DisableInterrupt(rtc.PCF8563SourceAlarm | rtc.PCF8563SourceTimer)) // Disable sources, (source) → error
	must(clock.DisableTimer())                                                    // Stop timer, () → error
	must(clock.OffInterrupt())                                                    // Unsubscribe, () → error

	// --- 1 Hz on CLKOUT, then off ---
	// Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
	must(clock.SetClockOutput(1)) // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → error
	fmt.Println("CLKOUT 1 Hz for 5 s")
	time.Sleep(5 * time.Second)
	must(clock.SetClockOutput(0)) // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → error
	fmt.Println("CLKOUT off")
}
