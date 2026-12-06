//go:build linux && !tinygo

// STDS75 complete example — Linux host.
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

	s, err := temperature.NewSTDS75Full(conn) // Create STDS75 Full driver, (conn) → (*STDS75Full, error)
	// reads CONF once into a shadow copy
	must(err)

	t, err := s.ReadTemperature() // Read temperature, () → (float32 °C, error)
	// decodes TEMP, two's-complement word / 256
	must(err)
	report("temperature", t)
	raw, err := s.ReadRaw() // Read raw count, () → (int16, error)
	// signed 16-bit value, raw / 256 = °C
	must(err)
	println("raw", raw)

	c, err := s.ReadConfig() // Read CONF, () → (uint8, error)
	// reset value 0x00
	must(err)
	println("config", c)
	must(s.WriteConfig(0x00)) // Write CONF, (value) → error
	// bit 7 is forced to 0

	must(s.SetTos(30)) // Set TOS, (celsius °C) → error
	// rounded to 0.0625 °C, clamped to -55..+125 °C
	must(s.SetThys(28)) // Set THYS, (celsius °C) → error
	// rounded to 0.0625 °C, clamped to -55..+125 °C
	tos, err := s.GetTos() // Read TOS, () → (float32 °C, error)
	// 12 bits, 0.0625 °C per LSB
	must(err)
	report("tos", tos)
	thys, err := s.GetThys() // Read THYS, () → (float32 °C, error)
	// 12 bits, 0.0625 °C per LSB
	must(err)
	report("thys", thys)

	must(s.SetResolution(12)) // Set resolution, (bits uint8) → error
	// RC1:RC0, 9..12 bits (LSB 0.5 .. 0.0625 °C)
	bits, _ := s.GetResolution() // Read resolution, () → (uint8, error)
	println("resolution", bits)
	report("conversion time", s.ConversionTime()) // Read conversion time, () → float32 s
	// 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit
	must(s.SetResolution(9)) // Set resolution, (bits uint8) → error

	must(s.SetFaultTolerance(2)) // Set fault tolerance, (count) → error
	// 1, 2, 4 or 6 consecutive conversions
	must(s.SetPolarity(false)) // Set OS/INT polarity, (activeHigh bool) → error
	// POL bit, false = active low
	must(s.SetThermostatMode(true)) // Set thermostat mode, (interrupt bool) → error
	// M bit, true = interrupt mode

	must(s.Shutdown()) // Shut down, () → error
	// SD bit, TEMP keeps its last value
	sd, err := s.IsShutdown() // Read shutdown state, () → (bool, error)
	// CONF bit 0
	must(err)
	println("shutdown", sd)
	must(s.Wake()) // Wake, () → error
	// first result after one conversion time
	sleep(200)

	must(s.OnInterrupt(func(c float32) { report("OS at", c) })) // Subscribe to OS, (callback) → error
	// callback(temperatureC)
	active, err := s.PollInterrupt() // Poll the alert model, () → (bool, error)
	// reads TEMP (resets an interrupt-mode OS), TOS, THYS
	must(err)
	println("OS active", active)
	sleep(3000)
	must(s.OffInterrupt()) // Unsubscribe, () → error
	// stop delivery

	must(s.WriteConfig(0x00)) // Write CONF, (value) → error
	// back to the power-on default
	must(s.SetTos(80))  // Set TOS, (celsius °C) → error
	must(s.SetThys(75)) // Set THYS, (celsius °C) → error
}
