//go:build linux && !tinygo

// PCF8566 hardware test — Linux host.
//
// The PCF8566 cannot be read back: every command is checked for an I²C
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3E"), 0, 8)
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

	// The PCF8566 is write-only: every check confirms the chip acknowledges the
	// transaction; the panel shows each step for visual inspection.
	lcd, err := display.NewPCF8566Minimal(conn)
	check("init", err == nil)
	if err == nil {
		ok := true
		for p := uint8(0); p < 12; p++ {
			ok = ok && lcd.SetDigit7seg(p, display.PCF8566SevenSeg[p%10]) == nil
		}
		check("set_digit_7seg", ok)
		all := make([]byte, 12)
		for i := range all {
			all[i] = display.PCF8566SevenSeg[8] | display.PCF8566SegDP
		}
		check("write_raw", lcd.WriteRaw(0, all) == nil)
		check("clear", lcd.Clear() == nil)
	}

	full, err := display.NewPCF8566Full(conn)
	check("full_init", err == nil)
	if err == nil {
		check("columns_per_byte_default", full.ColumnsPerByte() == 2)
		check("disable_enable", full.Disable() == nil && full.Enable() == nil)
		check("set_blink", full.SetBlink(display.PCF8566Blink2Hz, false) == nil && full.SetBlink(display.PCF8566BlinkOff, false) == nil)
		check("set_power_saving", full.SetPowerSaving(true) == nil && full.SetPowerSaving(false) == nil)
		check("set_mode_static", full.SetMode(1, display.PCF8566Bias1_2) == nil)
		check("columns_per_byte_static", full.ColumnsPerByte() == 8)
		check("set_bank", full.SetBank(1, 1) == nil && full.SetBank(0, 0) == nil)
		check("set_blink_alternate", full.SetBlink(display.PCF8566Blink1Hz, true) == nil && full.SetBlink(display.PCF8566BlinkOff, false) == nil)
		check("device_select", full.DeviceSelect(0) == nil)
		check("restore_1_4", full.SetMode(4, display.PCF8566Bias1_3) == nil && full.Clear() == nil)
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
