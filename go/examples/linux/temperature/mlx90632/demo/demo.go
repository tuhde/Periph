//go:build linux && !tinygo

// MLX90632 demo example — Linux host.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create I2C connection, (bus=1, addr=0x3A, regBytes=2) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	// Contactless thermometer: IDs, 20 s of readings, emissivity, step mode,
	// raw data and a reset. The extended range and the EEPROM refresh-rate
	// write are skipped (they alter the EEPROM / the measurement table).
	s, err := temperature.NewMLX90632Full(conn) // Create MLX90632 Full driver, (conn) → (*MLX90632Full, error)
	must(err)

	// --- Identify the sensor ---
	code, err := s.ProductCode() // Read product code, () → (uint16, error)
	must(err)
	show("product code", uint64(code))
	id, err := s.ChipID() // Read chip ID, () → ([3]uint16, error)
	must(err)
	show("chip ID", uint64(id[0])<<32|uint64(id[1])<<16|uint64(id[2]))
	rate, err := s.GetRefreshRate() // Read refresh rate, () → (float32 Hz, error)
	must(err)
	report("refresh rate Hz", rate)

	// --- Thermometer: 20 s, one reading per second ---
	for i := 0; i < 20; i++ {
		obj, amb, err := s.Read() // Read temperatures, () → (object °C, ambient °C, error)
		must(err)
		report("object", obj)
		report("ambient", amb)
		sleep(1000)
	}

	// --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
	before, err := s.ReadObject() // Read object temperature, () → (float32 °C, error)
	must(err)
	must(s.SetEmissivity(0.95))  // Set emissivity, (epsilon) → error
	after, err := s.ReadObject() // Read object temperature, () → (float32 °C, error)
	must(err)
	report("emissivity", s.GetEmissivity()) // Read emissivity, () → float32
	report("object at 1.00", before)
	report("object at 0.95", after)
	must(s.SetEmissivity(1.0)) // Set emissivity, (epsilon) → error

	// --- Step mode: one measurement on demand ---
	must(s.SetMode(temperature.MLX90632ModeStep)) // Set mode, (mode) → error
	obj, amb, err := s.MeasureOnce()              // Step measurement, () → (object °C, ambient °C, error)
	must(err)
	report("step object", obj)
	report("step ambient", amb)
	must(s.SetMode(temperature.MLX90632ModeContinuous)) // Set mode, (mode) → error

	// --- Raw data ---
	amb, err = s.ReadAmbient() // Read ambient temperature, () → (float32 °C, error)
	must(err)
	report("ambient only", amb)
	nd, err := s.NewData() // Read new_data flag, () → (bool, error)
	must(err)
	println("new data", nd)
	must(s.ClearNewData())  // Clear new_data, () → error
	raw, err := s.ReadRaw() // Read raw RAM words, () → ([]int16, error)
	must(err)
	for i, v := range raw {
		println("RAM", i+4, v)
	}
	pos, err := s.CyclePosition() // Read cycle position, () → (int, error)
	must(err)
	show("cycle position", uint64(pos))
	status, err := s.ReadRegister(0x3FFF) // Read register, (address) → (uint16, error)
	must(err)
	show("REG_STATUS", uint64(status))
	must(s.WriteRegister(0x3FFF, status&^1)) // Write register, (address, value) → error

	// --- Skipped: they alter the EEPROM / the measurement table ---
	// s.SetMeasurementType(true) // Select measurement type, (extended) → error (medical version only)
	// s.SetRefreshRate(4, true)  // Write refresh rate, (hertz, allowEEPROMWrite) → error

	must(s.SoftReset())       // Soft reset, () → error
	obj, err = s.ReadObject() // Read object temperature, () → (float32 °C, error)
	must(err)
	report("after reset", obj)
}
