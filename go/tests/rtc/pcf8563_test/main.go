//go:build linux && !tinygo

// PCF8563 hardware test — Linux host.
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

var passed, failed int

func check(label string, cond bool) {
	if cond {
		fmt.Println("PASS", label)
		passed++
	} else {
		fmt.Println("FAIL", label)
		failed++
	}
}

func must(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(2)
	}
}

func done() {
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.PCF8563Address, nil, nil)
	must(err)
	defer conn.Close()
	clock, err := rtc.NewPCF8563Minimal(conn)
	check("construct_minimal", err == nil)
	if err != nil {
		done()
		return
	}
	must(clock.SetDatetime(2026, 9, 23, 3, 14, 30, 0))
	year, month, day, weekday, hour, minute, _, err := clock.GetDatetime()
	check("get_datetime_roundtrip", err == nil && year == 2026 && month == 9 && day == 23 && weekday == 3 &&
		hour == 14 && (minute == 30 || minute == 31))

	full, err := rtc.NewPCF8563Full(conn)
	check("construct_full", err == nil)
	if err != nil {
		done()
		return
	}
	valid, err := full.ClockValid()
	check("clock_valid_after_set_datetime", err == nil && valid)

	alarm := rtc.PCF8563Alarm{Minute: 15, Hour: 6, Day: rtc.PCF8563AlarmDisabled, Weekday: rtc.PCF8563AlarmDisabled}
	must(full.SetAlarm(alarm))
	got, err := full.GetAlarm()
	check("alarm_roundtrip", err == nil && got == alarm)
	must(full.DisableAlarm())
	got, err = full.GetAlarm()
	check("alarm_disabled", err == nil && got == rtc.PCF8563Alarm{Minute: -1, Hour: -1, Day: -1, Weekday: -1})
	must(full.ClearAlarmFlag())
	af, err := full.AlarmFlag()
	check("alarm_flag_clear", err == nil && !af)

	// Countdown timer at 64 Hz from 64 counts expires after ~1 s.
	_, _ = full.PollInterrupt()
	must(full.ConfigureTimer(64, rtc.PCF8563Clock64Hz, false))
	time.Sleep(1500 * time.Millisecond)
	flags, err := full.PollInterrupt()
	check("timer_fires", err == nil && flags&rtc.PCF8563SourceTimer != 0)
	must(full.DisableTimer())

	must(full.SetCentury(1))
	_, month, _, _, _, _, _, err = full.GetDatetime()
	check("century_keeps_month", err == nil && month == 9)
	must(full.SetCentury(0))
	must(full.SetClockOutput(0))

	done()
}
