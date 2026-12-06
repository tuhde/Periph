//go:build linux && !tinygo

// PCF8577C complete example — Linux host.
//
// Calls every PCF8577CFull method once.
package main

import (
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
	conn, err := connection.NewI2CConnection(bus, display.PCF8577CI2CAddress, nil, nil) // Create I2C connection, (bus, addr=0x3A) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	lcd, err := display.NewPCF8577CFull(conn) // Create PCF8577C driver, (conn) → (*PCF8577CFull, error)
	must(err)
	// direct drive, bank A, all 32 segments off

	must(lcd.WriteSegments(0x0000FFFF)) // Write all segments, (bits 32-bit mask) → error
	// S1–S16 on, S17–S32 off, one transaction
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetSegment(1, false)) // Set segment, (segment 1–32, on=true) → error
	// S1 off, the shadow copy keeps the other 15
	must(lcd.SetSegment(32, true)) // Set segment, (segment 1–32, on=true) → error
	// S32 on
	time.Sleep(1000 * time.Millisecond)
	must(lcd.WriteRaw([]byte{0x7F, 0x00, 0x70, 0x00})) // Write raw bank-A bytes, (data 1–4 bytes) → error
	// registers 0–3: S1–S7, none, S21–S23, none
	time.Sleep(1000 * time.Millisecond)
	must(lcd.Clear()) // Clear display, () → error
	// all 32 segments off
	must(lcd.WriteBank(1, 0x55555555)) // Load a display memory, (bank 0/1, bits 32-bit mask) → error
	// fills bank B while bank A stays displayed
	must(lcd.ShowBank(1)) // Display a bank, (bank 0/1) → error
	// control byte only: flips to bank B, data untouched
	time.Sleep(1000 * time.Millisecond)
	must(lcd.ShowBank(0)) // Display a bank, (bank 0/1) → error
	// back to bank A (blank)
	must(lcd.SetMode(true)) // Select drive mode, (duplex) → error
	// duplex: 64 segments on BP1 + BP2
	must(lcd.WriteDuplex(0x0000FFFF, 0x7FFF0000)) // Write both backplanes, (bp1 mask, bp2 mask) → error
	// one 8-byte transaction, SBV advances by 1
	must(lcd.SetSegmentDuplex(1, 2, true)) // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → error
	// S1 on BP2
	time.Sleep(1000 * time.Millisecond)
	must(lcd.SetMode(false)) // Select drive mode, (duplex) → error
	// back to direct drive
	must(lcd.SetSubaddress(0)) // Select cascade device, (subaddress 0–7) → error
	// V5:V3 of the next control bytes; no bus access
	must(lcd.WriteRawAt(0, []byte{0x0F, 0x00, 0x70, 0x00})) // Write at a segment byte vector, (sbv 0–63, data) → error
	// SBV 0 = device 0, register 0; +2 per byte in direct drive
	must(lcd.OutputExpander(0x0000000F)) // Use outputs as expander, (bits 32-bit mask) → error
	// S1–S4 driven, same as write_segments
	time.Sleep(1000 * time.Millisecond)
	must(lcd.Clear()) // Clear display, () → error
	// all 32 segments off
}
