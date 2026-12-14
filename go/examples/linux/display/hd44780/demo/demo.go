//go:build linux && !tinygo

// HD44780 demo example — Linux host.
//
// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x27"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x27) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	// Two-row status display on a 16 x 2 module behind a PCF8574 backpack. Instead of the
	// backpack:
	//   connection.NewI2CCharLcdConnection(conn)                      AiP31068 0x3E / RW1063 0x3C..0x3F
	//   connection.NewParallelCharLcdConnection(rs, e, d4, d5, d6, d7, bl)  4-bit GPIO, R/W tied to GND
	link := connection.NewPCF8574CharLcdConnection(conn)                          // Create backpack link, (conn) → *PCF8574CharLcdConnection
	lcd, err := display.NewHD44780Full(link, 16, 2, display.HD44780RomA00, false) // Create HD44780 driver, (connection, columns, rows, rom, tallFont) → (*HD44780Full, error)
	chk(err)

	// --- Load the bar-graph characters ---
	// CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress
	// bar can grow one pixel column at a time.
	for index := 0; index < 5; index++ {
		rows := make([]byte, 8)
		for i := range rows {
			rows[i] = byte(0x1F<<(4-index)) & 0x1F
		}
		chk(lcd.CreateChar(index, rows)) // Define user character, (index 0..7, rows[8]) → error
	}

	// --- Title ---
	// The degree, ohm and micro signs prove that the ROM variant matches the module.
	chk(lcd.PrintAt(0, 0, "Status 25°C Ω µ")) // Write text, (col, row, text) → error

	// --- Progress bar, ten updates per second ---
	// 16 cells of 5 columns give 80 steps.
	for step := 0; step <= 80; step++ {
		chk(lcd.SetCursor(0, 1)) // Move cursor, (col, row) → error
		for i := 0; i < step/5; i++ {
			chk(lcd.WriteChar(4)) // Write raw character code, (code) → error
		}
		if step%5 != 0 {
			chk(lcd.WriteChar(byte(step%5 - 1))) // Write raw character code, (code) → error
		}
		time.Sleep(100 * time.Millisecond)
	}

	// --- Scroll the title away and switch the backlight off ---
	for i := 0; i < 16; i++ {
		chk(lcd.ShiftDisplay(false)) // Shift display, (right) → error
		time.Sleep(200 * time.Millisecond)
	}
	chk(lcd.Clear())          // Clear display, () → error
	chk(lcd.Backlight(false)) // Backlight, (on) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
