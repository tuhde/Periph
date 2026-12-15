//go:build tinygo

// Si4703 demo example — TinyGo / Raspberry Pi Pico W.
//
// FM band scanner. Tunes to the bottom of the band, then calls Seek(up=true) until the band
// limit. For each station prints frequency, RSSI and mono/stereo; on a Si4703 collects RDS group
// types 0A/0B for up to 3 s and prints the 8-character station name. Then tunes the strongest
// station, fades the volume up and powers down.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 400_000,
	}); err != nil {
		panic(err)
	}

	conn := connection.NewI2CConnection(i2c, 0x10, nil, nil) // Create I2C connection, (i2c, addr=0x10) → *I2CConnection
	fm, err := comms.NewSi4703Full(conn, 87.5, 10, false)    // Create Si4703 driver, (connection, frequency_mhz=87.5, volume=10, crystal_oscillator=false) → (*Si4703Full, error)
	if err != nil {
		panic(err)
	}

	if fm.HasRDS() { // Si4703 only, () → bool
		if err := fm.EnableRDS(true); err != nil { // Enable RDS, (enable) → error
			panic(err)
		}
	}

	var bestFreq float64
	var bestRssi uint8
	for {
		freq, err := fm.Seek(true) // Seek to next station, (up=true) → (*float64 MHz, error)
		if err != nil {
			panic(err)
		}
		if freq == nil {
			break
		}
		rssi, _ := fm.SignalStrength() // Read RSSI, () → (uint8 dBuV, error)
		stereo := "mono"
		if st, _ := fm.IsStereo(); st { // Stereo indicator, () → (bool, error)
			stereo = "stereo"
		}

		// Program service name: group types 0A/0B carry 8 characters, two per
		// segment, addressed by block B bits 1:0. Collect for up to 3 s.
		name := []byte("        ")
		if fm.HasRDS() {
			for waited := 0; waited < 3000; waited += 40 {
				if g, _ := fm.ReadRDSGroup(2); g != nil { // Read raw RDS blocks, (max_errors=2) → (*[4]uint16, error)
					if g[1]>>12 == 0 {
						seg := int(g[1] & 0x03)
						name[seg*2] = byte(g[3] >> 8)
						name[seg*2+1] = byte(g[3])
					}
				}
				time.Sleep(40 * time.Millisecond)
			}
		}
		fmt.Printf("%6.2f MHz  RSSI=%3d dBuV  %s  %s\n", *freq, rssi, stereo, string(name))
		if rssi > bestRssi {
			bestRssi, bestFreq = rssi, *freq
		}
	}

	if bestFreq > 0 {
		fm.SetVolume(0) // Set volume, (level 0-15) → error
		fm.SetFrequency(bestFreq)
		for level := uint8(0); level <= 10; level++ { // fade in the strongest station
			fm.SetVolume(level)
			time.Sleep(200 * time.Millisecond)
		}
		fmt.Printf("Strongest: %.2f MHz\n", bestFreq)
	}
	fm.Standby(true, false) // Power down, (enable, audio_high_impedance=false) → error
}
