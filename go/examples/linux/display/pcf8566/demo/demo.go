//go:build linux && !tinygo

// PCF8566 demo example — Linux host.
//
// Digital clock: HH.MM.SS on six 7-segment digits once per second, 1 Hz
// blinking after a simulated "set" press, alternate-bank blinking in static
// mode, then power-saving, disable and clear.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	conn, err := connection.NewI2CConnection(bus, display.PCF8566I2CAddress, nil, nil) // Create I2C connection, (bus, addr=0x3E) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	lcd, err := display.NewPCF8566Full(conn) // Create PCF8566 driver, (conn) → (*PCF8566Full, error)
	must(err)
	seg := display.PCF8566SevenSeg

	showTime := func() {
		now := time.Now()
		parts := [3]int{now.Hour(), now.Minute(), now.Second()}
		data := make([]byte, 0, 6)
		for i, v := range parts {
			data = append(data, seg[v/10], seg[v%10])
			if i < 2 {
				data[len(data)-1] |= display.PCF8566SegDP // decimal points as separators
			}
		}
		must(lcd.WriteRaw(0, data)) // Write raw display data, (address 0–23, data) → error
		fmt.Printf("%02d.%02d.%02d\n", parts[0], parts[1], parts[2])
	}

	// --- Clock: HH.MM.SS once per second ---
	// Six digits in 1:4 mode take one byte each (two RAM columns per digit), so
	// one WriteRaw() from address 0 updates the whole time in one transaction.
	for i := 0; i < 10; i++ {
		showTime()
		time.Sleep(time.Second)
	}

	// --- "Set" pressed: blink at 1 Hz while the time is being set ---
	// The chip blinks by itself; the host keeps updating the RAM as before.
	must(lcd.SetBlink(display.PCF8566Blink1Hz, false)) // Set blinking, (frequency 0–3, alternateBank) → error
	for i := 0; i < 5; i++ {
		showTime()
		time.Sleep(time.Second)
	}
	must(lcd.SetBlink(display.PCF8566BlinkOff, false)) // Set blinking, (frequency 0–3, alternateBank) → error

	// --- Alternate-bank blinking in static mode ---
	// In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a
	// second image; with alternate-bank blinking the chip swaps the two banks
	// at the blink rate. Each byte covers eight segment outputs.
	must(lcd.SetMode(1, display.PCF8566Bias1_2))           // Set drive mode, (backplanes 1–4, bias 0–1) → error
	fmt.Println("columns per byte:", lcd.ColumnsPerByte()) // Columns per data byte, () → uint8
	must(lcd.SetBank(0, 0))                                // Select RAM banks, (inputBank 0/1, outputBank 0/1) → error
	must(lcd.WriteRaw(0, []byte{0x55, 0x55, 0x55}))        // Write raw display data, (address 0–23, data) → error
	must(lcd.SetBank(1, 0))                                // Select RAM banks, (inputBank 0/1, outputBank 0/1) → error
	must(lcd.WriteRaw(0, []byte{0xAA, 0xAA, 0xAA}))        // Write raw display data, (address 0–23, data) → error
	must(lcd.SetBlink(display.PCF8566Blink1Hz, true))      // Set blinking, (frequency 0–3, alternateBank) → error
	time.Sleep(5 * time.Second)

	// --- Shut down: power-saving, blank, clear ---
	// Power-saving needs the slower 21–48 kHz clock; then the display is blanked
	// and the RAM cleared, leaving the chip ready for the next start.
	must(lcd.SetBlink(display.PCF8566BlinkOff, false)) // Set blinking, (frequency 0–3, alternateBank) → error
	must(lcd.SetBank(0, 0))                            // Select RAM banks, (inputBank 0/1, outputBank 0/1) → error
	must(lcd.SetPowerSaving(true))                     // Set power-saving mode, (on) → error
	must(lcd.Disable())                                // Disable the display, () → error
	must(lcd.Clear())                                  // Clear the display RAM, () → error
	fmt.Println("done")
}
