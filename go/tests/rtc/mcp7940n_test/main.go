//go:build linux && !tinygo

// MCP7940N hardware test — Linux host.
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

	conn, err := connection.NewI2CConnection(bus, rtc.MCP7940NAddress, nil, nil)
	must(err)
	defer conn.Close()
	clock, err := rtc.NewMCP7940NMinimal(conn)
	check("construct_minimal", err == nil)
	if err != nil {
		done()
		return
	}
	must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0))
	time.Sleep(1200 * time.Millisecond)
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime()
	check("datetime_roundtrip_date", err == nil && year == 2027 && month == 1 && day == 1 && weekday == 5)
	check("datetime_roundtrip_time", hour == 12 && minute == 0 && second >= 1 && second <= 3)

	full, err := rtc.NewMCP7940NFull(conn)
	check("construct_full", err == nil)
	if err != nil {
		done()
		return
	}
	running, err := full.OscillatorRunning()
	check("oscillator_running", err == nil && running)
	must(full.EnableBattery(true))
	_, _, _, weekday, _, _, _, err = full.GetDatetime()
	check("battery_keeps_weekday", err == nil && weekday == 5)

	must(full.SetDatetime(2028, 2, 29, 2, 23, 59, 59))
	leap, err := full.IsLeapYear()
	check("leap_year", err == nil && leap)

	must(full.WriteSRAM(0, []byte{0x12, 0x34, 0x56}))
	must(full.WriteSRAM(60, []byte{0xCA, 0xFE, 0x42, 0x99}))
	b0, err0 := full.ReadSRAM(0, 3)
	b60, err60 := full.ReadSRAM(60, 4)
	check("sram_roundtrip", err0 == nil && err60 == nil && string(b0) == "\x12\x34\x56" && string(b60) == "\xCA\xFE\x42\x99")

	must(full.SetAlarm(0, rtc.MCP7940NAlarm{Minute: 30, Hour: 6, Weekday: 3, Date: 15, Month: 7, Match: rtc.MCP7940NMatchAll}))
	a, err := full.GetAlarm(0)
	check("alarm_roundtrip", err == nil && a.Second == 0 && a.Minute == 30 && a.Hour == 6 && a.Weekday == 3 &&
		a.Date == 15 && a.Month == 7 && a.Match == rtc.MCP7940NMatchAll && a.Enabled)
	must(full.DisableAlarm(0))

	_, _, _, _, _, _, second, _ = full.GetDatetime()
	must(full.SetAlarm(1, rtc.MCP7940NAlarm{Second: (second + 1) % 60, Date: 1, Month: 1, Match: rtc.MCP7940NMatchSeconds}))
	time.Sleep(1500 * time.Millisecond)
	flags, err := full.PollInterrupt()
	check("alarm_flag_set", err == nil && flags&rtc.MCP7940NSourceAlarm1 != 0)
	flag, err := full.AlarmFlag(1)
	check("alarm_flag_cleared", err == nil && !flag)
	must(full.DisableAlarm(1))

	must(full.SetTrim(10, false))
	trim, err := full.GetTrim()
	check("trim_roundtrip", err == nil && trim > 10.07 && trim < 10.27)
	must(full.SetTrim(0, false))

	done()
}
