//go:build linux && !tinygo

// SGP30 demo example — Linux host.
//
// Air-quality monitor with baseline persistence: identity and self-test, humidity
// compensation, 60 s of 1 Hz measurements with a TVOC label, baseline read-out and restore,
// raw signals, raw command access and the general-call soft reset (skipped on shared buses).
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x58"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x58) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	const dedicatedBus = false
	label := func(tvoc uint16) string {
		switch {
		case tvoc < 220:
			return "good"
		case tvoc < 660:
			return "moderate"
		case tvoc < 2200:
			return "poor"
		}
		return "unhealthy"
	}

	chip, err := gas.NewSGP30Full(conn) // Create SGP30 driver, (connection) → (*SGP30Full, error)
	chk(err)
	chk(chip.Init()) // Read serial ID, Init_air_quality, () → error

	// --- Identity and self-test ---
	// The serial ID and feature set identify the part. The self-test is a
	// production test that disturbs the air-quality algorithm, so the
	// algorithm is restarted right after it.
	serial, _ := chip.SerialID()     // Serial ID, () → (uint64, error)
	features, _ := chip.FeatureSet() // Feature set, () → (uint16, error)
	fmt.Printf("serial %012x, feature set 0x%04x\n", serial, features)
	passed, _ := chip.SelfTest() // Self-test (220 ms), () → (bool, error)
	fmt.Println("self-test passed:", passed)
	chk(chip.InitAirQuality()) // Init_air_quality, () → error

	// --- Humidity compensation ---
	// The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
	// this demo uses a fixed 50 %RH at 25 °C; with one, feed its values
	// every few seconds.
	ah, err := chip.SetHumidityFromRH(50, 25) // Humidity from RH and T, (humidityRH, temperatureC) → (float64 g/m³, error)
	chk(err)
	fmt.Printf("absolute humidity %.2f g/m3\n", ah)
	chk(chip.SetHumidity(ah)) // Absolute humidity, (absoluteHumidityGM3) → error

	// --- Air-quality monitor ---
	// The algorithm needs one measurement per second. The first 15 s are the
	// initialisation phase and return fixed 400 ppm / 0 ppb.
	start := time.Now()
	for second := 0; second < 60; second++ {
		m, err := chip.Read() // Measure air quality, () → (SGP30Measurement {CO2eqPpm, TVOCPpb}, error)
		if err == nil && second%10 == 0 {
			fmt.Printf("%2d s  CO2eq %5d ppm  TVOC %5d ppb (%s)\n", second, m.CO2eqPpm, m.TVOCPpb, label(m.TVOCPpb))
		}
		time.Sleep(time.Until(start.Add(time.Duration(second+1) * time.Second)))
	}
	co2eq, _ := chip.ReadCO2eq() // CO₂eq, () → (uint16 ppm, error)
	tvoc, _ := chip.ReadTVOC()   // TVOC, () → (uint16 ppb, error)
	fmt.Printf("single values: CO2eq %d ppm, TVOC %d ppb\n", co2eq, tvoc)

	// --- Baseline persistence ---
	// The baseline holds what the algorithm learned. Save it regularly (the
	// Sensirion driver integration guide recommends hourly once the sensor
	// has run for 12 h) and restore it after Init_air_quality on the next
	// start-up.
	co2eqBase, tvocBase, err := chip.GetBaseline() // Baseline, () → (co2eq, tvoc uint16, error)
	chk(err)
	fmt.Printf("baseline CO2eq 0x%04x, TVOC 0x%04x\n", co2eqBase, tvocBase)
	chk(chip.SetBaseline(co2eqBase, tvocBase)) // Restore baseline, (co2eq, tvoc) → error

	// --- Raw signals ---
	// H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
	h2, ethanol, _ := chip.ReadRaw() // Raw signals, () → (h2, ethanol uint16, error)
	fmt.Printf("raw H2 %d, ethanol %d\n", h2, ethanol)

	// --- Raw command access ---
	word, _ := chip.ReadWord(0x202F) // Raw read, (command) → (uint16, error)
	fmt.Printf("feature set via ReadWord: 0x%04x\n", word)
	chk(chip.WriteCommand(0x2061, []byte{0x0B, 0x92})) // Raw write, (command, data) → error
	fmt.Println("humidity reset to the 11.57 g/m3 default")

	// --- Soft reset ---
	// The general-call reset reaches every device on the bus that supports
	// the general call, so it is skipped unless the SGP30 has its own bus.
	if dedicatedBus {
		generalCall, err := connection.NewI2CConnection(bus, 0x00, nil, nil)
		chk(err)
		defer generalCall.Close()
		chk(chip.SoftReset(generalCall)) // General-call soft reset, (generalCall) → error
		fmt.Println("soft reset done, algorithm restarted")
	} else {
		fmt.Println("soft reset skipped (shared bus)")
	}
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
