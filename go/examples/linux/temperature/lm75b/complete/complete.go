//go:build linux && !tinygo

// LM75B complete example — Linux host.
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

	s, err := temperature.NewLM75BFull(conn) // Create LM75B Full driver, (conn) → (*LM75BFull, error)
	// reads Conf once into a shadow copy
	must(err)

	t, err := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
	// decodes Temp, 11 bits, 0.125 °C two's complement
	must(err)
	report("temperature", t)
	raw, err := s.ReadRaw() // Read raw count, () → (int16, error)
	// signed 11-bit count, 0.125 °C per LSB
	must(err)
	println("raw", raw)

	c, err := s.ReadConfig() // Read Conf, () → (uint8, error)
	// reset value 0x00
	must(err)
	println("config", c)
	must(s.WriteConfig(0x00)) // Write Conf, (value) → error
	// bits 7:5 are forced to 0

	must(s.SetTos(30)) // Set Tos, (celsius °C) → error
	// rounded to 0.5 °C, clamped to -55..+125 °C
	must(s.SetThyst(28)) // Set Thyst, (celsius °C) → error
	// rounded to 0.5 °C, clamped to -55..+125 °C
	tos, err := s.GetTos() // Read Tos, () → (float32 °C, error)
	// 9 bits, 0.5 °C per LSB
	must(err)
	report("tos", tos)
	thyst, err := s.GetThyst() // Read Thyst, () → (float32 °C, error)
	// 9 bits, 0.5 °C per LSB
	must(err)
	report("thyst", thyst)

	must(s.SetFaultQueue(2)) // Set fault queue, (count) → error
	// 1, 2, 4 or 6 consecutive conversions
	must(s.SetOSPolarity(false)) // Set OS polarity, (activeHigh bool) → error
	// OS_POL bit, false = active low
	must(s.SetOSMode(true)) // Set OS mode, (interrupt bool) → error
	// OS_COMP_INT bit, true = interrupt mode

	must(s.Shutdown()) // Shut down, () → error
	// SHUTDOWN bit, Temp keeps its last value
	sd, err := s.IsShutdown() // Read shutdown state, () → (bool, error)
	// Conf bit 0
	must(err)
	println("shutdown", sd)
	must(s.Wake()) // Wake, () → error
	// next result after <= 100 ms
	sleep(100)

	must(s.OnInterrupt(func(c float32) { report("OS at", c) })) // Subscribe to OS, (callback) → error
	// callback(temperatureC)
	active, err := s.PollInterrupt() // Poll the OS model, () → (bool, error)
	// reads Temp (resets an interrupt-mode OS), Tos, Thyst
	must(err)
	println("OS active", active)
	sleep(3000)
	must(s.OffInterrupt()) // Unsubscribe, () → error
	// stop delivery

	must(s.WriteConfig(0x00)) // Write Conf, (value) → error
	// back to the power-on default
	must(s.SetTos(80))   // Set Tos, (celsius °C) → error
	must(s.SetThyst(75)) // Set Thyst, (celsius °C) → error
}
