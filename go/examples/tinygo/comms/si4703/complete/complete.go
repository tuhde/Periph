//go:build tinygo

// Si4703 complete example — TinyGo / Raspberry Pi Pico W.
//
// Calls every method of the Full API once.
// The chip must have been reset into 2-wire mode since power-on (see comms.Si4703Reset2Wire).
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
	fm, err := comms.NewSi4703Full(conn, 100.0, 8, false)    // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → (*Si4703Full, error)
	check(err)

	check(fm.SetFrequency(97.5)) // Tune to frequency, (frequency_mhz) → error — nearest channel; blocks until STC
	freq, err := fm.Frequency()  // Read tuned frequency, () → (float64 MHz, error)
	check(err)
	fmt.Printf("%.2f MHz\n", freq)

	check(fm.SetVolume(10))    // Set volume, (level 0-15) → error
	check(fm.Mute(false))      // Mute/unmute, (enable) → error
	next, err := fm.Seek(true) // Seek next station, (up=true) → (*float64 MHz, error)
	check(err)
	fmt.Println(next)

	check(fm.Configure(comms.Si4703BandUSEurope, comms.Si4703Space100K, 50, false)) // Configure tuner, (band, space, de_emphasis_us=50, seek_wrap=false) → error — re-tunes
	check(fm.ConfigureSeek(25, 4, 8))                                               // Set seek qualifiers, (threshold 0-127, snr 0-7, impulse 0-15) → error
	check(fm.SetMono(false))                                                        // Force mono/allow stereo, (enable) → error
	check(fm.SetSoftmute(true, 0, 0))                                               // Configure soft mute, (enable, rate 0-3, attenuation 0-3) → error
	check(fm.SetExtendedVolumeRange(false))                                         // Lower the volume range by 30 dB, (enable) → error
	check(fm.SetStereoBlend(0))                                                     // Stereo/mono blend range, (range 0-3) → error
	check(fm.SetAGC(true))                                                          // Enable the AGC, (enable) → error
	check(fm.SetGPIO(1, comms.Si4703GPIOHighZ))                                     // Configure GPIO1..3, (pin, mode) → error

	rssi, err := fm.SignalStrength() // Read RSSI, () → (uint8 dBuV 0-75, error)
	check(err)
	stereo, _ := fm.IsStereo()   // Stereo indicator, () → (bool, error)
	station, _ := fm.IsStation() // Real station?, () → (bool, error)
	fmt.Println(rssi, stereo, station)
	dev, rev, fw := fm.PartInfo() // Part identification, () → (device, revision, firmware)
	fmt.Println(dev, rev, fw)

	if fm.HasRDS() { // Si4703 only, () → bool
		check(fm.EnableRDS(true)) // Enable RDS, (enable) → error
		time.Sleep(time.Second)
		sync, _ := fm.RDSSynchronized() // RDS synchronised, () → (bool, error)
		ready, _ := fm.RDSReady()       // RDS group ready, () → (bool, error)
		group, _ := fm.ReadRDSGroup(2)  // Read raw RDS blocks, (max_errors=2) → (*[4]uint16, error)
		fmt.Println(sync, ready, group)
	}

	check(fm.EnableInterrupt(comms.Si4703SourceSeekTuneComplete)) // Enable GPIO2 interrupt, (source) → error
	pending, _ := fm.PollInterrupt()                              // Pending sources, () → (uint8 source bits, error)
	fmt.Println(pending)
	fm.OnInterrupt(func(status uint8) { fmt.Println("interrupt", status) }) // Subscribe, (callback) — falling edge on the connection's IntPin, else polling
	fm.OffInterrupt()                                                       // Unsubscribe, ()
	check(fm.DisableInterrupt(comms.Si4703SourceSeekTuneComplete))          // Disable interrupt, (source) → error

	check(fm.Standby(true, false)) // Power down, (enable, audio_high_impedance=false) → error
	time.Sleep(10 * time.Millisecond)
	check(fm.Standby(false, false)) // Power up and re-tune
}

func check(err error) {
	if err != nil {
		panic(err)
	}
}
