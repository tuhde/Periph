//go:build tinygo

// TEA5767 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a TEA5767 on I2C1 (GP4 = SDA, GP5 = SCL).
// Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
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
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	conn := connection.NewI2CConnection(i2c, 0x60, nil, nil)
	fm, err := comms.NewTEA5767Full(conn, 100.0)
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
	near := func(a, b float64) bool { return a > b-0.06 && a < b+0.06 }

	r, _ := fm.IsReady()
	check("is_ready_after_init", r)
	f, _ := fm.Frequency()
	check("frequency_near_100mhz", near(f, 100.0))

	check("set_frequency_97_5_ok", fm.SetFrequency(97.5) == nil)
	f, _ = fm.Frequency()
	check("set_frequency_near_97_5mhz", near(f, 97.5))
	check("set_frequency_rejects_120mhz", fm.SetFrequency(120.0) == comms.ErrTEA5767InvalidArgument)

	s, err := fm.ReadStatus()
	check("status_fields_in_range", err == nil && s.SignalLevel <= 15 && s.IFCounter <= 127)

	_ = fm.Mute(true)
	_ = fm.Mute(false)
	f, _ = fm.Frequency()
	check("mute_unmute_keeps_frequency", near(f, 97.5))

	found, err := fm.Seek(true)
	f, _ = fm.Frequency()
	check("seek_frequency_matches_chip", err == nil && (found == nil || near(f, *found)))

	check("configure_low_side", fm.Configure(comms.TEA5767BandUSEurope, comms.TEA5767Clock32K, false,
		comms.TEA5767DeEmphasis50us, comms.TEA5767SSLMid) == nil)
	_ = fm.SetFrequency(100.0)
	f, _ = fm.Frequency()
	check("low_side_frequency_near_100mhz", near(f, 100.0))
	_ = fm.Configure(comms.TEA5767BandUSEurope, comms.TEA5767Clock32K, true,
		comms.TEA5767DeEmphasis50us, comms.TEA5767SSLMid)

	_ = fm.Standby(true)
	time.Sleep(10 * time.Millisecond)
	_ = fm.Standby(false)
	r, _ = fm.IsReady()
	check("standby_cycle_is_ready", r)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
