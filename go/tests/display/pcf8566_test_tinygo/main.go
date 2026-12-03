//go:build tinygo

// PCF8566 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a PCF8566 on I2C1 (GP4 = SDA, GP5 = SCL).
// The PCF8566 cannot be read back: every command is checked for an I²C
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
	conn := connection.NewI2CConnection(i2c, display.PCF8566I2CAddress, nil, nil)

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

	// The PCF8566 is write-only: every check confirms the chip acknowledges the
	// transaction; the panel shows each step for visual inspection.
	lcd, err := display.NewPCF8566Minimal(conn)
	check("init", err == nil)
	if err == nil {
		ok := true
		for p := uint8(0); p < 12; p++ {
			ok = ok && lcd.SetDigit7seg(p, display.PCF8566SevenSeg[p%10]) == nil
		}
		check("set_digit_7seg", ok)
		all := make([]byte, 12)
		for i := range all {
			all[i] = display.PCF8566SevenSeg[8] | display.PCF8566SegDP
		}
		check("write_raw", lcd.WriteRaw(0, all) == nil)
		check("clear", lcd.Clear() == nil)
	}

	full, err := display.NewPCF8566Full(conn)
	check("full_init", err == nil)
	if err == nil {
		check("columns_per_byte_default", full.ColumnsPerByte() == 2)
		check("disable_enable", full.Disable() == nil && full.Enable() == nil)
		check("set_blink", full.SetBlink(display.PCF8566Blink2Hz, false) == nil && full.SetBlink(display.PCF8566BlinkOff, false) == nil)
		check("set_power_saving", full.SetPowerSaving(true) == nil && full.SetPowerSaving(false) == nil)
		check("set_mode_static", full.SetMode(1, display.PCF8566Bias1_2) == nil)
		check("columns_per_byte_static", full.ColumnsPerByte() == 8)
		check("set_bank", full.SetBank(1, 1) == nil && full.SetBank(0, 0) == nil)
		check("set_blink_alternate", full.SetBlink(display.PCF8566Blink1Hz, true) == nil && full.SetBlink(display.PCF8566BlinkOff, false) == nil)
		check("device_select", full.DeviceSelect(0) == nil)
		check("restore_1_4", full.SetMode(4, display.PCF8566Bias1_3) == nil && full.Clear() == nil)
	}

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
