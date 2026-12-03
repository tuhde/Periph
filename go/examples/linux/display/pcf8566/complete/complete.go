//go:build linux && !tinygo

// PCF8566 complete example — Linux host.
//
// Calls every PCF8566Full method once.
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
	// 1:4 mux, 1/3 bias, display on, RAM cleared
	must(err)
	seg := display.PCF8566SevenSeg

	must(lcd.SetDigit7seg(0, seg[1]|display.PCF8566SegDP)) // Write one digit, (position 0–11, segments) → error
	// "1." at RAM column 0 (two columns per digit)
	must(lcd.WriteRaw(2, []byte{seg[2], seg[3]})) // Write raw display data, (address 0–23, data) → error
	// "23" at columns 2–5, one byte per digit in 1:4 mode
	time.Sleep(time.Second)
	must(lcd.Disable()) // Disable the display, () → error
	// blanks the panel, RAM is kept
	time.Sleep(time.Second)
	must(lcd.Enable()) // Enable the display, () → error
	// shows the RAM contents again
	must(lcd.SetBlink(display.PCF8566Blink2Hz, false)) // Set blinking, (frequency 0–3, alternateBank) → error
	// blinks the whole display at about 2 Hz
	time.Sleep(2 * time.Second)
	must(lcd.SetBlink(display.PCF8566BlinkOff, false)) // Set blinking, (frequency 0–3, alternateBank) → error
	// stops blinking
	must(lcd.SetPowerSaving(true)) // Set power-saving mode, (on) → error
	// LP = 1: lower current, needs the slower clock
	must(lcd.SetPowerSaving(false)) // Set power-saving mode, (on) → error
	// back to normal mode
	must(lcd.DeviceSelect(0)) // Select device, (subaddress 0–7) → error
	// subaddress counter for cascaded drivers
	must(lcd.SetMode(1, display.PCF8566Bias1_2)) // Set drive mode, (backplanes 1–4, bias 0–1) → error
	// static drive, 1/2 bias; E and LP are kept
	fmt.Println("columns per byte:", lcd.ColumnsPerByte()) // Columns per data byte, () → uint8
	// 8 in static mode
	must(lcd.SetBank(1, 0)) // Select RAM banks, (inputBank 0/1, outputBank 0/1) → error
	// write to bank 1 while bank 0 stays displayed
	must(lcd.SetBank(0, 0)) // Select RAM banks, (inputBank 0/1, outputBank 0/1) → error
	// write to and display bank 0
	must(lcd.SetMode(4, display.PCF8566Bias1_3)) // Set drive mode, (backplanes 1–4, bias 0–1) → error
	// back to 1:4 multiplex, 1/3 bias
	must(lcd.Clear()) // Clear the display RAM, () → error
	// zero bytes over all 24 columns
}
