//go:build linux && !tinygo

// Si4703 hardware test — Linux host.
//
// Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// The chip must already have been reset into 2-wire mode.
package main

import (
	"fmt"
	"github.com/tuhde/Periph/go/periph/chips/comms"
	"github.com/tuhde/Periph/go/periph/connection"
	"os"
	"strconv"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x10"), 0, 8)
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_ADDR:", err)
		os.Exit(2)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connection:", err)
		os.Exit(2)
	}
	defer conn.Close()

	fm, err := comms.NewSi4703Full(conn, 100.0, 8, false)
	if err != nil {
		fmt.Fprintln(os.Stderr, "new:", err)
		os.Exit(2)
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
	if failed != 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
