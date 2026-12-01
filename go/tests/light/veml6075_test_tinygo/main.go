//go:build tinygo

// VEML6075 hardware test — TinyGo (Raspberry Pi Pico W).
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
	conn := connection.NewI2CConnection(machine.I2C0, light.VEML6075I2CAddress, nil, nil)
	defer conn.Close()

	sensor, err := light.NewVEML6075Minimal(conn)
	if err != nil {
		fail("init", err)
		return
	}
	r, err := sensor.Read()
	check("read", err == nil && r.UVIndex == r.UVIndex)

	full, err := light.NewVEML6075Full(conn)
	if err != nil {
		fail("init_full", err)
		return
	}
	id, err := full.DeviceID()
	check("device_id", err == nil && id&light.VEML6075DeviceIDMask == light.VEML6075DeviceID)
	_, err = full.ReadAll()
	check("read_all", err == nil)
	_, _, err = full.ReadComp()
	check("read_comp", err == nil)
	uvaW, err1 := full.ReadUVAIrradiance()
	uvbW, err2 := full.ReadUVBIrradiance()
	check("irradiance", err1 == nil && err2 == nil && uvaW >= 0 && uvbW >= 0)
	check("set_integration_time", full.SetIntegrationTime(200) == nil)
	ms, err := full.GetIntegrationTime()
	check("integration_roundtrip", err == nil && ms == 200)
	check("restore_integration_time", full.SetIntegrationTime(100) == nil)
	check("high_dynamic", full.SetHighDynamic(true) == nil && full.SetHighDynamic(false) == nil)
	check("power_control", full.Shutdown() == nil && full.PowerOn() == nil)
	check("active_force_on", full.SetActiveForce(true) == nil)
	_, err = full.Trigger()
	check("trigger", err == nil)
	check("active_force_off", full.SetActiveForce(false) == nil)

	print("===DONE: ", passed, " passed, ", failed, " failed===\n")
}
