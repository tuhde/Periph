//go:build linux && !tinygo

// PCF2119 demo example — Linux host.
//
// Status display: custom characters, an uptime counter, display shifts, cursor and blink.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3A"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3A) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	// vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
	// (a board without external supply shows nothing while vlcd is 0).
	lcd, err := display.NewPCF2119Full(conn, display.PCF2119Variant2119, "A", 5.0) // Create PCF2119 driver, (connection, variant, charset, vlcd) → (*PCF2119Full, error)
	chk(err)
	chk(lcd.Configure(display.PCF2119Layout2Lines)) // Function set, (layout) → error

	// --- Define the degree sign and a heart ---
	// Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
	degree := []byte{0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00}
	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	chk(lcd.CreateChar(8, degree)) // Define user character, (index 0..15, rows[8]) → error
	chk(lcd.CreateChar(9, heart))  // Define user character, (index 0..15, rows[8]) → error

	// --- Static title line ---
	chk(lcd.Clear())                         // Clear display, () → error
	chk(lcd.PrintAt(0, 0, "Periph PCF2119")) // Write text, (col, row, text) → error

	// --- Uptime counter once per second ---
	// Row 1 shows the counter, a temperature with the degree sign and a heart.
	for seconds := 0; seconds < 10; seconds++ {
		chk(lcd.SetCursor(0, 1))                              // Move cursor, (col, row) → error
		chk(lcd.Write(fmt.Sprintf("Up %3d s 21.5", seconds))) // Write text at the cursor, (text) → error
		chk(lcd.WriteChar(8))                                 // Write raw character code, (code) → error
		chk(lcd.Write("C"))                                   // Write text at the cursor, (text) → error
		chk(lcd.WriteChar(9))                                 // Write raw character code, (code) → error
		time.Sleep(time.Second)
	}

	// --- Light the first 10 icons one by one ---
	// A module without icon segments shows nothing for the icon steps.
	for i := 0; i < 10; i++ {
		chk(lcd.SetIcon(i, true, false)) // Icon on/off, (index 0..159, on, blink) → error
		time.Sleep(200 * time.Millisecond)
	}

	// --- Let one icon blink ---
	chk(lcd.SetIcon(3, true, true))          // Icon on/off, (index 0..159, on, blink) → error
	chk(lcd.SetIconMode(false, true, false)) // Icon control, (iconsOnly, blink, direct) → error
	time.Sleep(3 * time.Second)
	chk(lcd.SetIconMode(false, false, false)) // Icon control, (iconsOnly, blink, direct) → error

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

	// --- Rotate by 180 degrees and back ---
	chk(lcd.SetOrientation(true, true)) // Mirror columns / rows, (mirrorColumns, mirrorRows) → error
	time.Sleep(2 * time.Second)
	chk(lcd.SetOrientation(false, false)) // Mirror columns / rows, (mirrorColumns, mirrorRows) → error

	chk(lcd.ClearIcons())   // All icons off, () → error
	chk(lcd.Clear())        // Clear display, () → error
	chk(lcd.Display(false)) // Display on/off, (on) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
