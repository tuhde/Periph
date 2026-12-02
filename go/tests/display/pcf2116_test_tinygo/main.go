//go:build tinygo

// PCF2116 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a PCF2116 on I2C1 (GP4 = SDA, GP5 = SCL).
// Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
package main

import (
	"fmt"
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}); err != nil {
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	conn := connection.NewI2CConnection(i2c, 0x3A, nil, nil)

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
	lcd, err := display.NewPCF2116Minimal(conn)
	if err != nil {
		fmt.Println("FAIL new:", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	check("minimal", lcd.Clear() == nil &&
		lcd.PrintAt(0, 0, "PCF2116 test") == nil &&
		lcd.SetCursor(30, 5) == nil && // out of range, ignored
		lcd.Write("caf\u00e9") == nil && // non-ASCII becomes '?'
		lcd.WriteChar(0x41) == nil &&
		lcd.Home() == nil)

	full, err := display.NewPCF2116Full(conn, display.PCF2116Layout2x24, false)
	if err != nil {
		fmt.Println("FAIL new full:", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	check("configure", full.Configure(display.PCF2116Layout2x24, false) == nil && full.Lines() == 2 && full.Columns() == 24)
	check("configure_invalid", full.Configure(9, false) != nil)
	check("display_control", full.Display(true) == nil &&
		full.Cursor(true, true) == nil && full.Cursor(false, false) == nil &&
		full.SetEntryMode(true, false) == nil &&
		full.ShiftDisplay(true) == nil && full.ShiftDisplay(false) == nil &&
		full.ShiftCursor(true) == nil && full.ShiftCursor(false) == nil &&
		full.Home() == nil)
	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	check("custom_chars", full.CreateChar(0, heart) == nil && full.CreateChar(9, heart) == nil &&
		full.WriteChars([]byte{0, 1, 9}) == nil && full.CreateChar(16, heart) != nil)
	check("reset_by_instruction", full.ResetByInstruction() == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
