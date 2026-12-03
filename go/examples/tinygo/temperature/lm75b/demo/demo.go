//go:build tinygo

// LM75B demo example — TinyGo (Raspberry Pi Pico W).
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

// report prints a value in milli-units (TinyGo's println has no float formatting).
func report(label string, v float32) { println(label, "(milli)", int32(v*1000)) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, temperature.LM75BI2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x48) → *I2CConnection
	defer conn.Close()

	// Thermal watchdog: Tos 30 °C, Thyst 28 °C, fault queue 2, OS in interrupt
	// mode; warm the sensor with a finger to trigger it. Then shutdown/wake and
	// the defaults (Tos 80 °C, Thyst 75 °C) are restored.
	s, err := temperature.NewLM75BFull(conn) // Create LM75B Full driver, (conn) → (*LM75BFull, error)
	must(err)

	// --- Thermal watchdog ---
	must(s.SetTos(30))       // Set Tos, (celsius °C) → error
	must(s.SetThyst(28))     // Set Thyst, (celsius °C) → error
	must(s.SetFaultQueue(2)) // Set fault queue, (count) → error
	must(s.SetOSMode(true))  // Set OS mode, (interrupt bool) → error
	tos, _ := s.GetTos()     // Read Tos, () → (float32 °C, error)
	thyst, _ := s.GetThyst() // Read Thyst, () → (float32 °C, error)
	report("tos", tos)
	report("thyst", thyst)
	println("warm the sensor with a finger ...")
	for i := 0; i < 30; i++ {
		t, err := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
		must(err)
		active, err := s.PollInterrupt() // Poll the OS model, () → (bool, error)
		must(err)
		report("temperature", t)
		println("OS active", active)
		sleep(1000)
	}

	// --- Shutdown and wake ---
	must(s.Shutdown())      // Shut down, () → error
	sd, _ := s.IsShutdown() // Read shutdown state, () → (bool, error)
	println("shutdown", sd)
	sleep(2000)
	frozen, _ := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
	report("frozen", frozen)
	must(s.Wake()) // Wake, () → error
	sleep(100)
	awake, _ := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
	report("awake", awake)

	// --- Restore the power-on defaults ---
	must(s.WriteConfig(0x00)) // Write Conf, (value) → error
	must(s.SetTos(80))        // Set Tos, (celsius °C) → error
	must(s.SetThyst(75))      // Set Thyst, (celsius °C) → error
}
