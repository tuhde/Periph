//go:build linux && !tinygo

// BQ32000 hardware test — Linux host.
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

	conn, err := connection.NewI2CConnection(bus, rtc.BQ32000Address, nil, nil)
	must(err)
	defer conn.Close()
	clock, err := rtc.NewBQ32000Minimal(conn)
	check("construct_minimal", err == nil)
	if err != nil {
		done()
		return
	}
	must(clock.SetDatetime(2026, 11, 28, 6, 12, 0, 0))
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime()
	check("datetime_roundtrip_date", err == nil && year == 2026 && month == 11 && day == 28 && weekday == 6)
	check("datetime_roundtrip_time", err == nil && hour == 12 && minute == 0 && second <= 2)

	full, err := rtc.NewBQ32000Full(conn)
	check("construct_full", err == nil)
	if err != nil {
		done()
		return
	}
	failed, err := full.OscillatorFailed()
	check("oscillator_fail_cleared_by_set_datetime", err == nil && !failed)

	must(full.SetCentury(true, 1))
	en, cent, err := full.GetCentury()
	check("century_roundtrip", err == nil && en && cent == 1)
	_, _, _, _, hour, _, _, err = full.GetDatetime()
	check("century_keeps_hour", err == nil && hour == 12)
	must(full.SetCentury(false, 0))

	must(full.SetCalibration(12.2))
	ppm, err := full.GetCalibration()
	check("calibration_positive", err == nil && ppm > 12.197 && ppm < 12.217)
	must(full.SetCalibration(-20))
	ppm, err = full.GetCalibration()
	check("calibration_negative", err == nil && ppm < -20.335 && ppm > -20.355)
	must(full.SetCalibration(0))

	must(full.SetIRQ(false))
	v, err := full.ReadRegister(0x07)
	check("irq_low", err == nil && v&0xC0 == 0x00)
	must(full.SetIRQ(true))
	v, err = full.ReadRegister(0x07)
	check("irq_high", err == nil && v&0xC0 == 0x80)

	must(full.DisableTrickleCharge())
	cfg2, err1 := full.ReadRegister(0x09)
	tch2, err2 := full.ReadRegister(0x08)
	check("trickle_disabled", err1 == nil && err2 == nil && cfg2&0x0F == 0x0A && tch2&0x20 == 0)

	done()
}
