//go:build linux && !tinygo

// SPS30 complete example — Linux host.
//
// Calls every method of the Full driver once.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x69"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x69) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSPS30Full(conn) // Create SPS30 driver, (connection) → (*SPS30Full, error)
	chk(err)
	// The module has the fixed address 0x69; SEL must be tied to GND before power-up.
	chk(chip.Init()) // Read article code, start measurement, () → error
	// Article code as presence check, then Start Measurement (0x0010); the fan starts.

	fmt.Println(chip.ArticleCode()) // Article code, () → (string, error)
	// Pointer 0xD025, up to 32 ASCII characters, CRC-checked.
	fmt.Println(chip.SerialNumber()) // Serial number, () → (string, error)
	// Pointer 0xD033, up to 32 ASCII characters.
	fmt.Println(chip.DataReady()) // Data-ready flag, () → (bool, error)
	// Pointer 0x0202; set once per second in measurement mode.
	fmt.Println(chip.Read()) // Mass concentrations, () → (SPS30Mass µg/m³, error)
	// Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
	fmt.Println(chip.ReadAll()) // All ten values, () → (SPS30Measurement µg/m³, 1/cm³, µm, error)
	// Mass concentrations, number concentrations and the typical particle size.
	fmt.Println(chip.ReadNumberConcentration()) // Number concentrations, () → (SPS30NumberConcentration 1/cm³, error)
	// Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
	fmt.Println(chip.GetCleaningInterval()) // Auto-cleaning interval, () → (uint32 s, error)
	// Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
	chk(chip.SetCleaningInterval(604800)) // Set auto-cleaning interval, (seconds) → error
	// Stored permanently in non-volatile memory; call rarely.
	chk(chip.StartFanCleaning()) // Manual fan cleaning, () → error
	// Pointer 0x5607, measurement mode only; blocks for the 10 s cleaning.
	fmt.Println(chip.ReadWord(0x0202)) // Raw read, (pointer) → ([]byte, error)
	// Sets the pointer and reads one CRC-checked word.
	chk(chip.WriteCommand(0x0104, nil)) // Raw write, (pointer, data) → error
	// Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
	chk(chip.Start()) // Start measurement, () → error
	// Pointer 0x0010 with argument 0x03 0x00; the fan starts.
	chk(chip.Stop()) // Stop measurement, () → error
	// Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
	chk(chip.Reset()) // Software reset, () → error
	// Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
