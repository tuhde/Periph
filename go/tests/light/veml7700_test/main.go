//go:build linux && !tinygo

// VEML7700 hardware test — Linux host.
package main

import (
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x10"), 0, 8)
	if err != nil {
		fail("I2C_ADDR", err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fail("connection", err)
	}
	defer conn.Close()

	sensor, err := light.NewVEML7700Minimal(conn)
	if err != nil {
		fail("init", err)
		return
	}
	lux, err := sensor.ReadLux()
	check("read_lux_range", err == nil && lux >= 0 && lux <= 4405)

	full, err := light.NewVEML7700Full(conn)
	if err != nil {
		fail("init_full", err)
		return
	}
	id, err := full.ReadID()
	check("read_id", err == nil && uint8(id) == light.VEML7700DeviceID)
	_, err = full.ReadRaw()
	check("read_raw", err == nil)
	_, err = full.ReadWhite()
	check("read_white", err == nil)
	check("resolution_default", full.Resolution() > 0.06719 && full.Resolution() < 0.06721)
	check("gain_roundtrip", full.SetGain(2) == nil && full.GetGain() == 2)
	check("integration_roundtrip", full.SetIntegrationTime(200) == nil && full.GetIntegrationTime() == 200)
	check("resolution_changed", full.Resolution() > 0.01679 && full.Resolution() < 0.01681)
	check("restore_defaults", full.SetGain(1) == nil && full.SetIntegrationTime(100) == nil)
	check("persistence", full.SetPersistence(4) == nil)
	check("set_thresholds", full.SetThresholds(100, 20000) == nil)
	low, high, err := full.GetThresholds()
	check("thresholds_roundtrip", err == nil && low == 100 && high == 20000)
	check("flags_enable", full.EnableThresholdFlags(true) == nil)
	flags, err := full.ReadInterruptFlags()
	check("interrupt_flags_mask", err == nil && flags&^0xC000 == 0)
	check("flags_disable", full.EnableThresholdFlags(false) == nil && full.SetPersistence(1) == nil)
	check("power_saving", full.SetPowerSaving(1, true) == nil && full.SetPowerSaving(1, false) == nil)
	check("shutdown_wake", full.Shutdown() == nil && full.Wake() == nil)
	autoLux, err := full.AutoRange()
	raw, _ := full.ReadRaw()
	atLimit := (full.GetGain() == 0.125 && full.GetIntegrationTime() == 25) ||
		(full.GetGain() == 2 && full.GetIntegrationTime() == 800)
	check("auto_range_lux", err == nil && autoLux >= 0)
	check("auto_range_window", (raw >= light.VEML7700AutoLow && raw <= light.VEML7700AutoHigh) || atLimit)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}
