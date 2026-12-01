//go:build linux && !tinygo

// VEML7700 demo example — Linux host.
//
// Daylight logger: auto-ranged lux and WHITE count for 30 s, a threshold
// window with persistence 4 while you cover the sensor, power-saving mode 4
// and shutdown.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func show(a ...interface{}) { fmt.Println(a...) }

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.VEML7700I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x10) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVEML7700Full(conn) // Create VEML7700 Full driver, (conn) → (*VEML7700Full, error)
	must(err)
	id, err := sensor.ReadID() // Read the ID register, () → (uint16, error)
	must(err)
	show("id", id)

	// --- Daylight logger ---
	// AutoRange picks the gain and integration time that keep the count in
	// 1000–30000, so the same code works from a dark room to direct sunlight.
	for i := 0; i < 30; i++ {
		lux, err := sensor.AutoRange() // Auto range, () → (float32 lx, error)
		must(err)
		white, err := sensor.ReadWhite() // Read WHITE count, () → (uint16, error)
		must(err)
		show("lux", lux, "white", white, "gain", sensor.GetGain(), "it_ms", sensor.GetIntegrationTime())
		time.Sleep(time.Second)
	}

	// --- Threshold window ---
	// The VEML7700 has no interrupt pin: crossing the window sets flags in
	// ALS_INT, which the driver polls. Persistence 4 ignores brief flickers.
	raw, err := sensor.ReadRaw() // Read ALS count, () → (uint16, error)
	must(err)
	high := uint32(raw) * 2
	if high > 65535 {
		high = 65535
	}
	must(sensor.SetThresholds(raw/2, uint16(high))) // Threshold window, (low, high) → error
	must(sensor.SetPersistence(4))                  // Persistence, (count) → error
	must(sensor.EnableThresholdFlags(true))         // Threshold flags, (enable) → error
	show("window", raw/2, high, "cover and uncover the sensor")
	for i := 0; i < 20; i++ {
		flags, err := sensor.ReadInterruptFlags() // Threshold flags, () → (uint16, error)
		must(err)
		state := "inside"
		if flags&light.VEML7700FlagLow != 0 {
			state = "below"
		} else if flags&light.VEML7700FlagHigh != 0 {
			state = "above"
		}
		count, _ := sensor.ReadRaw()
		show("count", count, "flags", flags, state)
		time.Sleep(500 * time.Millisecond)
	}
	must(sensor.EnableThresholdFlags(false))

	// --- Power saving ---
	// Mode 4 refreshes the result only every few seconds and draws a few µA.
	must(sensor.SetPowerSaving(4, true)) // Power saving, (mode, enable) → error
	for i := 0; i < 10; i++ {
		lux, err := sensor.ReadLux() // Read illuminance, () → (float32 lx, error)
		must(err)
		show("lux_psm4", lux)
		time.Sleep(time.Second)
	}
	must(sensor.SetPowerSaving(4, false))

	// --- Shutdown ---
	// In shutdown the sensor draws 0.5 µA and keeps the last value readable.
	must(sensor.Shutdown()) // Shut down, () → error
	last, _ := sensor.ReadLux()
	show("last_lux", last)
}
