//go:build linux && !tinygo

// SPS30 demo example — Linux host.
//
// Dust monitor: identity, 30 s of samples with a PM2.5 band, particle counts, fan cleaning,
// cleaning interval, raw access, idle mode and reset.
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

	band := func(pm25 float64) string {
		switch {
		case pm25 < 12:
			return "good"
		case pm25 < 35:
			return "moderate"
		case pm25 < 55:
			return "unhealthy for sensitive groups"
		}
		return "unhealthy"
	}

	// --- Identity and configuration ---
	// The article code doubles as the presence check; the cleaning interval is
	// stored in the module (default 7 days).
	chk(chip.Init())                   // Read article code, start measurement, () → error
	article, err := chip.ArticleCode() // Article code, () → (string, error)
	chk(err)
	serial, err := chip.SerialNumber() // Serial number, () → (string, error)
	chk(err)
	interval, err := chip.GetCleaningInterval() // Auto-cleaning interval, () → (uint32 s, error)
	chk(err)
	fmt.Printf("article code %s  serial number %s  cleaning every %d s\n", article, serial, interval)

	// --- Dust monitor: 30 s of samples ---
	// Init started the measurement; the fan needs < 8 s before the values are
	// valid. One sample per second, printed every 2 s.
	chk(chip.Start()) // Start measurement, () → error
	start := time.Now()
	for time.Since(start) < 30*time.Second {
		v, err := chip.ReadAll() // All ten values, () → (SPS30Measurement, error)
		chk(err)
		fmt.Printf("PM1.0 %5.1f  PM2.5 %5.1f  PM4.0 %5.1f  PM10 %5.1f ug/m3  size %.2f um  -> %s\n",
			v.PM1_0, v.PM2_5, v.PM4_0, v.PM10, v.TypicalSizeUM, band(v.PM2_5))
		time.Sleep(time.Second)
		m, err := chip.Read() // Mass concentrations, () → (SPS30Mass µg/m³, error)
		chk(err)
		fmt.Printf("mass only: %+v\n", m)
	}

	// --- Particle counts ---
	// The number-concentration bins are cumulative: NC2_5 counts every particle
	// from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
	n, err := chip.ReadNumberConcentration() // Number concentrations, () → (SPS30NumberConcentration 1/cm³, error)
	chk(err)
	fmt.Printf("per cm3: <0.5 %.1f  <1.0 %.1f  <2.5 %.1f  <4.0 %.1f  <10 %.1f\n", n.NC0_5, n.NC1_0, n.NC2_5, n.NC4_0, n.NC10)

	// --- Manual fan cleaning ---
	// The fan runs at full speed for 10 s and the values are not updated; the
	// call blocks for that time, so no output is printed meanwhile.
	fmt.Println("fan cleaning (10 s) ...")
	chk(chip.StartFanCleaning()) // Manual fan cleaning, () → error
	for {
		ready, err := chip.DataReady() // Data-ready flag, () → (bool, error)
		chk(err)
		if ready {
			break
		}
		time.Sleep(200 * time.Millisecond)
	}
	m, err := chip.Read() // Mass concentrations, () → (SPS30Mass µg/m³, error)
	chk(err)
	fmt.Printf("after cleaning: %+v\n", m)

	// --- Auto-cleaning interval ---
	// PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
	// to 4 days and restored right away. A read returns the old value until the
	// next start or reset.
	old, err := chip.GetCleaningInterval() // Auto-cleaning interval, () → (uint32 s, error)
	chk(err)
	chk(chip.SetCleaningInterval(4 * 24 * 3600)) // Set auto-cleaning interval, (seconds) → error
	chk(chip.SetCleaningInterval(old))           // Set auto-cleaning interval, (seconds) → error
	fmt.Printf("cleaning interval restored to %d s\n", old)

	// --- Raw pointer access ---
	// ReadWord / WriteCommand handle the CRCs; here the data-ready flag and a
	// Stop Measurement command.
	w, err := chip.ReadWord(0x0202) // Raw read, (pointer) → ([]byte, error)
	chk(err)
	fmt.Printf("raw data-ready word: % X\n", w)
	chk(chip.WriteCommand(0x0104, nil)) // Raw write, (pointer, data) → error

	// --- Idle mode and reset ---
	// Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
	// stays clear. Reset returns to the power-on state (Idle mode).
	chk(chip.Stop()) // Stop measurement, () → error
	time.Sleep(2 * time.Second)
	ready, err := chip.DataReady() // Data-ready flag, () → (bool, error)
	chk(err)
	fmt.Println("data ready while idle:", ready)
	chk(chip.Reset()) // Software reset, () → error
	fmt.Println("reset done, module idle")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
