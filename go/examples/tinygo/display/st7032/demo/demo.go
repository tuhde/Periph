//go:build tinygo

// ST7032 demo example — TinyGo / Raspberry Pi Pico W (I2C1, GP4 = SDA, GP5 = SCL).
//
// Blank or solid display? Check contrast (SetContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
package main

import (
	"fmt"
	"machine"
	"time"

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
		panic(err)
	}

	conn := connection.NewI2CConnection(i2c, 0x3E, nil, nil) // Create I2C connection, (i2c, addr=0x3E) → (*I2CConnection)
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	link := connection.NewI2CCharLcdConnection(conn)                            // Create I2C character LCD link, (conn) → *I2CCharLcdConnection
	lcd, err := display.NewST7032Full(link, 2, 16, display.ST7032Supply3V3, -1) // Create ST7032 driver, (connection, lines, columns, supply, contrast) → (*ST7032Full, error)
	chk(err)
	pause := func(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

	// --- Load the bar-graph characters ---
	// CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
	// can grow one pixel column at a time.
	for index := uint8(0); index < 5; index++ {
		pattern := uint8((0x1F << (4 - index)) & 0x1F)
		chk(lcd.CreateChar(index, [8]uint8{pattern, pattern, pattern, pattern, pattern, pattern, pattern, pattern})) // Define user character, (index 0..7, rows[8]) → error
	}

	// --- Title ---
	chk(lcd.PrintAt(0, 0, "Periph ST7032")) // Write text, (col, row, text) → error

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
		pause(100)
	}

	// --- Contrast sweep ---
	for c := uint8(24); c <= 56; c++ {
		chk(lcd.SetContrast(c)) // Contrast, (value 0..63) → error
		pause(80)
	}
	chk(lcd.SetContrast(40)) // Contrast, (value 0..63) → error

	// --- Marquee: shift the whole display ---
	chk(lcd.PrintAt(0, 1, "Shifted display ")) // Write text, (col, row, text) → error
	for i := 0; i < 8; i++ {
		chk(lcd.ShiftDisplay(true)) // Shift display, (right) → error
		pause(250)
	}
	chk(lcd.ReturnHome()) // Return home, () → error

	// --- Double-height message ---
	chk(lcd.Clear())                        // Clear display, () → error
	chk(lcd.SetDoubleHeight(true))          // Double height, (on) → error
	chk(lcd.PrintAt(0, 0, "Periph ST7032")) // Write text, (col, row, text) → error
	pause(3000)
	chk(lcd.SetDoubleHeight(false)) // Double height, (on) → error
	chk(lcd.Clear())                // Clear display, () → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
