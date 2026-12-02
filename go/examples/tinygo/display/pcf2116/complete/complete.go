//go:build tinygo

// PCF2116 complete example — TinyGo / Raspberry Pi Pico W.
//
// Configures machine.I2C1 on the Pico W with GP4 = SDA and GP5 = SCL (100 kHz, the chip's
// maximum). Calls every public method of the Full driver once.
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
	// layouts: PCF2116Layout1x24, PCF2116Layout2x12, PCF2116Layout2x24, PCF2116Layout4x12
	fmt.Println(lcd.Lines(), lcd.Columns()) // Current layout, () → (int), () → (int)
	chk(lcd.Clear())                        // Clear display, () → error
	// fills DDRAM with spaces, cursor to home (2 ms)
	chk(lcd.PrintAt(0, 0, "Complete example")) // Write text, (col, row, text) → error
	chk(lcd.SetCursor(0, 1))                   // Move cursor, (col, row) → error
	chk(lcd.Write("Cursor + blink"))           // Write text at the cursor, (text) → error
	chk(lcd.Cursor(true, true))                // Cursor, (on, blink) → error
	time.Sleep(2 * time.Second)
	chk(lcd.Cursor(false, false)) // Cursor, (on, blink) → error

	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	arrow := []byte{0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00}
	chk(lcd.CreateChar(0, heart)) // Define user character, (index 0..15, rows[8]) → error
	// 8 rows of 5 bits into CGRAM, address counter back to DDRAM 0
	chk(lcd.CreateChar(9, arrow))                                // Define user character, (index 0..15, rows[8]) → error
	chk(lcd.Clear())                                             // Clear display, () → error
	chk(lcd.SetCursor(0, 0))                                     // Move cursor, (col, row) → error
	chk(lcd.Write("I "))                                         // Write text at the cursor, (text) → error
	chk(lcd.WriteChar(0))                                        // Write raw character code, (code) → error
	chk(lcd.WriteChars([]byte{0x20, 0x41, 0x42, 0x43, 0x20, 9})) // Write raw character codes, (codes) → error
	time.Sleep(2 * time.Second)

	chk(lcd.Clear())                                   // Clear display, () → error
	chk(lcd.SetEntryMode(true, false))                 // Entry mode, (increment, shift) → error
	chk(lcd.PrintAt(0, 0, "Shift display ->"))         // Write text, (col, row, text) → error
	chk(lcd.PrintAt(0, 1, "0123456789ABCDEFGHIJKLMN")) // Write text, (col, row, text) → error
	time.Sleep(time.Second)
	for i := 0; i < 6; i++ {
		chk(lcd.ShiftDisplay(true)) // Shift display, (right) → error
		time.Sleep(300 * time.Millisecond)
	}
	chk(lcd.Home())            // Return home, () → error — undoes the display shift
	chk(lcd.ShiftCursor(true)) // Shift cursor, (right) → error
	time.Sleep(time.Second)

	chk(lcd.Display(false)) // Display on/off, (on) → error
	time.Sleep(800 * time.Millisecond)
	chk(lcd.Display(true))               // Display on/off, (on) → error
	chk(lcd.ResetByInstruction())        // Initialisation by instruction, () → error — datasheet Table 9
	busy, address, err := lcd.ReadBusy() // Busy flag and address counter, () → (bool, uint8, error) — needs a connection that can read
	fmt.Println(busy, address, err)

	fmt.Println("===DONE: 0 passed, 0 failed===")
}
