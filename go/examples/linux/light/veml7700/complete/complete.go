//go:build linux && !tinygo

// VEML7700 complete example — Linux host.
//
// Exercises every method of the Full API.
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
	must(err)                                  // checks ID, gain ×1, 100 ms, powered on

	id, err := sensor.ReadID() // Read the ID register, () → (uint16, error)
	must(err)                  // 0xC481 for the 0x10 part
	show("id", id)
	lux, err := sensor.ReadLux() // Read illuminance, () → (float32 lx, error)
	must(err)                    // raw × resolution, linear
	show("lux", lux)
	raw, err := sensor.ReadRaw() // Read ALS count, () → (uint16, error)
	must(err)                    // 0–65535
	show("raw", raw)
	white, err := sensor.ReadWhite() // Read WHITE count, () → (uint16, error)
	must(err)                        // 0–65535, no lux conversion
	show("white", white)
	show("resolution", sensor.Resolution()) // Resolution, () → float32 lx per count
	// 0.0672 at gain ×1, 100 ms

	must(sensor.SetGain(2))                    // Gain, (gain 0.125/0.25/1/2) → error
	show("gain", sensor.GetGain())             // Gain, () → float32
	must(sensor.SetIntegrationTime(200))       // Integration time, (ms 25/50/100/200/400/800) → error
	show("it_ms", sensor.GetIntegrationTime()) // Integration time, () → uint16 ms
	must(sensor.SetGain(1))                    // Gain, (gain) → error
	must(sensor.SetIntegrationTime(100))       // Integration time, (ms) → error
	// both setters wait two integration times

	must(sensor.SetPersistence(4))           // Persistence, (count 1/2/4/8) → error
	must(sensor.SetThresholds(100, 20000))   // Threshold window, (low, high) → error
	low, high, err := sensor.GetThresholds() // Threshold window, () → (low, high uint16, error)
	must(err)
	show("window", low, high)
	must(sensor.EnableThresholdFlags(true)) // Threshold flags, (enable) → error
	// ALS_INT_EN; no interrupt pin
	time.Sleep(500 * time.Millisecond)
	flags, err := sensor.ReadInterruptFlags() // Threshold flags, () → (uint16, error)
	must(err)                                 // 0x8000 low, 0x4000 high
	show("flags", flags)
	must(sensor.EnableThresholdFlags(false)) // Threshold flags, (enable) → error

	must(sensor.SetPowerSaving(2, true))  // Power saving, (mode 1–4, enable) → error
	must(sensor.SetPowerSaving(2, false)) // Power saving, (mode, enable) → error
	// mode 2: refresh 1100 ms at 100 ms integration

	must(sensor.Shutdown()) // Shut down, () → error
	// ALS_SD = 1, 0.5 µA, last data kept
	must(sensor.Wake()) // Wake, () → error
	// ALS_SD = 0, waits one integration time

	auto, err := sensor.AutoRange() // Auto range, () → (float32 lx, error)
	must(err)                       // keeps the count within 1000–30000
	show("auto_lux", auto)
}
