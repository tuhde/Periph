//go:build linux && !tinygo

// MAX31341 hardware test — Linux host.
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

	conn, err := connection.NewI2CConnection(bus, rtc.MAX31341Address, nil, nil)
	must(err)
	defer conn.Close()
	clock, err := rtc.NewMAX31341Minimal(conn)
	check("construct_minimal", err == nil)
	if err != nil {
		done()
		return
	}
	must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0))
	time.Sleep(1200 * time.Millisecond)
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime()
	check("datetime_roundtrip_date", err == nil && year == 2027 && month == 1 && day == 1 && weekday == 5)
	check("datetime_roundtrip_time", err == nil && hour == 12 && minute == 0 && second <= 3)
	must(clock.SetDatetime(2105, 2, 28, 4, 23, 59, 59))
	time.Sleep(1200 * time.Millisecond)
	year, month, day, _, _, _, _, err = clock.GetDatetime()
	check("datetime_century", err == nil && year == 2105 && ((month == 2 && day == 28) || (month == 3 && day == 1)))

	full, err := rtc.NewMAX31341Full(conn)
	check("construct_full", err == nil)
	if err != nil {
		done()
		return
	}
	rev, err := full.Revision()
	check("revision", err == nil && rev == 1)
	_, err = full.ClearFlags()
	must(err)
	stopped, err := full.OscillatorStopped()
	check("oscillator_running_after_set", err == nil && !stopped)

	must(full.WriteRAM(0, []byte{0x12, 0x34, 0x56}))
	must(full.WriteRAM(60, []byte{0xCA, 0xFE, 0x42, 0x99}))
	r0, err0 := full.ReadRAM(0, 3)
	r60, err60 := full.ReadRAM(60, 4)
	check("ram_roundtrip", err0 == nil && err60 == nil && string(r0) == "\x12\x34\x56" && string(r60) == "\xCA\xFE\x42\x99")

	alarm := rtc.NewMAX31341Alarm()
	alarm.Minute, alarm.Hour, alarm.Day = 30, 6, 3
	must(full.SetAlarm(2, alarm))
	got, err := full.GetAlarm(2)
	check("alarm_roundtrip", err == nil && got == alarm)
	must(full.DisableAlarm(2))

	must(full.SetAlarm(1, rtc.NewMAX31341Alarm())) // once per second
	time.Sleep(1200 * time.Millisecond)
	af, err := full.AlarmFlag(1)
	check("alarm_flag_set", err == nil && af)
	must(full.DisableAlarm(1))

	must(full.SetTimer(16, 16, false)) // 1 s
	time.Sleep(1300 * time.Millisecond)
	flags, err := full.ClearFlags()
	check("timer_flag_set", err == nil && flags&rtc.MAX31341SourceTimer != 0)
	must(full.StopTimer())
	count, err := full.ReadTimer()
	check("timer_stopped", err == nil && (count == 0 || count == 16))

	done()
}
