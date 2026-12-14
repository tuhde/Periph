//go:build tinygo

// HD44780 complete example — TinyGo / Raspberry Pi Pico W (I2C1, GP4 = SDA, GP5 = SCL).
//
// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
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

	conn := connection.NewI2CConnection(i2c, 0x27, nil, nil) // Create I2C connection, (i2c, addr=0x27) → (*I2CConnection)
	chk := func(err error) {
		if err != nil {
			panic(err)
		}
	}

	// Other links:
	//   connection.NewI2CCharLcdConnection(conn)                      AiP31068 0x3E / RW1063 0x3C..0x3F
	//   connection.NewParallelCharLcdConnection(rs, e, d4, d5, d6, d7, bl)  4-bit GPIO, R/W tied to GND
	link := connection.NewPCF8574CharLcdConnection(conn)                          // Create backpack link, (conn) → *PCF8574CharLcdConnection
	lcd, err := display.NewHD44780Full(link, 16, 2, display.HD44780RomA00, false) // Create HD44780 driver, (connection, columns, rows, rom, tallFont) → (*HD44780Full, error)
	chk(err)
	pause := func(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

	chk(lcd.Clear()) // Clear display, () → error
	// spaces to all DDRAM, cursor to (0, 0) (5 ms)
	chk(lcd.PrintAt(0, 0, "Complete example")) // Write text, (col, row, text) → error
	// mapped to the ROM variant, one cell per code point
	chk(lcd.SetCursor(0, 1)) // Move cursor, (col, row) → error
	// out-of-range positions are ignored
	chk(lcd.Write("21°C 4.7µF")) // Write text at the cursor, (text) → error
	// degree and micro signs exist in the A00 ROM
	chk(lcd.WriteChar(0xF4)) // Write raw character code, (code) → error
	// 0xF4 is the ohm sign in A00
	pause(2000)

	chk(lcd.Cursor(true, true)) // Cursor, (on, blink) → error
	// underline cursor plus blinking block
	pause(2000)
	chk(lcd.Cursor(false, false)) // Cursor, (on, blink) → error

	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	chk(lcd.CreateChar(0, heart)) // Define user character, (index 0..7, rows[8]) → error
	// 8 rows of 5 bits into CGRAM, DDRAM address restored
	chk(lcd.Clear())      // Clear display, () → error
	chk(lcd.Write("I "))  // Write text at the cursor, (text) → error
	chk(lcd.WriteChar(0)) // Write raw character code, (code) → error
	// codes 0..7 show the CGRAM characters
	pause(2000)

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
	chk(lcd.Home()) // Return home, () → error

	chk(lcd.SetEntryMode(false, false)) // Entry mode, (increment, shift) → error
	// the cursor now moves left after each character
	chk(lcd.PrintAt(15, 1, "desrever")) // Write text, (col, row, text) → error
	chk(lcd.SetEntryMode(true, false))  // Entry mode, (increment, shift) → error
	pause(2000)

	chk(lcd.SendCommand(0x0C)) // Raw instruction, (value) → error
	// display on, cursor off; bypasses address tracking
	chk(lcd.SetCursor(0, 0)) // Move cursor, (col, row) → error
	chk(lcd.SendData(0x2A))  // Raw data byte, (value) → error
	// writes '*' at the cursor
	pause(1000)

	chk(lcd.Display(false)) // Display on/off, (on) → error
	// DDRAM content is kept
	pause(800)
	chk(lcd.Display(true))    // Display on/off, (on) → error
	chk(lcd.Backlight(false)) // Backlight, (on) → error
	pause(800)
	chk(lcd.Backlight(true)) // Backlight, (on) → error

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
