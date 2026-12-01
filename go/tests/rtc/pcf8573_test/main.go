//go:build linux && !tinygo

// PCF8573 hardware test — Linux host.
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

	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x68"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	must(err)
	defer conn.Close()

	clock := rtc.NewPCF8573Minimal(conn)
	must(clock.SetTime(rtc.PCF8573Time{Month: 9, Day: 23, Hour: 12, Minute: 0}))
	t, err := clock.GetTime()
	check("time_roundtrip", err == nil && t == rtc.PCF8573Time{Month: 9, Day: 23, Hour: 12, Minute: 0})

	full := rtc.NewPCF8573Full(conn)
	pf, err := full.PowerFailed()
	check("power_failed_clear_after_set_time", err == nil && !pf)

	alarm := rtc.PCF8573Time{Month: 12, Day: 31, Hour: 6, Minute: 15}
	must(full.SetAlarm(alarm))
	got, err := full.GetAlarm()
	check("alarm_roundtrip", err == nil && got == alarm)
	must(full.SetCompareDate(false))
	flags, err := full.ReadFlags()
	check("noda_set", err == nil && flags.NODA)
	must(full.SetCompareDate(true))
	flags, err = full.ReadFlags()
	check("noda_reset", err == nil && !flags.NODA)
	must(full.ClearAlarmFlag())
	af, err := full.AlarmFlag()
	check("alarm_flag_clear", err == nil && !af)

	must(full.SetDay(29))
	t, err = full.GetTime()
	check("set_day", err == nil && t.Day == 29)
	must(full.ClearPowerFailed())
	t, err = full.GetTime()
	check("time_kept_after_clear_power_failed", err == nil && t.Month == 9 && t.Day == 29)
	must(full.ResetPrescaler())

	done()
}
