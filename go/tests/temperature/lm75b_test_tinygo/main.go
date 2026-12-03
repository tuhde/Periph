//go:build tinygo

// LM75B hardware test — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, temperature.LM75BI2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x48) → *I2CConnection
	defer conn.Close()

	m := temperature.NewLM75BMinimal(conn)
	s, err := temperature.NewLM75BFull(conn)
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
		c, err := s.ReadConfig() // Read Conf, () → (uint8, error)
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
	d := float32(raw)*0.125 - t
	check("raw_matches_temperature", d < 1 && d > -1)
	check("default_config", cfg() == 0x00)
	tos, _ := s.GetTos()
	thyst, _ := s.GetThyst()
	check("default_limits", tos == 80 && thyst == 75)

	must(s.SetTos(40.5)) // Set Tos, (celsius °C) → error
	tos, _ = s.GetTos()
	check("tos_roundtrip", tos == 40.5)
	must(s.SetThyst(-10.5)) // Set Thyst, (celsius °C) → error
	thyst, _ = s.GetThyst()
	check("thyst_roundtrip", thyst == -10.5)
	must(s.SetTos(80))
	must(s.SetThyst(75))

	must(s.SetFaultQueue(4)) // Set fault queue, (count) → error
	check("fault_queue", (cfg()>>3)&3 == 2)
	must(s.SetFaultQueue(1))
	must(s.SetOSPolarity(true)) // Set OS polarity, (activeHigh bool) → error
	check("os_polarity", cfg()&0x04 != 0)
	must(s.SetOSPolarity(false))
	must(s.SetOSMode(true)) // Set OS mode, (interrupt bool) → error
	check("os_mode", cfg()&0x02 != 0)
	must(s.SetOSMode(false))
	check("config_restored", cfg() == 0x00)

	must(s.Shutdown()) // Shut down, () → error
	sd, _ := s.IsShutdown()
	check("shutdown", sd)
	must(s.Wake()) // Wake, () → error
	sd, _ = s.IsShutdown()
	check("wake", !sd)
	sleep(150)

	// Tos below ambient makes the OS model active; restoring the defaults clears it.
	must(s.SetThyst(t - 21))
	must(s.SetTos(t - 20))
	p, _ := s.PollInterrupt() // Poll the OS model, () → (bool, error)
	check("poll_interrupt_active", p)
	must(s.SetTos(80))
	must(s.SetThyst(75))
	p, _ = s.PollInterrupt()
	check("poll_interrupt_clear", !p)

	println("===DONE:", passed, "passed,", failed, "failed===")
	if failed != 0 {
		println("exit")
	}
}
