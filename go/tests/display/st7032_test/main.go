//go:build linux && !tinygo

// ST7032 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the ST7032 check sequence. Prints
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

	// The driver is write-only: every call must complete without a bus error (a NACK is an
	// error); the display is judged by eye.
	link := connection.NewI2CCharLcdConnection(conn)
	lcd, err := display.NewST7032Full(link, 2, 16, display.ST7032Supply3V3, -1)
	if err != nil {
		fmt.Println("FAIL new:", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		os.Exit(1)
	}
	check("text", lcd.Clear() == nil &&
		lcd.PrintAt(0, 0, "ST7032 test") == nil &&
		lcd.SetCursor(30, 5) == nil && // out of range, ignored
		lcd.Write("21 C") == nil &&
		lcd.WriteChar(0x41) == nil &&
		lcd.Home() == nil)
	check("display_control", lcd.Display(true) == nil &&
		lcd.Cursor(true, true) == nil && lcd.Cursor(false, false) == nil &&
		lcd.SetEntryMode(true, false) == nil &&
		lcd.ShiftDisplay(true) == nil && lcd.ShiftDisplay(false) == nil &&
		lcd.ShiftCursor(true) == nil && lcd.ShiftCursor(false) == nil &&
		lcd.SetDDRAMAddress(0x10) == nil && lcd.ReturnHome() == nil)
	heart := [8]uint8{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	check("custom_char_and_ext", lcd.CreateChar(0, heart) == nil && lcd.SetCursor(0, 1) == nil &&
		lcd.WriteChar(0) == nil && lcd.SetContrast(40) == nil && lcd.SetBooster(true) == nil && lcd.SetFollower(true, 4) == nil &&
		lcd.SetBias(false) == nil && lcd.SetOscFrequency(4) == nil && lcd.SetDoubleHeight(true) == nil &&
		lcd.SetDoubleHeight(false) == nil && lcd.Icon(false) == nil && lcd.WriteIcon(0, 0) == nil &&
		lcd.SendCommand(0x0C) == nil && lcd.SendData(0x2A) == nil)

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
