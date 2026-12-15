//go:build linux && !tinygo

// PCF2119 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the PCF2119 check sequence. Prints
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

	// The chip has no ID register and the driver is write-only: every call must complete
	// without a bus error (a NACK is an error); the display is judged by eye.
	lcd, err := display.NewPCF2119Minimal(conn, display.PCF2119Variant2119, "A", 5.0)
	if err != nil {
		fmt.Println("FAIL new:", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		os.Exit(1)
	}
	check("minimal", lcd.Clear() == nil &&
		lcd.PrintAt(0, 0, "PCF2119 test") == nil &&
		lcd.SetCursor(30, 5) == nil && // out of range, ignored
		lcd.Write("caf\u00e9") == nil && // non-ASCII becomes '?'
		lcd.WriteChar(0x41) == nil &&
		lcd.Home() == nil)

	full, err := display.NewPCF2119Full(conn, display.PCF2119Variant2119, "A", 5.0)
	if err != nil {
		fmt.Println("FAIL new full:", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		os.Exit(1)
	}
	check("configure", full.Configure(display.PCF2119Layout2Lines) == nil && full.Rows() == 2 && full.Columns() == 16)
	check("configure_invalid", full.Configure(9) != nil)
	check("display_control", full.Display(true) == nil &&
		full.Cursor(true, true) == nil && full.Cursor(false, false) == nil &&
		full.SetEntryMode(true, false) == nil &&
		full.ShiftDisplay(true) == nil && full.ShiftDisplay(false) == nil &&
		full.ShiftCursor(true) == nil && full.ShiftCursor(false) == nil &&
		full.Home() == nil)
	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	check("custom_chars", full.CreateChar(8, heart) == nil && full.CreateChar(9, heart) == nil &&
		full.WriteChars([]byte{8, 9}) == nil && full.CreateChar(16, heart) != nil)
	check("voltage_orientation", full.SetVlcd(5.0) == nil && full.SetIconVlcd(5.0) == nil &&
		full.SetVoltageMultiplier(4) == nil && full.SetTemperatureCoefficient(0) == nil &&
		full.SetVlcd(7.0) != nil && full.SetOrientation(true, true) == nil &&
		full.SetOrientation(false, false) == nil && full.SetScreen(false) == nil)
	check("icons", full.SetIcon(0, true, false) == nil && full.SetIcon(1, true, true) == nil &&
		full.SetIconMode(false, true, false) == nil && full.SetIconMode(false, false, false) == nil &&
		full.ClearIcons() == nil && full.SetIcon(160, true, false) != nil)
	check("reset_by_instruction", full.ResetByInstruction() == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
