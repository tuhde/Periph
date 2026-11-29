//go:build linux && !tinygo

// VCNL4040 hardware test — Linux host.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x60"), 0, 8)
	if err != nil {
		fail("I2C_ADDR", err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fail("connection", err)
	}
	defer conn.Close()

	sensor, err := light.NewVCNL4040Minimal(conn)
	if err != nil {
		fail("init", err)
		return
	}
	lx, err := sensor.ReadLux()
	check("read_lux_range", err == nil && lx >= 0 && lx <= 6553.5)
	_, err = sensor.ReadProximity()
	check("read_proximity", err == nil)

	full, err := light.NewVCNL4040Full(conn)
	if err != nil {
		fail("init_full", err)
		return
	}
	id, _ := full.DeviceID()
	check("device_id", id == 0x0186)
	_, err = full.ReadALS()
	check("read_als", err == nil)
	full.SetWhiteChannel(true)
	_, err = full.ReadWhite()
	check("read_white", err == nil)
	full.SetALSIntegrationTime(160)
	it, _ := full.ALSIntegrationTime()
	check("als_integration_roundtrip", it == 160)
	full.SetALSIntegrationTime(80)
	check("set_als_persistence", full.SetALSPersistence(2) == nil)
	full.SetALSThresholds(100, 20000)
	lo, hi, err := full.ALSThresholds()
	check("als_thresholds_roundtrip", err == nil && lo == 100 && hi == 20000)
	check("ps_configuration", full.SetPSResolution(16) == nil && full.SetPSDuty(160) == nil &&
		full.SetPSIntegrationTime(1) == nil && full.SetPSPersistence(2) == nil &&
		full.SetPSMultiPulse(1) == nil && full.SetLEDCurrent(50) == nil)
	full.SetPSThresholds(300, 1000)
	lo, hi, err = full.PSThresholds()
	check("ps_thresholds_roundtrip", err == nil && lo == 300 && hi == 1000)
	check("ps_options", full.SetPSCancellation(0) == nil && full.SetPSSunlightCancel(false) == nil &&
		full.SetPSSmartPersistence(false) == nil)
	full.SetPSActiveForce(true)
	_, err = full.TriggerPS()
	check("trigger_ps", err == nil)
	full.SetPSActiveForce(false)
	check("logic_output", full.SetPSLogicOutput(true) == nil && full.SetPSLogicOutput(false) == nil)
	check("enable_interrupt", full.EnableInterrupt(light.VCNL4040SourcePSClose|light.VCNL4040SourceALSHigh) == nil)
	_, err = full.PollInterrupt()
	check("poll_interrupt", err == nil)
	_, err = full.Status()
	check("status", err == nil)
	check("disable_interrupt", full.DisableInterrupt(light.VCNL4040SourcePSClose|light.VCNL4040SourceALSHigh) == nil)
	check("power_control", full.PSDisable() == nil && full.ALSDisable() == nil && full.PSEnable() == nil &&
		full.ALSEnable() == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}
