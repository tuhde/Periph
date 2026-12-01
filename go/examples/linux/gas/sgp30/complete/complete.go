//go:build linux && !tinygo

// SGP30 complete example — Linux host.
//
// Calls every SGP30Full method once.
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

	chip, err := gas.NewSGP30Full(conn) // Create SGP30 driver, (connection) → (*SGP30Full, error)
	chk(err)
	// The sensor has the fixed address 0x58 and is a 1.8 V device (level-shift on 3.3 V hosts).
	chk(chip.Init()) // Read serial ID, Init_air_quality, () → error
	// The serial ID read is the presence check; Init_air_quality starts the 15 s initialisation phase.

	serial, err := chip.SerialID() // Serial ID, () → (uint64, error)
	// Command 0x3682, three CRC-checked words.
	fmt.Printf("serial %012x %v\n", serial, err)
	features, err := chip.FeatureSet() // Feature set, () → (uint16, error)
	// Command 0x202F, e.g. 0x0020.
	fmt.Printf("feature set 0x%04x %v\n", features, err)
	passed, err := chip.SelfTest() // Self-test, () → (bool, error)
	// Command 0x2032, 220 ms; a production test that disturbs the algorithm, so re-init afterwards.
	fmt.Println("self-test passed:", passed, err)
	chk(chip.InitAirQuality()) // Init_air_quality, () → error
	// Command 0x2003; the next 15 s return 400 ppm / 0 ppb.
	fmt.Println(chip.Read()) // Measure air quality, () → (SGP30Measurement {CO2eqPpm, TVOCPpb}, error)
	// Command 0x2008, waits 12 ms; call once per second.
	fmt.Println(chip.ReadCO2eq()) // CO₂eq, () → (uint16 ppm, error)
	// One air-quality measurement, CO₂eq word only.
	fmt.Println(chip.ReadTVOC()) // TVOC, () → (uint16 ppb, error)
	// One air-quality measurement, TVOC word only.
	fmt.Println(chip.ReadRaw()) // Raw signals, () → (h2, ethanol uint16, error)
	// Command 0x2050, 25 ms; ln(c/c_ref) = (s_ref - s_out) / 512.
	co2eqBase, tvocBase, err := chip.GetBaseline() // Baseline, () → (co2eq, tvoc uint16, error)
	// Command 0x2015; store it in non-volatile memory.
	chk(err)
	chk(chip.SetBaseline(co2eqBase, tvocBase)) // Restore baseline, (co2eq, tvoc) → error
	// Command 0x201E; the driver sends TVOC first, only valid after Init_air_quality.
	chk(chip.SetHumidity(11.57)) // Absolute humidity, (absoluteHumidityGM3) → error
	// Command 0x2061, 8.8 fixed point; 0 turns the compensation off.
	fmt.Println(chip.SetHumidityFromRH(50, 25)) // Humidity from RH and T, (humidityRH, temperatureC) → (float64 g/m³, error)
	// About 11.5 g/m³ at 50 %RH and 25 °C.
	fmt.Println(chip.ReadWord(0x202F)) // Raw read, (command) → (uint16, error)
	// Writes the command, waits 10 ms, reads one CRC-checked word.
	chk(chip.WriteCommand(0x2061, []byte{0x0B, 0x92})) // Raw write, (command, data) → error
	// The driver appends a CRC to every parameter word.
	// chk(chip.SoftReset(generalCall)) // General-call soft reset, (generalCall) → error
	// generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
