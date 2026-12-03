//go:build linux && !tinygo

// MLX90614 demo — Linux host.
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

func report(label string, v float32) { fmt.Printf("%s %.2f\n", label, v) }

func show(label string, v uint64) { fmt.Printf("%s 0x%X\n", label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x5A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x5A) → (*I2CConnection, error)
	must(err)
	defer conn.Close()
	wakePin, err := connection.NewGpioOutputPin(4) // Create wake pin, (line=4) → (*GpioOutputPin, error)
	// GPIO 4 is wired to SDA through 1 kΩ
	must(err)
	defer wakePin.Close()
	must(wakePin.Set(true))

	s := temperature.NewMLX90614Full(conn, uint8(addr), wakePin) // Create MLX90614 Full driver, (conn, address=0x5A, wakePin) → *MLX90614Full

	// --- Identify the sensor ---
	id, err := s.ReadID() // Read device ID, () → (uint64, error)
	must(err)
	show("id", id)
	f, err := s.ReadFlags() // Read flags, () → (uint16, error)
	must(err)
	show("flags", uint64(f))
	a, err := s.GetAddress() // Read slave address, () → (uint8, error)
	must(err)
	show("address", uint64(a))
	lo, hi, err := s.GetRange() // Read PWM range, () → (float32 °C, float32 °C, error)
	must(err)
	report("rangeMin", lo)
	report("rangeMax", hi)

	// --- Thermometer: aim at a hot cup, a hand and a wall ---
	for i := 0; i < 30; i++ {
		obj, err := s.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
		must(err)
		amb, err := s.ReadAmbientTemperature() // Read ambient temperature, () → (float32 °C, error)
		must(err)
		raw, err := s.ReadRawIR(1) // Read raw IR, (channel 1–2) → (int32, error)
		must(err)
		report("obj", obj)
		report("amb", amb)
		show("rawIR1", uint64(uint32(raw)))
		sleep(1000)
	}
	if t, err := s.ReadObject2Temperature(); err == nil { // Read object 2 temperature, () → (float32 °C, error)
		report("object2", t)
	} else {
		println("single-zone part: no object 2")
	}
	w, err := s.ReadRAM(0x06) // Read RAM word, (address 0x00–0x1F) → (uint16, error)
	must(err)
	show("taWord", uint64(w))

	// --- Emissivity 1.0 → 0.95 and back (effective after a power cycle) ---
	orig, err := s.GetEmissivity() // Read emissivity, () → (float32, error)
	must(err)
	report("emissivity", orig)
	must(s.SetEmissivity(0.95)) // Write emissivity, (epsilon 0.1–1.0) → error
	w, err = s.ReadEEPROM(0x04) // Read EEPROM word, (address 0x00–0x1F) → (uint16, error)
	must(err)
	show("emissivityWord", uint64(w))
	must(s.SetEmissivity(orig)) // Write emissivity, (epsilon 0.1–1.0) → error
	e, err := s.GetEmissivity()
	must(err)
	report("emissivityRestored", e)

	// --- Filter configuration (rewritten with the current values) ---
	cfg, err := s.GetConfig() // Read CONFIG1, () → (uint16, error)
	must(err)
	show("config", uint64(cfg))
	fir := uint16(1024)
	if code := (cfg >> 8) & 7; code >= 4 {
		fir = 128 << (code - 4)
	}
	must(s.SetFilters(fir, uint8(cfg&7))) // Set filters, (fir 128–1024, iir 0–7) → error
	must(s.SetGain(uint8(cfg>>11) & 7))   // Set gain, (code 0–7) → error

	// --- Sleep and wake ---
	must(s.Sleep()) // Enter sleep, () → error
	println("sleeping ...")
	sleep(3000)
	must(s.Wake())                      // Wake, () → error
	t, err := s.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
	must(err)
	report("awakeObject", t)
}
