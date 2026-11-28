//go:build linux && !tinygo

// SCD30 demo example — Linux host.
//
// Room air-quality monitor: CO₂ classification, self-heating, altitude and pressure
// compensation, ASC, stop/start, interval change, forced recalibration (skipped) and reset.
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
	chk(chip.Init()) // Read firmware/interval, start measuring, () → error

	/* --- Identity and settings ---
	 * All settings live in the module's non-volatile memory; the driver does not
	 * rewrite them on start-up, so this shows what earlier sessions left behind. */
	major, minor, _ := chip.FirmwareVersion() // Firmware version, () → (major, minor, error)
	interval, _ := chip.GetInterval()         // Measurement interval, () → (uint16 s, error)
	asc, _ := chip.GetAutoCalibration()       // ASC, () → (bool, error)
	frc, _ := chip.GetForcedCalibration()     // FRC reference, () → (uint16 ppm, error)
	offset, _ := chip.GetTemperatureOffset()  // Temperature offset, () → (float64 K, error)
	altitude, _ := chip.GetAltitude()         // Altitude compensation, () → (uint16 m, error)
	fmt.Printf("firmware %d.%d, interval %d s, ASC %v, FRC %d ppm, offset %.2f K, altitude %d m\n",
		major, minor, interval, asc, frc, offset, altitude)

	/* --- Room air-quality monitor ---
	 * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
	 * 1500 ppm it should be ventilated. A sample arrives every 2 s (15 × 2 s). */
	for i := 0; i < 15; i++ {
		r, err := chip.Read() // Next sample, () → (SCD30Measurement, error)
		if err == nil {
			fmt.Printf("CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH\n", r.CO2Ppm, classify(r.CO2Ppm), r.TemperatureC, r.HumidityRH)
		}
	}

	/* --- Self-heating compensation ---
	 * The module warms itself by a few kelvin. The offset is subtracted from the
	 * temperature, and the humidity is recomputed for the corrected temperature. */
	before, _ := chip.Read()                    // Next sample, () → (SCD30Measurement, error)
	_ = chip.SetTemperatureOffset(offset + 2.0) // Temperature offset, (kelvin) → error
	time.Sleep(4 * time.Second)
	t, _ := chip.ReadTemperature() // Temperature of a fresh sample, () → (float64 °C, error)
	h, _ := chip.ReadHumidity()    // Humidity of a fresh sample, () → (float64 %RH, error)
	fmt.Printf("offset +2 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH\n", before.TemperatureC, t, before.HumidityRH, h)
	_ = chip.SetTemperatureOffset(offset) // Temperature offset, (kelvin) → error

	/* --- Altitude and pressure compensation ---
	 * CO₂ absorption depends on the air density. Give the altitude once, or the
	 * current ambient pressure (in pascals) with every start. */
	_ = chip.SetAltitude(500) // Altitude compensation, (metres) → error
	co2, _ := chip.ReadCO2()  // CO₂ of a fresh sample, () → (float64 ppm, error)
	fmt.Printf("altitude 500 m: CO2 %.0f ppm\n", co2)
	_ = chip.Start(95000)   // Start measuring, (pressurePa) → error
	co2, _ = chip.ReadCO2() // CO₂ of a fresh sample, () → (float64 ppm, error)
	fmt.Printf("pressure 95000 Pa: CO2 %.0f ppm\n", co2)
	_ = chip.Start(0)              // Start measuring, (pressurePa=0) → error
	_ = chip.SetAltitude(altitude) // Altitude compensation, (metres) → error

	/* --- Automatic self-calibration ---
	 * ASC learns the 400 ppm baseline from the lowest readings of the past days;
	 * the sensor must see fresh air at least once a week. */
	_ = chip.SetAutoCalibration(true)      // ASC, (enabled) → error
	ascNow, _ := chip.GetAutoCalibration() // ASC, () → (bool, error)
	fmt.Println("ASC on:", ascNow)
	_ = chip.SetAutoCalibration(asc) // ASC, (enabled) → error

	/* --- Data-ready, stop and start --- */
	ready, _ := chip.DataReady() // New sample available, () → (bool, error)
	fmt.Println("data ready:", ready)
	_ = chip.Stop() // Stop measuring, () → error
	time.Sleep(3 * time.Second)
	ready, _ = chip.DataReady() // New sample available, () → (bool, error)
	fmt.Println("stopped, data ready:", ready)
	_ = chip.Start(0) // Start measuring, (pressurePa=0) → error
	for i := 0; i < 40; i++ {
		if r, err := chip.DataReady(); err != nil || r { // New sample available, () → (bool, error)
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	m, _ := chip.ReadMeasurement() // Current sample without waiting, () → (SCD30Measurement, error)
	fmt.Printf("restarted: %+v\n", m)

	/* --- Slower interval ---
	 * A longer interval saves power; Read waits up to the interval plus 1 s. */
	_ = chip.SetInterval(5)     // Measurement interval, (seconds) → error
	iv, _ := chip.GetInterval() // Measurement interval, () → (uint16 s, error)
	co2, _ = chip.ReadCO2()     // CO₂ of a fresh sample, () → (float64 ppm, error)
	fmt.Printf("interval %d s: CO2 %.0f ppm\n", iv, co2)
	_ = chip.SetInterval(2) // Measurement interval, (seconds) → error

	/* --- Forced recalibration ---
	 * FRC sets the current reading to a known reference concentration. Only do
	 * this with the sensor in reference gas (or fresh outdoor air) for at least
	 * 2 minutes; it is skipped here. */
	referenceGas := false
	if referenceGas {
		_ = chip.SetForcedCalibration(420) // Forced recalibration, (ppm 400–2000) → error
	}
	frc, _ = chip.GetForcedCalibration() // FRC reference, () → (uint16 ppm, error)
	fmt.Printf("FRC reference %d ppm (skipped)\n", frc)

	/* --- Raw commands and reset --- */
	raw, err := chip.ReadWord(0x4600) // Raw read, (command) → (uint16, error)
	fmt.Println("raw interval word:", raw)
	if err == nil {
		_ = chip.WriteWord(0x4600, raw) // Raw write, (command, value) → error
	}
	_ = chip.SoftReset()    // Soft reset, () → error
	after, _ := chip.Read() // Next sample, () → (SCD30Measurement, error)
	fmt.Printf("after reset: %+v\n", after)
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
