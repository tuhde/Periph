//go:build linux && !tinygo

// PCF2119 complete example — Linux host.
//
// Calls every public method of the Full driver once.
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
	// layouts: PCF2119Layout2Lines, PCF2119Layout1Line, PCF2119Layout1LineMux9
	fmt.Println(lcd.Rows(), lcd.Columns()) // Current layout, () → (int), () → (int)
	chk(lcd.SetVlcd(5.0))                  // Character-mode LCD voltage, (volts) → error — 2.2 .. 6.5 V, 0 = generator off
	chk(lcd.SetIconVlcd(5.0))              // Icon-mode LCD voltage, (volts) → error
	chk(lcd.SetVoltageMultiplier(4))       // HV generator stages, (stages 2..4) → error
	chk(lcd.SetTemperatureCoefficient(0))  // Temperature coefficient, (level 0..3) → error
	chk(lcd.Clear())                       // Clear display, () → error
	// fills DDRAM with spaces, cursor to home (2 ms)
	chk(lcd.PrintAt(0, 0, "Complete example")) // Write text, (col, row, text) → error
	chk(lcd.SetCursor(0, 1))                   // Move cursor, (col, row) → error
	chk(lcd.Write("Cursor + blink"))           // Write text at the cursor, (text) → error
	chk(lcd.Cursor(true, true))                // Cursor, (on, blink) → error
	time.Sleep(2 * time.Second)
	chk(lcd.Cursor(false, false)) // Cursor, (on, blink) → error

	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	arrow := []byte{0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00}
	chk(lcd.CreateChar(8, heart)) // Define user character, (index 0..15, rows[8]) → error
	// 8 rows of 5 bits into CGRAM, address counter back where it was
	chk(lcd.CreateChar(9, arrow))                                // Define user character, (index 0..15, rows[8]) → error
	chk(lcd.Clear())                                             // Clear display, () → error
	chk(lcd.SetCursor(0, 0))                                     // Move cursor, (col, row) → error
	chk(lcd.Write("I "))                                         // Write text at the cursor, (text) → error
	chk(lcd.WriteChar(8))                                        // Write raw character code, (code) → error
	chk(lcd.WriteChars([]byte{0x20, 0x41, 0x42, 0x43, 0x20, 9})) // Write raw character codes, (codes) → error
	time.Sleep(2 * time.Second)

	chk(lcd.Clear())                           // Clear display, () → error
	chk(lcd.SetEntryMode(true, false))         // Entry mode, (increment, shift) → error
	chk(lcd.PrintAt(0, 0, "Shift display ->")) // Write text, (col, row, text) → error
	chk(lcd.PrintAt(0, 1, "0123456789ABCDEF")) // Write text, (col, row, text) → error
	time.Sleep(time.Second)
	for i := 0; i < 6; i++ {
		chk(lcd.ShiftDisplay(true)) // Shift display, (right) → error
		time.Sleep(300 * time.Millisecond)
	}
	chk(lcd.Home())            // Return home, () → error — undoes the display shift
	chk(lcd.ShiftCursor(true)) // Shift cursor, (right) → error
	time.Sleep(time.Second)

	chk(lcd.SetIcon(0, true, false))         // Icon on/off, (index 0..159, on, blink) → error
	chk(lcd.SetIcon(1, true, true))          // Icon on/off, (index 0..159, on, blink) → error
	chk(lcd.SetIconMode(false, true, false)) // Icon control, (iconsOnly, blink, direct) → error — direct must NOT be used with an external VLCD supply
	time.Sleep(1500 * time.Millisecond)
	chk(lcd.ClearIcons())               // All icons off, () → error
	chk(lcd.SetOrientation(true, true)) // Mirror columns / rows, (mirrorColumns, mirrorRows) → error
	time.Sleep(time.Second)
	chk(lcd.SetOrientation(false, false)) // Mirror columns / rows, (mirrorColumns, mirrorRows) → error
	chk(lcd.SetScreen(false))             // Split-screen column connection, (mirrored) → error

	chk(lcd.Display(false)) // Display on/off, (on) → error
	time.Sleep(800 * time.Millisecond)
	chk(lcd.Display(true))             // Display on/off, (on) → error
	chk(lcd.ResetByInstruction())      // Re-run the initialisation sequence, () → error
	busy, address, _ := lcd.ReadBusy() // Busy flag and address counter, () → (bool, uint8, error) — needs a connection that can read
	fmt.Println(busy, address)

	fmt.Println("===DONE: 0 passed, 0 failed===")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
