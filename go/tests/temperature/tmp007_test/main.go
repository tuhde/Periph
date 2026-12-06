//go:build linux && !tinygo

// TMP007 hardware test — Linux host.
package main

import (
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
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

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x40"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x40) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	m, err := temperature.NewTMP007Minimal(conn)
	must(err)
	s, err := temperature.NewTMP007Full(conn)
	must(err)
	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			println("PASS", label)
			passed++
		} else {
			println("FAIL", label)
			failed++
		}
	}

	id, _ := s.DeviceID()
	check("device_id", id == 0x0078)
	obj, err := m.ObjectTemperature()
	must(err)
	die, err := m.DieTemperature()
	must(err)
	check("object_temperature_plausible", obj >= -40 && obj <= 125)
	check("die_temperature_plausible", die >= -40 && die <= 125)
	raw, _ := s.ObjectTemperatureRaw()
	d := float32(raw)*0.03125 - obj
	check("raw_matches_temperature", d < 2 && d > -2)
	valid, _ := s.DataValid()
	check("data_valid", valid)
	v, _ := s.SensorVoltage()
	check("sensor_voltage_range", v > -5.12e-3 && v < 5.12e-3)
	_, err = s.ReadStatus()
	check("status_readable", err == nil)

	must(s.SetConversionRate(0))
	ct, _ := s.ConversionTime()
	check("conversion_time_fast", ct == 0.26)
	sleep(600)
	ready, _ := s.DataReady()
	check("data_ready_after_conversion", ready)
	check("conversion_rate_8_rejected", s.SetConversionRate(8) != nil)
	must(s.SetConversionRate(2))
	ct, _ = s.ConversionTime()
	check("conversion_time_default", ct == 1.01)
	must(s.SetTransientCorrection(false))
	must(s.SetTransientCorrection(true))

	must(s.SetObjectLimits(20, 40.5))
	lo, hi, _ := s.GetObjectLimits()
	check("object_limits_roundtrip", lo == 20 && hi == 40.5)
	must(s.SetDieLimits(-10, 85))
	lo, hi, _ = s.GetDieLimits()
	check("die_limits_roundtrip", lo == -10 && hi == 85)
	must(s.SetAlertMode(true))
	must(s.SetAlertMode(false))

	co, _ := s.GetCoefficients()
	check("coefficients_default_s0", co.S0 > 4.0e-14 && co.S0 < 5.0e-14)

	must(s.EnableInterrupt(temperature.TMP007SourceConversionReady))
	sleep(1200)
	st, _ := s.PollInterrupt()
	check("conversion_ready_flag", st&temperature.TMP007SourceConversionReady != 0)
	must(s.DisableInterrupt(temperature.TMP007SourceConversionReady))

	must(s.PowerDown())
	must(s.PowerUp())
	must(s.Reset())
	id, _ = s.DeviceID()
	check("reset_restores_id", id == 0x0078)
	after, err := s.ObjectTemperature()
	must(err)
	check("temperature_after_reset", after >= -40 && after <= 125)

	println("===DONE:", passed, "passed,", failed, "failed===")
	if failed != 0 {
		os.Exit(1)
	}
}
