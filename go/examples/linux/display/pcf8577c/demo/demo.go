//go:build linux && !tinygo

// PCF8577C demo example — Linux host.
//
// Segment walk with bank flip: lights S1…S32 one at a time, prepares a second image in bank B and
// flips between the banks every 500 ms, then walks S1…S32 on both backplanes in duplex mode and clears the display.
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

	// --- Segment walk: light S1…S32 one at a time ---
	// Each single-segment update changes the shadow copy and sends one 5-byte transaction.
	for s := 1; s <= 32; s++ {
		must(lcd.SetSegment(uint8(s), true)) // Set segment, (segment 1–32, on=true) → error
		time.Sleep(50 * time.Millisecond)
	}
	must(lcd.Clear()) // Clear display, () → error

	// --- Two images, flipped with the BANK bit ---
	// Direct drive keeps two complete images (bank A = even, bank B = odd registers).
	// Loading a bank does not change what is shown; flipping to it sends only the
	// control byte, so the flip costs a single byte on the bus.
	must(lcd.WriteSegments(0x55555555)) // Write all segments, (bits 32-bit mask) → error
	must(lcd.WriteBank(1, 0x2AAAAAAA))  // Load a display memory, (bank 0/1, bits 32-bit mask) → error
	for i := 0; i <= 5; i++ {
		must(lcd.ShowBank(uint8(i % 2))) // Display a bank, (bank 0/1) → error
		time.Sleep(500 * time.Millisecond)
	}
	must(lcd.ShowBank(0)) // Display a bank, (bank 0/1) → error
	must(lcd.Clear())     // Clear display, () → error

	// --- Duplex: walk S1…S32 on BP1, then on BP2 ---
	// Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
	// The register layout is the same, so the data written above is still in place.
	must(lcd.SetMode(true)) // Select drive mode, (duplex) → error
	for s := 1; s <= 32; s++ {
		must(lcd.SetSegmentDuplex(uint8(s), 1, true)) // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → error
		time.Sleep(50 * time.Millisecond)
		must(lcd.SetSegmentDuplex(uint8(s), 1, false)) // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → error
	}
	for s := 1; s <= 32; s++ {
		must(lcd.SetSegmentDuplex(uint8(s), 2, true)) // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → error
		time.Sleep(50 * time.Millisecond)
		must(lcd.SetSegmentDuplex(uint8(s), 2, false)) // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → error
	}

	// --- Finish: blank both backplanes, back to direct drive ---
	must(lcd.WriteDuplex(0, 0)) // Write both backplanes, (bp1 mask, bp2 mask) → error
	must(lcd.SetMode(false))    // Select drive mode, (duplex) → error
	must(lcd.Clear())           // Clear display, () → error
}
