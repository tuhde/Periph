//go:build tinygo

// VCNL4200 hardware test — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/light"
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

func fail(what string, err error) {
	println(what+":", err)
}

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, light.VCNL4200I2CAddress, nil, nil)
	defer conn.Close()

	sensor, err := light.NewVCNL4200Minimal(conn)
	if err != nil {
		fail("init", err)
		return
	}
	lx, err := sensor.ReadLux()
	check("read_lux_range", err == nil && lx >= 0 && lx <= 1573)
	_, err = sensor.ReadProximity()
	check("read_proximity", err == nil)

	full, err := light.NewVCNL4200Full(conn)
	if err != nil {
		fail("init_full", err)
		return
	}
	id, _ := full.DeviceID()
	check("device_id", id&0xF0FF == 0x1058)
	_, err = full.ReadALS()
	check("read_als", err == nil)
	full.SetALSInterruptChannel(false)
	_, err = full.ReadWhite()
	check("read_white", err == nil)
	full.SetALSIntegrationTime(100)
	it, _ := full.ALSIntegrationTime()
	check("als_integration_roundtrip", it == 100)
	full.SetALSIntegrationTime(50)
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
	check("ps_options", full.SetPSCancellation(0) == nil && full.SetPSSunlight(false, false, false, false) == nil &&
		full.SetPSSmartPersistence(false) == nil)
	full.SetPSActiveForce(true)
	_, err = full.TriggerPS()
	check("trigger_ps", err == nil)
	full.SetPSActiveForce(false)
	check("logic_output", full.SetPSLogicOutput(true) == nil && full.SetPSLogicOutput(false) == nil)
	check("enable_interrupt", full.EnableInterrupt(light.VCNL4200SourcePSClose|light.VCNL4200SourceALSHigh) == nil)
	_, err = full.PollInterrupt()
	check("poll_interrupt", err == nil)
	_, err = full.Status()
	check("status", err == nil)
	check("disable_interrupt", full.DisableInterrupt(light.VCNL4200SourcePSClose|light.VCNL4200SourceALSHigh) == nil)
	check("power_control", full.PSDisable() == nil && full.ALSDisable() == nil && full.PSEnable() == nil &&
		full.ALSEnable() == nil)

	print("===DONE: ", passed, " passed, ", failed, " failed===\n")
}
