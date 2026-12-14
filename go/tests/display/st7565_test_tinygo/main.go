//go:build tinygo

// ST7565 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Wiring: SI=GP19 (SPI0 TX), SCL=GP18, CS1B=GP17, A0=GP20, RSTB=GP21.
// The picture itself is verified by eye (see the demo example). Prints PASS/FAIL per
// check and ends with the standard ===DONE: ... === line.
package main

import (
	"fmt"
	"machine"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	if err := machine.SPI0.Configure(machine.SPIConfig{
		SCK:       machine.GP18,
		SDO:       machine.GP19,
		SDI:       machine.GP16,
		Frequency: 4_000_000,
		Mode:      0,
	}); err != nil {
		fmt.Printf("FAIL spi_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	dc := connection.NewGpioOutputPin(machine.GP20)
	res := connection.NewGpioOutputPin(machine.GP21)
	conn, err := connection.NewDisplayConnectionHardwareSPI(machine.SPI0, machine.GP17, dc, res, nil, connection.WireModeSimplex)
	if err != nil {
		fmt.Printf("FAIL connection: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}

	passed, failed := 0, 0
	check := func(label string, ok bool) {
		if ok {
			fmt.Println("PASS", label)
			passed++
		} else {
			fmt.Println("FAIL", label)
			failed++
		}
	}

	lcd, err := display.NewST7565Full(conn, display.DefaultST7565Config())
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	check("geometry_128x64", lcd.Width() == 128 && lcd.Height() == 64)
	lcd.DrawRect(0, 0, 128, 64, true, false)
	check("framebuffer_readback", lcd.GetPixel(0, 0) && !lcd.GetPixel(5, 5))
	check("contrast_range_rejected", lcd.SetContrast(64) != nil)
	check("booster_rejected", lcd.SetBooster(7) != nil)
	lcd.DrawLine(0, 0, 127, 63, true)
	ok := lcd.Show() == nil &&
		lcd.ShowPage(0) == nil &&
		lcd.WriteIcons(make([]byte, 128)) == nil &&
		lcd.SetContrast(30) == nil &&
		lcd.SetContrast(22) == nil &&
		lcd.SetRegulationRatio(6.0) == nil &&
		lcd.SetRegulationRatio(6.5) == nil &&
		lcd.SetBias(7) == nil &&
		lcd.SetBias(9) == nil &&
		lcd.SetInvert(true) == nil &&
		lcd.SetInvert(false) == nil &&
		lcd.SetAllOn(true) == nil &&
		lcd.SetAllOn(false) == nil &&
		lcd.SetFlip(true, true) == nil &&
		lcd.SetFlip(false, false) == nil &&
		lcd.SetStartLine(16) == nil &&
		lcd.SetStartLine(0) == nil &&
		lcd.SetDisplay(false) == nil &&
		lcd.SetDisplay(true) == nil &&
		lcd.Sleep() == nil &&
		lcd.Wake() == nil &&
		lcd.Refresh() == nil
	check("commands_accepted", ok)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
