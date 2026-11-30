//go:build linux && !tinygo

// SCD41 demo example — Linux host.
//
// Room air-quality monitor: CO₂ classification, self-heating, altitude and pressure
// compensation, data-ready, low-power mode, ASC, persistence and FRC (skipped), self test
// and reinit.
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
	chk(chip.Init()) // Stop, read serial, start periodic, () → error

	/* --- Identity and settings ---
	 * Settings live in RAM until PersistSettings; after power-up they are the
	 * EEPROM values (factory: offset 4 K, altitude 0 m, ASC on). */
	serial, _ := chip.SerialNumber()         // Serial number, () → (uint64, error)
	offset, _ := chip.GetTemperatureOffset() // Temperature offset, () → (float64 K, error)
	altitude, _ := chip.GetAltitude()        // Altitude, () → (uint16 m, error)
	asc, _ := chip.GetAutoCalibration()      // ASC, () → (bool, error)
	fmt.Printf("serial %012x, offset %.2f K, altitude %d m, ASC %v\n", serial, offset, altitude, asc)

	/* --- Room air-quality monitor ---
	 * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
	 * 1500 ppm it should be ventilated. A sample arrives every 5 s. */
	end := time.Now().Add(30 * time.Second)
	for time.Now().Before(end) {
		r, err := chip.Read() // Next sample, () → (SCD41Measurement {CO2Ppm, TemperatureC, HumidityRH}, error)
		if err == nil {
			fmt.Printf("CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH\n", r.CO2Ppm, classify(r.CO2Ppm), r.TemperatureC, r.HumidityRH)
		}
	}

	/* --- Self-heating compensation ---
	 * The offset is subtracted from the temperature and the humidity is
	 * recomputed; CO2 is not affected. Every setting change costs one sample
	 * because the sensor has to be stopped (500 ms) and restarted. */
	before, _ := chip.Read()                   // Next sample, () → (SCD41Measurement, error)
	chk(chip.SetTemperatureOffset(offset + 4)) // Temperature offset, (kelvin) → error
	t, _ := chip.ReadTemperature()             // Temperature of a fresh sample, () → (float64 °C, error)
	rh, _ := chip.ReadHumidity()               // Humidity of a fresh sample, () → (float64 %RH, error)
	fmt.Printf("offset +4 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH\n", before.TemperatureC, t, before.HumidityRH, rh)
	chk(chip.SetTemperatureOffset(offset)) // Temperature offset, (kelvin) → error

	/* --- Altitude and pressure compensation ---
	 * CO2 absorption depends on the air density. Give the altitude once (idle
	 * only), or feed the current ambient pressure in pascals at any time. */
	chk(chip.SetAltitude(500)) // Altitude, (metres) → error
	co2, _ := chip.ReadCO2()   // CO₂ of a fresh sample, () → (float64 ppm, error)
	fmt.Printf("altitude 500 m: CO2 %.0f ppm\n", co2)
	chk(chip.SetAmbientPressure(95000)) // Ambient pressure, (pressurePa) → error
	co2, _ = chip.ReadCO2()             // CO₂ of a fresh sample, () → (float64 ppm, error)
	fmt.Printf("pressure 95000 Pa: CO2 %.0f ppm\n", co2)
	chk(chip.SetAltitude(altitude)) // Altitude, (metres) → error

	/* --- Data-ready --- */
	ready, _ := chip.DataReady() // New sample available, () → (bool, error)
	fmt.Println("data ready:", ready)
	for i := 0; i < 60 && !ready; i++ {
		time.Sleep(100 * time.Millisecond)
		ready, _ = chip.DataReady() // New sample available, () → (bool, error)
	}
	m, err := chip.ReadMeasurement() // Sample without waiting, () → (SCD41Measurement, error)
	fmt.Printf("sample: %+v %v\n", m, err)

	/* --- Low-power periodic mode ---
	 * About one sample every 30 s at 3.2 mA instead of 15 mA average. */
	chk(chip.StopPeriodic())          // Stop measuring, () → error
	chk(chip.StartLowPowerPeriodic()) // Low-power periodic mode, () → error
	m, err = chip.Read()              // Next sample, () → (SCD41Measurement, error)
	fmt.Printf("low power: %+v %v\n", m, err)
	chk(chip.StartPeriodic()) // Standard periodic mode, () → error

	/* --- Single-shot mode ---
	 * The SCD41 can also measure on demand: the sensor idles between shots,
	 * which is how battery devices reach 0.45 mA average with one shot every
	 * 5 minutes. A CO2 shot takes 5 s, a temperature/humidity-only shot
	 * 50 ms. The first two readings after power-up are discarded. */
	periodic, _ := chip.Read() // Next sample, () → (SCD41Measurement, error)
	chk(chip.StopPeriodic())   // Stop measuring, () → error
	for i := 0; i < 2; i++ {
		_, _ = chip.MeasureSingleShot() // Single-shot measurement, () → (SCD41Measurement, error)
	}
	shot, err := chip.MeasureSingleShot() // Single-shot measurement, () → (SCD41Measurement, error)
	fmt.Printf("single shot: CO2 %.0f ppm, %.2f C, %.1f %%RH (periodic: %.0f ppm, %.2f C, %.1f %%RH) %v\n",
		shot.CO2Ppm, shot.TemperatureC, shot.HumidityRH, periodic.CO2Ppm, periodic.TemperatureC, periodic.HumidityRH, err)
	shotT, shotRH, err := chip.MeasureSingleShotRHTOnly() // Single-shot T/RH only, () → (float64 °C, float64 %RH, error)
	fmt.Printf("RHT-only shot: %.2f C, %.1f %%RH %v\n", shotT, shotRH, err)
	chk(chip.StartPeriodic()) // Standard periodic mode, () → error

	/* --- Automatic self-calibration ---
	 * ASC learns the 400 ppm baseline from the lowest readings of the past
	 * week; in rooms that never see fresh air, disable it and use FRC. */
	chk(chip.SetAutoCalibration(false))    // ASC, (enabled) → error
	ascNow, _ := chip.GetAutoCalibration() // ASC, () → (bool, error)
	fmt.Println("ASC off:", !ascNow)
	chk(chip.SetAutoCalibration(asc)) // ASC, (enabled) → error

	/* --- Persisting settings ---
	 * Settings are lost at power-off unless stored; the EEPROM endures at least
	 * 2000 writes, so this is skipped by default. */
	const persist = false
	if persist {
		chk(chip.PersistSettings()) // Store settings in the EEPROM, () → error
	}
	fmt.Println("PersistSettings skipped")

	/* --- Forced recalibration ---
	 * FRC sets the current reading to a known reference concentration. Only do
	 * this after > 3 minutes in reference gas (or fresh outdoor air); skipped. */
	const referenceGas = false
	if referenceGas {
		correction, err := chip.ForceRecalibration(420) // Forced recalibration, (ppm) → (int ppm, error)
		fmt.Println("FRC correction", correction, err)
	}
	fmt.Println("forced recalibration skipped")
	const factoryReset = false
	if factoryReset {
		chk(chip.FactoryReset()) // Factory reset, () → error
	}

	/* --- Self test, raw access and reinit --- */
	ok, err := chip.SelfTest() // Self test (10 s), () → (bool, error)
	fmt.Println("self test ok:", ok, err)
	raw, err := chip.ReadWord(0xE4B8) // Raw read, (command) → (uint16, error)
	fmt.Printf("raw data-ready word: 0x%04X %v\n", raw, err)
	chk(chip.WriteWord(0xE000, 1013)) // Raw write, (command, value) → error
	chk(chip.Reinit())                // Reload settings from the EEPROM, () → error
	m, err = chip.Read()              // Next sample, () → (SCD41Measurement, error)
	fmt.Printf("after reinit: %+v %v\n", m, err)
}

func classify(co2 float64) string {
	if co2 < 1000 {
		return "good"
	}
	if co2 <= 1500 {
		return "moderate"
	}
	return "poor"
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
