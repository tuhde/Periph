//go:build tinygo

// PCF2116 demo example — TinyGo / Raspberry Pi Pico W.
//
// Configures machine.I2C1 on the Pico W with GP4 = SDA and GP5 = SCL (100 kHz, the chip's
// maximum). Status display: custom characters, an uptime counter, display shifts, cursor and blink.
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

	conn := connection.NewI2CConnection(i2c, 0x3A, nil, nil) // Create I2C connection, (i2c, addr=0x3A) → (*I2CConnection)
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	lcd, err := display.NewPCF2116Full(conn, display.PCF2116Layout2x24, false) // Create PCF2116 driver, (connection, layout, generator) → (*PCF2116Full, error)
	chk(err)
	chk(lcd.Configure(display.PCF2116Layout2x24, false)) // Function set, (layout, generator) → error

	// --- Define the degree sign and a heart ---
	// Two user characters in CGRAM; they are written to the display as codes 0 and 1.
	degree := []byte{0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00}
	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	chk(lcd.CreateChar(0, degree)) // Define user character, (index 0..15, rows[8]) → error
	chk(lcd.CreateChar(1, heart))  // Define user character, (index 0..15, rows[8]) → error

	// --- Static title line ---
	chk(lcd.Clear())                                // Clear display, () → error
	chk(lcd.PrintAt(0, 0, "Periph PCF2116 status")) // Write text, (col, row, text) → error

	// --- Uptime counter once per second ---
	// Row 1 shows the counter, a temperature with the degree sign and a heart.
	for seconds := 0; seconds < 10; seconds++ {
		chk(lcd.SetCursor(0, 1))                               // Move cursor, (col, row) → error
		chk(lcd.Write(fmt.Sprintf("Up %3d s  21.5", seconds))) // Write text at the cursor, (text) → error
		chk(lcd.WriteChar(0))                                  // Write raw character code, (code) → error
		chk(lcd.Write("C "))                                   // Write text at the cursor, (text) → error
		chk(lcd.WriteChar(1))                                  // Write raw character code, (code) → error
		time.Sleep(time.Second)
	}

	// --- Scroll the display ---
	// The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
	for i := 0; i < 8; i++ {
		chk(lcd.ShiftDisplay(false)) // Shift display, (right) → error
		time.Sleep(200 * time.Millisecond)
	}
	for i := 0; i < 8; i++ {
		chk(lcd.ShiftDisplay(true)) // Shift display, (right) → error
		time.Sleep(200 * time.Millisecond)
	}
	chk(lcd.Home()) // Return home, () → error

	// --- Cursor and blink ---
	chk(lcd.SetCursor(21, 0))    // Move cursor, (col, row) → error
	chk(lcd.Cursor(true, false)) // Cursor, (on, blink) → error
	time.Sleep(1500 * time.Millisecond)
	chk(lcd.Cursor(true, true)) // Cursor, (on, blink) → error
	time.Sleep(1500 * time.Millisecond)
	chk(lcd.Cursor(false, false)) // Cursor, (on, blink) → error

	chk(lcd.Clear())        // Clear display, () → error
	chk(lcd.Display(false)) // Display on/off, (on) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
