//go:build tinygo

// PCF8577C hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a PCF8577C on I2C1 (GP4 = SDA, GP5 = SCL).
// The PCF8577C cannot be read back: every command is checked for an I²C
// acknowledge. Prints PASS/FAIL per check and ends with the standard
// ===DONE: ... === line.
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
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	time.Sleep(time.Millisecond) // >= 1 ms after power-on before the first transfer
	conn := connection.NewI2CConnection(i2c, display.PCF8577CI2CAddress, nil, nil)

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Printf("PASS %s\n", label)
			passed++
		} else {
			fmt.Printf("FAIL %s\n", label)
			failed++
		}
	}

	// The PCF8577C is write-only: every check confirms the chip acknowledges the
	// transaction; the panel shows each step for visual inspection.
	lcd, err := display.NewPCF8577CMinimal(conn)
	check("init", err == nil)
	if err == nil {
		check("write_segments", lcd.WriteSegments(0x0000FFFF) == nil)
		ok := true
		for s := uint8(1); s <= 32; s++ {
			ok = ok && lcd.SetSegment(s, true) == nil
		}
		check("set_segment", ok)
		check("write_raw", lcd.WriteRaw([]byte{0x55, 0x2A, 0x55, 0x2A}) == nil)
		check("clear", lcd.Clear() == nil)
	}

	full, err := display.NewPCF8577CFull(conn)
	check("full_init", err == nil)
	if err == nil {
		check("write_bank", full.WriteBank(1, 0x55555555) == nil)
		check("show_bank", full.ShowBank(1) == nil && full.ShowBank(0) == nil)
		check("set_mode_duplex", full.SetMode(true) == nil)
		check("write_duplex", full.WriteDuplex(0x0000FFFF, 0xFFFF0000) == nil)
		check("set_segment_duplex", full.SetSegmentDuplex(1, 2, true) == nil)
		check("set_mode_direct", full.SetMode(false) == nil)
		check("set_subaddress", full.SetSubaddress(0) == nil)
		check("write_raw_at", full.WriteRawAt(0, []byte{0x0F, 0x00, 0x70, 0x00}) == nil)
		check("output_expander", full.OutputExpander(0x0000000F) == nil)
		check("restore", full.WriteDuplex(0, 0) == nil && full.Clear() == nil)
	}

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
