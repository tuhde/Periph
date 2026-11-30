//go:build linux && !tinygo

// VEML6070 hardware test — Linux host.
//
// Uses /dev/i2c-N at addresses 0x38, 0x39 and the ARA 0x18 and runs the VEML6070 check
// sequence. Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	open := func(addr uint8) *connection.I2CConnection {
		c, err := connection.NewI2CConnection(bus, addr, nil, nil)
		if err != nil {
			fmt.Fprintln(os.Stderr, "connection:", err)
			os.Exit(2)
		}
		return c
	}
	conn, connMSB, ara := open(0x38), open(0x39), open(0x18)
	defer conn.Close()
	defer connMSB.Close()
	defer ara.Close()

	chip := light.NewVEML6070Full(conn, connMSB, ara)

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Printf("PASS %s\n", label)
			passed++
		} else {
			fmt.Printf("FAIL %s\n", label)
			failed++
		}
	}

	check("init", chip.Init() == nil)
	check("init_command", chip.Command() == 0x06)
	check("integration_time_default", chip.GetIntegrationTime() == 1)
	r, err := chip.RefreshTime(300)
	check("refresh_time_300k", err == nil && math.Abs(float64(r)-0.125) < 1e-6)
	time.Sleep(250 * time.Millisecond)
	_, err = chip.ReadUva()
	check("read_uva", err == nil)
	e, err := chip.ReadIrradiance(300)
	check("read_irradiance_range", err == nil && e >= 0 && e <= 2000)
	for _, f := range []float32{0.5, 2, 4, 1} {
		err := chip.SetIntegrationTime(f)
		check(fmt.Sprintf("integration_time_%v", f), err == nil && chip.GetIntegrationTime() == f)
	}
	check("integration_time_invalid", chip.SetIntegrationTime(3) != nil)
	time.Sleep(250 * time.Millisecond)
	_, err = chip.ReadUva()
	check("read_uva_after_it", err == nil)
	check("shutdown_bit", chip.Shutdown() == nil && chip.Command()&0x01 == 0x01)
	check("wake_bit", chip.Wake() == nil && chip.Command() == 0x06)
	check("set_ack_145", chip.SetAck(true, 145) == nil && chip.Command() == 0x36)
	check("disable_interrupt", chip.DisableInterrupt() == nil && chip.Command() == 0x16)
	check("enable_interrupt_102", chip.EnableInterrupt(102) == nil && chip.Command() == 0x26)
	p, err := chip.PollInterrupt()
	check("poll_interrupt_value", err == nil && (p == 0 || p == 1))
	check("disable_interrupt_final", chip.DisableInterrupt() == nil)
	p, err = chip.PollInterrupt()
	check("poll_interrupt_released", err == nil && p == 0)
	time.Sleep(250 * time.Millisecond)
	_, err = chip.ReadUva()
	check("read_uva_final", err == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed != 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
