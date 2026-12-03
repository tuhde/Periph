//go:build linux && !tinygo

// LM75B demo example — Linux host.
package main

import (
	"fmt"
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

func report(label string, v float32) { fmt.Printf("%s %.3f\n", label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x48"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x48) → (*I2CConnection, error)
	must(err)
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
