//go:build linux && !tinygo

// TSL2591 hardware test — Linux host.
package main

import (
	"errors"
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/light"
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

func fail(what string, err error) {
	fmt.Fprintln(os.Stderr, what+":", err)
	os.Exit(2)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fail("I2C_BUS", err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x29"), 0, 8)
	if err != nil {
		fail("I2C_ADDR", err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fail("connection", err)
	}
	defer conn.Close()

	sensor, err := light.NewTSL2591Minimal(conn)
	if err != nil {
		fail("init", err)
		return
	}
	lx, err := sensor.Read()
	var sat *light.TSL2591SaturatedError
	check("read_lux_in_range", (err == nil && lx >= 0 && lx <= 100000) || errors.As(err, &sat))

	full, err := light.NewTSL2591Full(conn)
	if err != nil {
		fail("init_full", err)
		return
	}
	id, _ := full.DeviceID()
	check("device_id", id == 0x50)
	valid, _ := full.DataValid()
	check("data_valid", valid)
	_, _, err = full.ReadRaw()
	check("read_raw", err == nil)
	full.SetGain(light.TSL2591GainLow)
	full.SetIntegrationTime(light.TSL2591ATime200ms)
	check("gain_integration_roundtrip", full.Gain() == light.TSL2591GainLow && full.IntegrationTimeSetting() == light.TSL2591ATime200ms)
	it := full.IntegrationTime()
	check("integration_time_s", it > 0.1999 && it < 0.2001)
	full.SetIntegrationTime(light.TSL2591ATime100ms)
	gain, err := full.AutoGain(light.TSL2591AutoGainMinCount, light.TSL2591AutoGainMaxCount)
	check("auto_gain_valid", err == nil && gain <= light.TSL2591GainMax)
	full.SetThresholds(0, 65535, false)
	full.SetThresholds(0, 65535, true)
	check("set_persistence", full.SetPersistence(3) == nil)
	full.ForceInterrupt()
	st, _ := full.Status()
	check("force_interrupt_status", st.AInt)
	full.ClearInterrupt(false, true)
	st, _ = full.Status()
	check("clear_interrupt_status", !st.AInt && !st.NPIntr)
	pending, _ := full.PollInterrupt()
	check("poll_interrupt_none", pending == 0)
	full.Disable()
	full.Enable()
	_, _, err = full.ReadRaw()
	check("enable_reads", err == nil)
	check("reset_defaults", full.Reset() == nil && full.Gain() == light.TSL2591GainMedium)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}
