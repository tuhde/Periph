//go:build linux && !tinygo

// TEA5767 complete example — Linux host.
//
// Calls every TEA5767Full method once.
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

	fm, err := comms.NewTEA5767Full(conn, 100.0) // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz) → (*TEA5767Full, error)
	// writes all five control bytes and waits for the tuning to settle
	if err != nil {
		panic(err)
	}

	_ = fm.SetFrequency(97.5) // Tune to frequency, (frequency_mhz MHz) → error
	// computes the PLL word and blocks until the ready flag is set
	f, _ := fm.Frequency() // Read tuned frequency, () → (float64 MHz, error)
	// converts the chip's actual PLL word back to MHz
	fmt.Printf("%.2f MHz\n", f)

	_ = fm.Mute(true) // Mute/unmute, (enable) → error
	// enable=true mutes both channels
	_ = fm.Mute(false)

	if found, _ := fm.Seek(true); found != nil { // Seek next station, (up=true) → (*float64 MHz, error)
		// autonomous search; nil means the band limit was reached
		fmt.Printf("seek: %.2f MHz\n", *found)
	}

	_ = fm.Configure(comms.TEA5767BandUSEurope, comms.TEA5767Clock32K, true,
		comms.TEA5767DeEmphasis50us, comms.TEA5767SSLMid) // Configure tuner, (band, clock, high_side_injection, de_emphasis, search_stop_level) → error
	// recomputes the PLL word and re-tunes to the current frequency

	_ = fm.SetMono(false) // Force mono/allow stereo, (enable) → error
	// false lets the stereo decoder work
	_ = fm.SetChannelMute(false, false) // Mute single channels, (left, right) → error
	// a muted channel also forces mono
	_ = fm.SetSoftMute(true) // Soft mute on/off, (enable) → error
	// attenuates the audio as the signal gets weak
	_ = fm.SetHighCutControl(true) // High cut control on/off, (enable) → error
	// narrows the audio bandwidth on weak signals
	_ = fm.SetStereoNoiseCancel(true) // Stereo noise cancelling on/off, (enable) → error
	// blends stereo to mono on weak signals

	_ = fm.SetPort(1, false) // Drive software port, (port 1–2, high) → error
	// open-collector output; high=true releases the pin
	_ = fm.SetSearchIndicator(true) // Ready flag on SWPORT1, (enable) → error
	// SWPORT1 then goes HIGH when a tuning completes

	ready, _ := fm.IsReady() // Check ready flag, () → (bool, error)
	// true once the last preset or search has completed
	blf, _ := fm.BandLimitReached() // Check band limit flag, () → (bool, error)
	// true if a search ran into the band edge
	stereo, _ := fm.IsStereo() // Check stereo indicator, () → (bool, error)
	// true if the station is received in stereo
	level, _ := fm.SignalLevel() // Read level ADC, () → (uint8 0–15, error)
	// about 3 dB per step, no absolute scale
	ifc, _ := fm.IFCounter() // Read IF counter, () → (uint8 0–127, error)
	// about 0x37 (225 kHz) when on tune
	fmt.Println(ready, blf, stereo, level, ifc)
	s, _ := fm.ReadStatus() // Read all status fields, () → (TEA5767Status, error)
	// one 5-byte read: FrequencyMhz, Ready, BandLimit, Stereo, SignalLevel, IFCounter
	fmt.Printf("%+v\n", s)

	_ = fm.Standby(true) // Enter/leave standby, (enable) → error
	// low-current mode; the bus stays active
	time.Sleep(time.Second)
	_ = fm.Standby(false)
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
