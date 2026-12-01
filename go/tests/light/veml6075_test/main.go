//go:build linux && !tinygo

// VEML6075 hardware test — Linux host.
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

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}
