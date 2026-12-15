//go:build tinygo

// Si4703 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// The chip must already have been reset into 2-wire mode.
package main

import (
	"fmt"
	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
	"machine"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 400_000,
	}); err != nil {
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	conn := connection.NewI2CConnection(i2c, 0x10, nil, nil)

	fm, err := comms.NewSi4703Full(conn, 100.0, 8, false)
	if err != nil {
		fmt.Printf("FAIL new: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Println("PASS", label)
			passed++
		} else {
			fmt.Println("FAIL", label)
			failed++
		}
	}

	dev, _, _ := fm.PartInfo()
	check("part_info device is Si4702 or Si4703", dev == 1 || dev == 9)
	f, err := fm.Frequency()
	check("frequency near 100.0 MHz", err == nil && f > 99.8 && f < 100.2)

	check("set_frequency", fm.SetFrequency(97.5) == nil)
	f, err = fm.Frequency()
	check("set_frequency: frequency near 97.5 MHz", err == nil && f > 97.3 && f < 97.7)

	check("set_volume", fm.SetVolume(10) == nil)
	rssi, err := fm.SignalStrength()
	check("signal_strength in range", err == nil && rssi <= 75)
	_, err = fm.IsStereo()
	check("is_stereo", err == nil)

	check("mute", fm.Mute(true) == nil)
	check("unmute", fm.Mute(false) == nil)

	_, err = fm.Seek(true)
	check("seek: returns", err == nil)

	check("set_mono", fm.SetMono(true) == nil && fm.SetMono(false) == nil)
	check("configure_seek", fm.ConfigureSeek(25, 4, 8) == nil)
	_, err = fm.PollInterrupt()
	check("poll_interrupt", err == nil)

	check("standby", fm.Standby(true, false) == nil)
	check("wake", fm.Standby(false, false) == nil)
	f, err = fm.Frequency()
	check("standby/wake: frequency still valid", err == nil && f > 87.4 && f < 108.1)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
