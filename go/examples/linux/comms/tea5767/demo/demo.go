//go:build linux && !tinygo

// TEA5767 demo example — Linux host.
//
// Scans the US/Europe band station by station, logs level, stereo and IF count, then plays the strongest station.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x60"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x60) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()

	fm, err := comms.NewTEA5767Full(conn, 87.5) // Create TEA5767 driver, (connection, frequency_mhz=87.5 MHz) → (*TEA5767Full, error)
	if err != nil {
		panic(err)
	}

	// --- Scan the US/Europe band from the bottom ---
	// Each seek starts one 100 kHz step above the current station and stops on
	// the next one; nil means the search ran into the top of the band.
	_ = fm.Configure(comms.TEA5767BandUSEurope, comms.TEA5767Clock32K, true,
		comms.TEA5767DeEmphasis50us, comms.TEA5767SSLMid) // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → error
	_ = fm.SetFrequency(87.5) // Tune to frequency, (frequency_mhz MHz) → error
	_ = fm.Mute(true)         // Mute/unmute, (enable) → error

	count := 0
	var best comms.TEA5767Status
	for {
		freq, err := fm.Seek(true) // Seek next station, (up=true) → (*float64 MHz, error)
		if err != nil {
			panic(err)
		}
		if freq == nil {
			break
		}

		// --- Let the stereo decoder lock, then log the station ---
		// The IF counter should read about 0x37 (225 kHz); counts outside
		// 0x31-0x3E hint that the search stopped beside the carrier.
		time.Sleep(200 * time.Millisecond)
		s, _ := fm.ReadStatus() // Read all status fields, () → (TEA5767Status, error)
		bar := ""
		for i := uint8(0); i < s.SignalLevel; i++ {
			bar += "#"
		}
		mode := "mono"
		if s.Stereo {
			mode = "STEREO"
		}
		note := ""
		if s.IFCounter < 0x31 || s.IFCounter > 0x3E {
			note = "  off-tune?"
		}
		fmt.Printf("%6.2f MHz  level %2d %-15s %-6s  IF 0x%02X%s\n", *freq, s.SignalLevel, bar, mode, s.IFCounter, note)
		count++
		if count == 1 || s.SignalLevel > best.SignalLevel || (s.SignalLevel == best.SignalLevel && s.Stereo && !best.Stereo) {
			best = s
			best.FrequencyMhz = *freq
		}
	}
	fmt.Printf("Scan complete: %d station(s) found\n", count)

	// --- Play the best station: strongest level, stereo wins ties ---
	if count > 0 {
		_ = fm.SetFrequency(best.FrequencyMhz) // Tune to frequency, (frequency_mhz MHz) → error
		_ = fm.Mute(false)                     // Mute/unmute, (enable) → error
		fmt.Printf("Now playing %.2f MHz\n", best.FrequencyMhz)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
