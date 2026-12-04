//go:build linux && !tinygo

// MLX90632 complete example — Linux host.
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

	const writeEEPROM = false   // set true to rewrite the refresh rate (limited EEPROM write cycles)
	const extendedRange = false // set true on a medical-version part to try the extended range

	s, err := temperature.NewMLX90632Full(conn) // Create MLX90632 Full driver, (conn) → (*MLX90632Full, error)
	must(err)                                   // waits for eeprom_busy = 0, reads calibration, sets brown_out

	code, err := s.ProductCode() // Read product code, () → (uint16, error)
	must(err)                    // EE_PRODUCT_CODE 0x2409: version and FOV
	show("product code", uint64(code))
	id, err := s.ChipID() // Read chip ID, () → ([3]uint16, error)
	must(err)             // 0x2405–0x2407
	show("chip ID", uint64(id[0])<<32|uint64(id[1])<<16|uint64(id[2]))

	obj, amb, err := s.Read() // Read temperatures, () → (object °C, ambient °C, error)
	must(err)                 // waits for new_data, clears it afterwards
	report("object", obj)
	report("ambient", amb)
	obj, err = s.ReadObject() // Read object temperature, () → (float32 °C, error)
	must(err)                 // still reads the full RAM set
	report("object", obj)
	amb, err = s.ReadAmbient() // Read ambient temperature, () → (float32 °C, error)
	must(err)                  // sensor package temperature
	report("ambient", amb)
	raw, err := s.ReadRaw() // Read raw RAM words, () → ([]int16, error)
	must(err)               // RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
	show("RAM_6", uint64(uint16(raw[2])))
	nd, err := s.NewData() // Read new_data flag, () → (bool, error)
	must(err)              // REG_STATUS bit 0
	println("new data", nd)
	must(s.ClearNewData()) // Clear new_data, () → error
	// read-modify-write of REG_STATUS
	pos, err := s.CyclePosition() // Read cycle position, () → (int, error)
	must(err)                     // REG_STATUS[6:2], 1 or 2
	show("cycle position", uint64(pos))

	must(s.SetEmissivity(0.95)) // Set emissivity, (epsilon) → error
	// 0.1–1.0, driver-side only
	report("emissivity", s.GetEmissivity()) // Read emissivity, () → float32
	obj, err = s.ReadObject()               // Read object temperature, () → (float32 °C, error)
	must(err)
	report("object at 0.95", obj)
	must(s.SetEmissivity(1.0)) // Set emissivity, (epsilon) → error

	must(s.SetMode(temperature.MLX90632ModeStep)) // Set mode, (mode) → error
	// Halt, SleepStep, Step, Continuous
	obj, amb, err = s.MeasureOnce() // Step measurement, () → (object °C, ambient °C, error)
	must(err)                       // two soc triggers so both table halves are fresh
	report("step object", obj)
	report("step ambient", amb)
	must(s.SetMode(temperature.MLX90632ModeContinuous)) // Set mode, (mode) → error

	rate, err := s.GetRefreshRate() // Read refresh rate, () → (float32 Hz, error)
	must(err)                       // EE_MEAS_1 bits 10:8
	report("refresh rate Hz", rate)
	if writeEEPROM {
		must(s.SetRefreshRate(2, true)) // Write refresh rate, (hertz, allowEEPROMWrite) → error
		// 0.5–64 Hz, EEPROM erase + write in halt mode
	}
	if extendedRange {
		must(s.SetMeasurementType(true)) // Select measurement type, (extended) → error
		// reset, halt, meas_select 0x11, mode restored
		obj, _, err = s.Read() // Read temperatures, () → (object °C, ambient °C, error)
		must(err)
		report("extended object", obj)
		must(s.SetMeasurementType(false)) // Select measurement type, (extended) → error
	}

	control, err := s.ReadRegister(0x3001) // Read register, (address) → (uint16, error)
	must(err)                              // raw 16-bit word, here REG_CONTROL
	show("REG_CONTROL", uint64(control))
	must(s.WriteRegister(0x3001, control)) // Write register, (address, value) → error
	// EEPROM region 0x2400–0x24FF refused

	must(s.SoftReset()) // Soft reset, () → error
	// 0x3005 ← 0x0006, then re-initialise
	obj, err = s.ReadObject() // Read object temperature, () → (float32 °C, error)
	must(err)
	report("after reset", obj)
}
