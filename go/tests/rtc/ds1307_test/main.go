//go:build linux && !tinygo

// DS1307 hardware test — Linux host.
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

	conn, err := connection.NewI2CConnection(bus, rtc.DS1307Address, nil, nil)
	must(err)
	defer conn.Close()
	clock, err := rtc.NewDS1307Minimal(conn)
	check("construct_minimal", err == nil)
	if err != nil {
		done()
		return
	}
	must(clock.SetDatetime(2026, 11, 29, 7, 12, 0, 0))
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime()
	check("datetime_roundtrip_date", err == nil && year == 2026 && month == 11 && day == 29 && weekday == 7)
	check("datetime_roundtrip_time", err == nil && hour == 12 && minute == 0 && second <= 2)

	full, err := rtc.NewDS1307Full(conn)
	check("construct_full", err == nil)
	if err != nil {
		done()
		return
	}
	running, err := full.IsRunning()
	valid, err2 := full.Valid()
	check("running_after_set_datetime", err == nil && err2 == nil && running && valid)

	must(full.Halt())
	running, err = full.IsRunning()
	check("halted", err == nil && !running)
	must(full.Start())
	running, err = full.IsRunning()
	check("restarted", err == nil && running)

	must(full.SetTime(21, 15, 0))
	h, m, s, err := full.GetTime()
	check("time_roundtrip", err == nil && h == 21 && m == 15 && s <= 2)
	must(full.SetDate(2024, 2, 29, 4))
	y, mo, d, wd, err := full.GetDate()
	check("date_roundtrip", err == nil && y == 2024 && mo == 2 && d == 29 && wd == 4)

	must(full.SetHourMode(true))
	h, _, _, err = full.GetTime()
	check("hour_mode_12h_keeps_hour", err == nil && h == 21)
	must(full.SetHourMode(false))
	h, _, _, err = full.GetTime()
	check("hour_mode_24h_keeps_hour", err == nil && h == 21)

	must(full.SetSquareWave(1))
	c, err := full.GetControl()
	check("square_wave_1hz", err == nil && c&0x13 == 0x10)
	must(full.SetOutput(true))
	c, err = full.GetControl()
	check("output_high", err == nil && c&0x90 == 0x80)
	must(full.SetOutput(false))
	c, err = full.GetControl()
	check("output_low", err == nil && c&0x90 == 0x00)

	must(full.WriteRAM(0, []byte("Periph")))
	b, err := full.ReadRAM(0, 6)
	check("ram_roundtrip", err == nil && string(b) == "Periph")
	must(full.WriteRAM(55, []byte{0x5A}))
	b, err = full.ReadRAM(55, 1)
	check("ram_last_byte", err == nil && len(b) == 1 && b[0] == 0x5A)

	done()
}
