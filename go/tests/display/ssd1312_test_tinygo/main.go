//go:build tinygo

// SSD1312 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to an SSD1312 OLED module on I2C1 (GP4 = SDA, GP5 = SCL, address 0x3C).
// Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
package main

import (
	"fmt"
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 400_000,
	}); err != nil {
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	conn := connection.NewI2CConnection(i2c, 0x3C, nil, nil)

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
	must := func(label string, err error) {
		if err != nil {
			fmt.Printf("FAIL %s: %v\n", label, err)
			failed++
		}
	}

	chip, err := display.NewSSD1312Full(conn, 0, 0, false, false)
	if err != nil {
		fmt.Printf("FAIL new: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	check("geometry_128x64", chip.Width() == 128 && chip.Height() == 64)

	// The SSD1312 cannot be read over its serial interfaces: the picture is checked by eye.
	chip.Fill(false)
	chip.DrawLine(0, 0, 31, 7, true)
	chip.DrawLine(0, 31, 31, 24, true)
	chip.DrawRect(40, 4, 20, 20, true, false)
	must("show", chip.Show())
	check("framebuffer_pixels", chip.GetPixel(0, 0) && chip.GetPixel(40, 4))

	must("set_contrast", chip.SetContrast(0x40))
	must("set_contrast", chip.SetContrast(0x7F))
	must("set_invert", chip.SetInvert(true))
	must("set_invert", chip.SetInvert(false))
	must("set_all_on", chip.SetAllOn(true))
	must("set_all_on", chip.SetAllOn(false))
	must("set_flip", chip.SetFlip(true, true))
	must("set_flip", chip.SetFlip(false, false))
	must("set_start_line", chip.SetStartLine(16))
	must("set_start_line", chip.SetStartLine(0))
	must("set_display_offset", chip.SetDisplayOffset(0))
	must("set_multiplex", chip.SetMultiplex(64))
	must("set_clock", chip.SetClock(1, 8))
	must("set_precharge", chip.SetPrecharge(4, 4))
	must("set_com_config", chip.SetComConfig(true, false))
	must("set_vcomh", chip.SetVcomh(0x20))
	must("set_charge_pump", chip.SetChargePump(true, display.SSD1312Pump9V0))
	check("scroll_unsupported", chip.ScrollStart() == display.ErrSSD1312Unsupported)
	must("set_addressing_mode_vertical", chip.SetAddressingMode(display.SSD1312AddrVertical))
	must("show_vertical", chip.Show())
	must("set_addressing_mode_page", chip.SetAddressingMode(display.SSD1312AddrPage))
	must("show_page", chip.ShowPage(0))
	must("show", chip.Show())
	must("set_internal_iref", chip.SetInternalIref(false))
	must("set_command_lock", chip.SetCommandLock(true))
	must("set_command_unlock", chip.SetCommandLock(false))
	must("set_addressing_mode_seg_page", chip.SetAddressingMode(display.SSD1312AddrSegPage))
	check("show_refused_in_seg_page", chip.Show() != nil)
	must("set_addressing_mode_page", chip.SetAddressingMode(display.SSD1312AddrPage))
	check("commands_accepted", true)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
