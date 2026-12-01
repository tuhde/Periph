//go:build linux && !tinygo

// BU9796 demo example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

// Segment tester: lights every segment one by one (all SEG × COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR
// 0–31, steps through the 80/71/64/50 Hz frame rates, toggles line/frame
// inversion, prints REG1 and REG2 after each change and finishes with the
// display off.

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, display.BU9796Address, nil, nil) // Create I2C connection, (bus=1, addr=0x3E) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	lcd := display.NewBU9796Full(conn) // Create BU9796 Full driver, (conn) → *BU9796Full
	must(lcd.Init())                   // Run start sequence, () → error

	showRegisters := func(label string) {
		reg1, err := lcd.ReadRegister(1) // Read register, (which 1–2) → (uint8, error)
		must(err)
		reg2, err := lcd.ReadRegister(2) // Read register, (which 1–2) → (uint8, error)
		must(err)
		fmt.Printf("%-16s REG1=0x%02X REG2=0x%02X\n", label, reg1, reg2)
	}

	// --- Walk every segment ---
	// Each SEG × COM crossing is one bit of the 15-byte RAM; lighting them one
	// at a time shows which glass segment hangs on which driver pin.
	for seg := 0; seg < display.BU9796Segments; seg++ {
		for com := 0; com < display.BU9796Commons; com++ {
			must(lcd.SetSegment(seg, com, true)) // Set one segment, (seg 0–14, com 0–7, on bool) → error
			time.Sleep(100 * time.Millisecond)
			must(lcd.SetSegment(seg, com, false)) // Clear one segment, (seg 0–14, com 0–7, on bool) → error
		}
	}
	showRegisters("after walk")

	// --- All pixels on / off ---
	// APCTL overrides the RAM without touching it.
	must(lcd.AllPixels(display.BU9796PixelsOn)) // All-pixel mode, (BU9796PixelsNormal/On/Off) → error
	time.Sleep(time.Second)
	must(lcd.AllPixels(display.BU9796PixelsOff)) // All-pixel mode, (BU9796PixelsNormal/On/Off) → error
	time.Sleep(time.Second)
	must(lcd.AllPixels(display.BU9796PixelsOn)) // All-pixel mode, (BU9796PixelsNormal/On/Off) → error
	showRegisters("all pixels on")

	// --- Contrast sweep ---
	// EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 × VLCD.
	for evr := 0; evr < 32; evr++ {
		must(lcd.SetContrast(evr)) // Set EVR, (evr 0–31) → error
		time.Sleep(100 * time.Millisecond)
	}
	must(lcd.SetContrast(0)) // Set EVR, (evr 0–31) → error
	showRegisters("contrast 0")

	// --- Frame frequencies ---
	// Lower frame rates save power but may flicker.
	for _, hz := range []int{80, 71, 64, 50} {
		must(lcd.SetFrameRate(hz)) // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → error
		time.Sleep(time.Second)
		showRegisters(fmt.Sprintf("%d Hz", hz))
	}
	must(lcd.SetFrameRate(80)) // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → error

	// --- Inversion mode ---
	must(lcd.SetInversion(true)) // Set drive waveform, (line bool) → error
	showRegisters("line inversion")
	time.Sleep(time.Second)
	must(lcd.SetInversion(false)) // Set drive waveform, (line bool) → error
	showRegisters("frame inversion")

	must(lcd.AllPixels(display.BU9796PixelsNormal)) // All-pixel mode, (BU9796PixelsNormal/On/Off) → error
	must(lcd.DisplayOff())                          // Display off, () → error
	showRegisters("display off")
}
