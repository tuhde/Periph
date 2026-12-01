//go:build tinygo

// PCF8573 hardware test — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
	"github.com/tuhde/Periph/go/periph/connection"
)

var passed, failed int

func check(label string, cond bool) {
	if cond {
		println("PASS", label)
		passed++
	} else {
		println("FAIL", label)
		failed++
	}
}

func must(err error) {
	if err != nil {
		println("error:", err.Error())
	}
}

func done() {
	print("===DONE: ", passed, " passed, ", failed, " failed===\n")
}

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, rtc.PCF8573Address, nil, nil)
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
