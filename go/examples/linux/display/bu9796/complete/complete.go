//go:build linux && !tinygo

// BU9796 complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

// Exercises every public method of the BU9796 Full driver.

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
	// reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

	must(lcd.SetSegment(3, 5, true)) // Set one segment, (seg 0–14, com 0–7, on bool) → error
	// updates the shadow RAM and writes that column
	on, err := lcd.GetPixel(3, 5) // Read shadow pixel, (seg 0–14, com 0–7) → (bool, error)
	must(err)                     // no bus access
	fmt.Println("pixel 3/5:", on)
	must(lcd.WriteRaw(0, []byte{0xFF, 0x81, 0x42})) // Write display data, (address 0–14, data) → error
	// bit n = COMn; also copied into the shadow RAM
	must(lcd.Update()) // Write whole shadow RAM, () → error
	// one transaction of 15 bytes
	must(lcd.Clear())         // Clear all segments, () → error
	must(lcd.SetContrast(10)) // Set EVR, (evr 0–31) → error
	// V0 = 0.75 × VLCD at EVR 10
	must(lcd.SetDuty(true)) // Set duty, (duty8 bool) → error
	// true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
	must(lcd.SetFrameRate(71)) // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → error
	// DISCTL plus the MODESET 200 Hz-mode bit
	must(lcd.SetInversion(true)) // Set drive waveform, (line bool) → error
	// true = line inversion, false = frame inversion
	must(lcd.AllPixels(display.BU9796PixelsOn))     // All-pixel mode, (BU9796PixelsNormal/On/Off) → error
	must(lcd.AllPixels(display.BU9796PixelsNormal)) // All-pixel mode, (BU9796PixelsNormal/On/Off) → error
	// back to showing the RAM
	reg1, err := lcd.ReadRegister(1) // Read register, (which 1–2) → (uint8, error)
	must(err)
	reg2, err := lcd.ReadRegister(2) // Read register, (which 1–2) → (uint8, error)
	must(err)                        // REG2 bit 2 = display on
	fmt.Printf("REG1: 0x%02X REG2: 0x%02X\n", reg1, reg2)
	must(lcd.SoftwareReset()) // Software reset, () → error
	// display off, defaults restored, RAM kept
	must(lcd.Update())    // Write whole shadow RAM, () → error
	must(lcd.DisplayOn()) // Display on, () → error
	// waits two frames before returning
	must(lcd.DisplayOff()) // Display off, () → error
	fmt.Println("done")
}
