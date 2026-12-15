//go:build linux && !tinygo

// ST7032 complete example — Linux host.
//
// Blank or solid display? Check contrast (SetContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3E"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x3E) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	link := connection.NewI2CCharLcdConnection(conn)                            // Create I2C character LCD link, (conn) → *I2CCharLcdConnection
	lcd, err := display.NewST7032Full(link, 2, 16, display.ST7032Supply3V3, -1) // Create ST7032 driver, (connection, lines, columns, supply, contrast) → (*ST7032Full, error)
	chk(err)
	pause := func(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

	chk(lcd.Clear()) // Clear display, () → error
	// spaces to all DDRAM, cursor to (0, 0) (2 ms)
	chk(lcd.PrintAt(0, 0, "Complete example")) // Write text, (col, row, text) → error
	// ASCII 0x20..0x7D, anything else becomes '?'
	chk(lcd.SetCursor(0, 1)) // Move cursor, (col, row) → error
	// out-of-range positions are ignored
	chk(lcd.Write("Cursor + blink")) // Write text at the cursor, (text) → error
	chk(lcd.Cursor(true, true))      // Cursor, (on, blink) → error
	// underline cursor plus blinking block
	pause(2000)
	chk(lcd.Cursor(false, false)) // Cursor, (on, blink) → error

	heart := [8]uint8{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	chk(lcd.CreateChar(0, heart)) // Define user character, (index 0..7, rows[8]) → error
	// 8 rows of 5 bits into CGRAM, DDRAM address restored
	chk(lcd.Clear())      // Clear display, () → error
	chk(lcd.Write("I "))  // Write text at the cursor, (text) → error
	chk(lcd.WriteChar(0)) // Write raw character code, (code) → error
	// codes 0..7 show the CGRAM characters
	pause(2000)

	chk(lcd.SetContrast(16)) // Contrast, (value 0..63) → error
	// table 1: Power byte + Contrast low byte
	pause(1000)
	chk(lcd.SetContrast(56)) // Contrast, (value 0..63) → error
	pause(1000)
	chk(lcd.SetContrast(40)) // Contrast, (value 0..63) → error
	// 40 is the 3.3 V preset
	chk(lcd.SetBooster(true))     // Voltage booster, (on) → error
	chk(lcd.SetFollower(true, 4)) // Voltage follower, (on, ratio 0..7) → error
	// 1 + Rb/Ra = 2
	chk(lcd.SetBias(false)) // LCD bias, (quarter) → error
	// false = 1/5 bias
	chk(lcd.SetOscFrequency(4)) // Internal oscillator, (value 0..7) → error
	// 4 = 183 Hz frame frequency (reset value)

	chk(lcd.Home()) // Return home, () → error
	// address 0 and display shift undone, DDRAM kept
	chk(lcd.ShiftCursor(true)) // Move cursor, (right) → error
	// one cell without writing
	chk(lcd.SetDDRAMAddress(16)) // Raw DDRAM address, (address 0x00..0x7F) → error
	// first cell right of the visible window
	chk(lcd.Write("hidden text")) // Write text at the cursor, (text) → error
	for i := 0; i < 16; i++ {
		chk(lcd.ShiftDisplay(false)) // Shift display, (right) → error
		// scrolls every row, DDRAM unchanged
		pause(200)
	}
	chk(lcd.ReturnHome()) // Return home, () → error

	chk(lcd.SetEntryMode(false, false)) // Entry mode, (increment, shift) → error
	// the cursor now moves left after each character
	chk(lcd.PrintAt(15, 1, "desrever")) // Write text, (col, row, text) → error
	chk(lcd.SetEntryMode(true, false))  // Entry mode, (increment, shift) → error
	pause(2000)

	chk(lcd.Clear())                        // Clear display, () → error
	chk(lcd.PrintAt(0, 0, "Double height")) // Write text, (col, row, text) → error
	chk(lcd.SetDoubleHeight(true))          // Double height, (on) → error
	// one line of 16 characters, only row 0 addressable
	pause(2000)
	chk(lcd.SetDoubleHeight(false)) // Double height, (on) → error

	chk(lcd.Icon(true)) // ICON display, (on) → error
	// the reference module has no icons
	chk(lcd.WriteIcon(0, 0x10)) // Write ICON RAM, (address 0..15, value) → error
	chk(lcd.Icon(false))        // ICON display, (on) → error

	chk(lcd.SendCommand(0x0C)) // Raw instruction, (value) → error
	// display on, cursor off; bypasses address tracking
	chk(lcd.SetCursor(0, 0)) // Move cursor, (col, row) → error
	chk(lcd.SendData(0x2A))  // Raw data byte, (value) → error
	// writes '*' at the cursor
	pause(1000)

	chk(lcd.Display(false)) // Display on/off, (on) → error
	// DDRAM content is kept
	pause(800)
	chk(lcd.Display(true)) // Display on/off, (on) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
