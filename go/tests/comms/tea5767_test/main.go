//go:build linux && !tinygo

// TEA5767 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the TEA5767 check sequence. Prints
// PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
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
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x60"), 0, 8)
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_ADDR:", err)
		os.Exit(2)
	}
	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fmt.Printf("FAIL open: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		os.Exit(1)
	}
	defer conn.Close()
	fm, err := comms.NewTEA5767Full(conn, 100.0)
	if err != nil {
		fmt.Printf("FAIL new: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		os.Exit(1)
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
