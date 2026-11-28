//go:build linux && !tinygo

// SCD30 complete example — Linux host.
//
// Calls every SCD30Full method once.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gas"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

var _ = fmt.Sprint
var _ = time.Second

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	chk(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x61"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x61) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSCD30Full(conn) // Create SCD30 driver, (connection) → (*SCD30Full, error)
	chk(err)
	// No bus access yet; the bus must support clock stretching (≤ 100 kHz).
	chk(chip.Init()) // Read firmware/interval, start measuring, () → error
	// Starts the continuous measurement without pressure compensation; stored settings are kept.

	major, minor, err := chip.FirmwareVersion() // Firmware version, () → (major, minor, error)
	// Command 0xD100.
	fmt.Println("firmware", major, minor, err)
	fmt.Println(chip.Read()) // Next sample, () → (SCD30Measurement {CO2Ppm, TemperatureC, HumidityRH}, error)
	// Polls the data-ready status, then reads 18 bytes with six CRCs.
	fmt.Println(chip.ReadCO2()) // CO₂ of a fresh sample, () → (float64 ppm, error)
	// Each single-value call waits for its own sample (one interval).
	fmt.Println(chip.ReadTemperature()) // Temperature of a fresh sample, () → (float64 °C, error)
	// The temperature offset has already been subtracted.
	fmt.Println(chip.ReadHumidity()) // Humidity of a fresh sample, () → (float64 %RH, error)
	// Compensated for the temperature offset.
	fmt.Println(chip.DataReady()) // New sample available, () → (bool, error)
	// Command 0x0202; usually false right after a read.
	fmt.Println(chip.ReadMeasurement()) // Current sample without waiting, () → (SCD30Measurement, error)
	// Call after DataReady; otherwise the values may be stale.

	chk(chip.Stop()) // Stop measuring, () → error
	// Command 0x0104.
	chk(chip.Start(101325)) // Start measuring, (pressurePa 0 or 70000–140000) → error
	// Pressure compensation with 1013 mbar; overrides the altitude until the next start.
	chk(chip.Start(0)) // Start measuring, (pressurePa) → error
	// 0 switches the pressure compensation off again.

	chk(chip.SetInterval(5)) // Measurement interval, (seconds 2–1800) → error
	// Stored in non-volatile memory; Read waits up to the interval plus 1 s.
	fmt.Println(chip.GetInterval()) // Measurement interval, () → (uint16 s, error)
	// 5.
	chk(chip.SetInterval(2)) // Measurement interval, (seconds 2–1800) → error
	// Back to the default.
	chk(chip.SetAutoCalibration(false)) // Automatic self-calibration, (enabled) → error
	// ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
	fmt.Println(chip.GetAutoCalibration()) // Automatic self-calibration, () → (bool, error)
	// false.
	fmt.Println(chip.GetForcedCalibration()) // FRC reference, () → (uint16 ppm, error)
	// 400 unless a forced recalibration was applied.
	// chk(chip.SetForcedCalibration(420)) // Forced recalibration, (ppm 400–2000) → error
	// Only at a known reference concentration after ≥ 2 minutes of stable measurement.
	chk(chip.SetTemperatureOffset(1.5)) // Temperature offset, (kelvin 0–655.35) → error
	// Compensates self-heating; sent in 0.01 K units.
	fmt.Println(chip.GetTemperatureOffset()) // Temperature offset, () → (float64 K, error)
	// 1.5.
	chk(chip.SetAltitude(250)) // Altitude compensation, (metres) → error
	// Used while no pressure is given to Start.
	fmt.Println(chip.GetAltitude()) // Altitude compensation, () → (uint16 m, error)
	// 250.

	fmt.Println(chip.ReadWord(0x4600)) // Raw read, (command) → (uint16, error)
	// Writes the command, waits 3 ms, reads one word and checks its CRC.
	chk(chip.WriteWord(0x4600, 2)) // Raw write, (command, value) → error
	// Appends the argument and its CRC.
	chk(chip.SoftReset()) // Soft reset, () → error
	// Waits 2 s and restarts the measurement; stored settings survive.
	fmt.Println(chip.Read()) // Next sample, () → (SCD30Measurement, error)
	// First sample after the reset.
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
