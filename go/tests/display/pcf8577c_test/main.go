//go:build linux && !tinygo

// PCF8577C hardware test — Linux host.
//
// The PCF8577C cannot be read back: every command is checked for an I²C
// acknowledge and the panel shows each step for visual inspection. Prints
// PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3A"), 0, 8)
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

	// The PCF8577C is write-only: every check confirms the chip acknowledges the
	// transaction; the panel shows each step for visual inspection.
	lcd, err := display.NewPCF8577CMinimal(conn)
	check("init", err == nil)
	if err == nil {
		check("write_segments", lcd.WriteSegments(0x0000FFFF) == nil)
		ok := true
		for s := uint8(1); s <= 32; s++ {
			ok = ok && lcd.SetSegment(s, true) == nil
		}
		check("set_segment", ok)
		check("write_raw", lcd.WriteRaw([]byte{0x55, 0x2A, 0x55, 0x2A}) == nil)
		check("clear", lcd.Clear() == nil)
	}

	full, err := display.NewPCF8577CFull(conn)
	check("full_init", err == nil)
	if err == nil {
		check("write_bank", full.WriteBank(1, 0x55555555) == nil)
		check("show_bank", full.ShowBank(1) == nil && full.ShowBank(0) == nil)
		check("set_mode_duplex", full.SetMode(true) == nil)
		check("write_duplex", full.WriteDuplex(0x0000FFFF, 0xFFFF0000) == nil)
		check("set_segment_duplex", full.SetSegmentDuplex(1, 2, true) == nil)
		check("set_mode_direct", full.SetMode(false) == nil)
		check("set_subaddress", full.SetSubaddress(0) == nil)
		check("write_raw_at", full.WriteRawAt(0, []byte{0x0F, 0x00, 0x70, 0x00}) == nil)
		check("output_expander", full.OutputExpander(0x0000000F) == nil)
		check("restore", full.WriteDuplex(0, 0) == nil && full.Clear() == nil)
	}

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
