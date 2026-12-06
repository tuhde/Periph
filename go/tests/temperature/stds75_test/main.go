//go:build linux && !tinygo

// STDS75 hardware test — Linux host.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x48"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x48) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	m := temperature.NewSTDS75Minimal(conn)
	s, err := temperature.NewSTDS75Full(conn)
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
	cfg := func() uint8 {
		c, err := s.ReadConfig() // Read CONF, () → (uint8, error)
		must(err)
		return c
	}

	must(s.WriteConfig(0x00))
	sleep(150)
	t, err := m.ReadTemperature() // Read temperature, () → (float32 °C, error)
	must(err)
	check("temperature_plausible", t >= -40 && t <= 125)
	raw, err := s.ReadRaw() // Read raw count, () → (int16, error)
	must(err)
	d := float32(raw)/256 - t
	check("raw_matches_temperature", d < 1 && d > -1)
	check("default_config", cfg() == 0x00)
	tos, _ := s.GetTos()
	thys, _ := s.GetThys()
	check("default_limits", tos == 80 && thys == 75)

	must(s.SetTos(40.5)) // Set TOS, (celsius °C) → error
	tos, _ = s.GetTos()
	check("tos_roundtrip", tos == 40.5)
	must(s.SetThys(-10.5)) // Set THYS, (celsius °C) → error
	thys, _ = s.GetThys()
	check("thys_roundtrip", thys == -10.5)
	must(s.SetTos(80))
	must(s.SetThys(75))

	must(s.SetResolution(12)) // Set resolution, (bits uint8) → error
	res, _ := s.GetResolution()
	check("resolution", res == 12 && s.ConversionTime() == 1.2)
	must(s.SetResolution(9))
	must(s.SetFaultTolerance(4)) // Set fault tolerance, (count) → error
	check("fault_tolerance", (cfg()>>3)&3 == 2)
	must(s.SetFaultTolerance(1))
	must(s.SetPolarity(true)) // Set OS/INT polarity, (activeHigh bool) → error
	check("polarity", cfg()&0x04 != 0)
	must(s.SetPolarity(false))
	must(s.SetThermostatMode(true)) // Set thermostat mode, (interrupt bool) → error
	check("thermostat_mode", cfg()&0x02 != 0)
	must(s.SetThermostatMode(false))
	check("config_restored", cfg() == 0x00)

	must(s.Shutdown()) // Shut down, () → error
	sd, _ := s.IsShutdown()
	check("shutdown", sd)
	must(s.Wake()) // Wake, () → error
	sd, _ = s.IsShutdown()
	check("wake", !sd)
	sleep(150)

	// TOS below ambient makes the alert model active; restoring the defaults clears it.
	must(s.SetThys(t - 21))
	must(s.SetTos(t - 20))
	p, _ := s.PollInterrupt() // Poll the alert model, () → (bool, error)
	check("poll_interrupt_active", p)
	must(s.SetTos(80))
	must(s.SetThys(75))
	p, _ = s.PollInterrupt()
	check("poll_interrupt_clear", !p)

	println("===DONE:", passed, "passed,", failed, "failed===")
	if failed != 0 {
		os.Exit(1)
	}
}
