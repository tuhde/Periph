//go:build linux && !tinygo

// BQ32000 complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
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

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.BQ32000Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewBQ32000Full(conn) // Create BQ32000 Full driver, (conn) → (*BQ32000Full, error)
	must(err)
	// reads the clock registers once, no writes

	must(clock.SetDatetime(2026, 11, 28, 6, 14, 30, 0)) // Set clock/calendar, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → error
	// one 7-byte write; STOP = 0, OF = 0, century off
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)
	// decodes the seven BCD registers 0x00–0x06
	failed, err := clock.OscillatorFailed() // Query oscillator-fail flag, () → (bool, error)
	must(err)
	// true after the first power-up or a crystal dropout
	must(clock.ClearOscillatorFail()) // Clear oscillator-fail flag, () → error
	// read-modify-write of MINUTES bit 7
	must(clock.StopOscillator()) // Stop the oscillator, () → error
	// STOP = 1, the clock no longer advances
	must(clock.StartOscillator()) // Start the oscillator, () → error
	// STOP = 0; 1 then 0 force-starts a fresh chip

	must(clock.SetCentury(true, 0)) // Write century bits, (enable bool, century int) → error
	// CENT toggles when the year rolls 99 → 00
	centEn, cent, err := clock.GetCentury() // Read century bits, () → (enabled bool, century int, error)
	must(err)

	must(clock.SetCalibration(12.2)) // Set calibration, (ppm −126.5…+63.5) → error
	// nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
	ppm, err := clock.GetCalibration() // Read calibration, () → (float64 ppm, error)
	must(err)

	must(clock.SetCalibrationOutput(rtc.BQ32000Calibration1Hz)) // Output test signal on IRQ, (Off|512Hz|1Hz) → error
	// 1 Hz includes the ppm adjustment (SF key sequence for FTF)
	must(clock.SetCalibrationOutput(rtc.BQ32000CalibrationOff)) // Turn the test signal off, (Off) → error
	must(clock.SetIRQ(true))                                    // Drive IRQ as a level, (level bool) → error
	// FT = 0, OUT = 1: open drain released (pull-up to VCC)

	must(clock.EnableTrickleCharge(false)) // Enable trickle charger, (fetBypass bool) → error
	// supercap only — never with a primary coin cell
	must(clock.DisableTrickleCharge()) // Disable trickle charger, () → error
	// TCHE = 0xA, TCH2 = 0, TCFE = 0

	cfg1, err := clock.ReadRegister(0x07) // Read raw register, (reg 0x00–0x09) → (uint8, error)
	must(err)
	must(clock.WriteRegister(0x07, cfg1)) // Write raw register, (reg 0x00–0x09, value) → error
	// reserved bits of 0x08/0x09 are preserved

	fmt.Printf("%04d-%02d-%02d wd=%d %02d:%02d:%02d oscillator_failed=%v\n", year, month, day, weekday, hour, minute, second, failed)
	fmt.Printf("century (%v, %d) calibration %.2f ppm CAL_CFG1=0x%02X\n", centEn, cent, ppm, cfg1)
}
