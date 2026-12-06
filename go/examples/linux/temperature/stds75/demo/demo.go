//go:build linux && !tinygo

// STDS75 demo example — Linux host.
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

	// Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt
	// mode; warm the sensor with a finger to trigger it. Then shutdown/wake and
	// the defaults (TOS 80 °C, THYS 75 °C) are restored.
	s, err := temperature.NewSTDS75Full(conn) // Create STDS75 Full driver, (conn) → (*STDS75Full, error)
	must(err)

	// --- Power-on configuration ---
	cfg, _ := s.ReadConfig() // Read CONF, () → (uint8, error)
	println("config", cfg)
	tos0, _ := s.GetTos()   // Read TOS, () → (float32 °C, error)
	thys0, _ := s.GetThys() // Read THYS, () → (float32 °C, error)
	report("tos", tos0)
	report("thys", thys0)

	// --- One reading per conversion time at 9, 10, 11 and 12 bit ---
	for bits := uint8(9); bits <= 12; bits++ {
		must(s.SetResolution(bits)) // Set resolution, (bits uint8) → error
		wait := s.ConversionTime()  // Read conversion time, () → float32 s
		start := time.Now()
		sleep(int(wait * 1000))
		t, err := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
		must(err)
		got, _ := s.GetResolution() // Read resolution, () → (uint8, error)
		println(got, "bit")
		report("temperature", t)
		report("elapsed s", float32(time.Since(start).Seconds()))
	}
	raw, _ := s.ReadRaw() // Read raw value, () → (int16, error)
	println("raw", raw)
	must(s.SetResolution(9)) // Set resolution, (bits uint8) → error
	// --- Thermal watchdog ---
	must(s.SetTos(30))              // Set TOS, (celsius °C) → error
	must(s.SetThys(28))             // Set THYS, (celsius °C) → error
	must(s.SetFaultTolerance(2))    // Set fault tolerance, (count) → error
	must(s.SetThermostatMode(true)) // Set thermostat mode, (interrupt bool) → error
	tos, _ := s.GetTos()            // Read TOS, () → (float32 °C, error)
	thys, _ := s.GetThys()          // Read THYS, () → (float32 °C, error)
	report("tos", tos)
	report("thys", thys)
	println("warm the sensor with a finger ...")
	for i := 0; i < 30; i++ {
		t, err := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
		must(err)
		active, err := s.PollInterrupt() // Poll the alert model, () → (bool, error)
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
	sleep(200)
	awake, _ := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
	report("awake", awake)

	// --- Restore the power-on defaults ---
	must(s.WriteConfig(0x00)) // Write CONF, (value) → error
	must(s.SetTos(80))        // Set TOS, (celsius °C) → error
	must(s.SetThys(75))       // Set THYS, (celsius °C) → error
}
