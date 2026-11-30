//go:build linux && !tinygo

// SCD41 complete example — Linux host.
//
// Calls every SCD41Full method once.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x62"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x62) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSCD41Full(conn) // Create SCD41 driver, (connection) → (*SCD41Full, error)
	chk(err)
	// No bus access yet; fixed address 0x62, keep the bus at ≤ 100 kHz.
	chk(chip.Init()) // Stop, read serial, start periodic, () → error
	// Stops a measurement left running (500 ms), then starts the 5 s periodic mode.

	serial, err := chip.SerialNumber() // Serial number, () → (uint64, error)
	// Command 0x3682; idle only, so the driver stops and restarts the measurement.
	fmt.Printf("serial %012x %v\n", serial, err)
	r, err := chip.Read() // Next sample, () → (SCD41Measurement {CO2Ppm, TemperatureC, HumidityRH}, error)
	// Polls the data-ready status every 100 ms (up to 6 s), then reads 9 bytes with three CRCs.
	fmt.Printf("%+v %v\n", r, err)
	co2, err := chip.ReadCO2() // CO₂ of a fresh sample, () → (float64 ppm, error)
	// Each single-value call waits for its own sample (5 s).
	fmt.Println(co2, err)
	t, err := chip.ReadTemperature() // Temperature of a fresh sample, () → (float64 °C, error)
	// The temperature offset has already been subtracted.
	fmt.Println(t, err)
	rh, err := chip.ReadHumidity() // Humidity of a fresh sample, () → (float64 %RH, error)
	// Compensated for the temperature offset.
	fmt.Println(rh, err)
	ready, err := chip.DataReady() // New sample available, () → (bool, error)
	// Command 0xE4B8; usually false right after a read.
	fmt.Println("data ready", ready, err)
	for i := 0; i < 60 && !ready; i++ {
		time.Sleep(100 * time.Millisecond)
		ready, _ = chip.DataReady() // New sample available, () → (bool, error)
	}
	r, err = chip.ReadMeasurement() // Sample without waiting, () → (SCD41Measurement, error)
	// Call after DataReady; each sample can be read only once.
	fmt.Printf("%+v %v\n", r, err)

	chk(chip.SetTemperatureOffset(4.0)) // Temperature offset, (kelvin 0–175) → error
	// Idle only: stops (500 ms, the pending sample is lost), writes, restarts.
	offset, err := chip.GetTemperatureOffset() // Temperature offset, () → (float64 K, error)
	// About 4.0 (65536/175 steps).
	fmt.Println("offset", offset, err)
	chk(chip.SetAltitude(250)) // Sensor altitude, (metres) → error
	// Pressure compensation from the altitude.
	altitude, err := chip.GetAltitude() // Sensor altitude, () → (uint16 m, error)
	// 250.
	fmt.Println("altitude", altitude, err)
	chk(chip.SetAmbientPressure(101325)) // Ambient pressure, (pressurePa) → error
	// Sent as 1013 hPa; allowed during measurement, overrides the altitude until Reinit.
	chk(chip.SetAutoCalibration(true)) // Automatic self-calibration, (enabled) → error
	// ASC is on by default and needs fresh air (≈ 400 ppm) once a week.
	asc, err := chip.GetAutoCalibration() // Automatic self-calibration, () → (bool, error)
	// true.
	fmt.Println("ASC", asc, err)
	// correction, err := chip.ForceRecalibration(420) // Forced recalibration, (ppm) → (int correction ppm, error)
	// Only after > 3 minutes in a known, homogeneous concentration.
	// chk(chip.PersistSettings()) // Store settings in the EEPROM, () → error
	// At least 2000 write cycles; use sparingly.
	// chk(chip.FactoryReset()) // Factory reset, () → error
	// Erases the stored settings and the calibration history.

	chk(chip.StopPeriodic()) // Stop measuring, () → error
	// Command 0x3F86, waits 500 ms.
	shot, err := chip.MeasureSingleShot() // Single-shot measurement, () → (SCD41Measurement, error)
	// Command 0x219D in idle mode, waits 5 s; discard the first two after power-up.
	fmt.Printf("%+v %v\n", shot, err)
	shotT, shotRH, err := chip.MeasureSingleShotRHTOnly() // Single-shot T/RH only, () → (float64 °C, float64 %RH, error)
	// Command 0x2196, waits 50 ms; CO₂ is not measured.
	fmt.Println(shotT, shotRH, err)
	chk(chip.StartLowPowerPeriodic()) // Low-power periodic mode, () → error
	// A sample about every 30 s; Read then waits up to 35 s.
	r, err = chip.Read() // Next sample, () → (SCD41Measurement, error)
	// First low-power sample.
	fmt.Printf("%+v %v\n", r, err)
	chk(chip.StartPeriodic()) // Standard periodic mode, () → error
	// Stops the low-power mode first, then a sample every 5 s.
	ok, err := chip.SelfTest() // Self test, () → (bool, error)
	// Blocks 10 s; true means no malfunction.
	fmt.Println("self test", ok, err)
	raw, err := chip.ReadWord(0xE4B8) // Raw read, (command) → (uint16, error)
	// Writes the command, waits 1 ms, reads one word and checks its CRC.
	fmt.Printf("raw 0x%04X %v\n", raw, err)
	chk(chip.WriteWord(0xE000, 1013)) // Raw write, (command, value) → error
	// Appends the argument and its CRC; no idle handling.
	chk(chip.Reinit()) // Reload settings from the EEPROM, () → error
	// Unsaved settings (offset, altitude, pressure) are discarded.
	r, err = chip.Read() // Next sample, () → (SCD41Measurement, error)
	// First sample after the reinit.
	fmt.Printf("%+v %v\n", r, err)
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
