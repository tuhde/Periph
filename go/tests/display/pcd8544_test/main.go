//go:build linux && !tinygo

// PCD8544 hardware test — Linux host (Raspberry Pi).
//
// The picture itself is verified by eye (see the demo example). Wire DIN/CLK/CE to SPI0,
// DC = GPIO25, RST = GPIO17 (same as the examples).
package main

import (
	"fmt"
	"os"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		fmt.Printf("FAIL setup: %v\n===DONE: 0 passed, 1 failed===\n", err)
		os.Exit(1)
	}
}

func main() {
	dc, err := connection.NewGpioOutputPin(25)
	must(err)
	res, err := connection.NewGpioOutputPin(17)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, nil, connection.WireModeSimplex)
	must(err)
	defer conn.Close()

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

	lcd, err := display.NewPCD8544Full(conn, display.DefaultPCD8544Config())
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	lcd.DrawRect(0, 0, 84, 48, true, false)
	check("framebuffer_readback", lcd.GetPixel(0, 0) && !lcd.GetPixel(5, 5))
	check("contrast_range_rejected", lcd.SetContrast(91) != nil)
	check("bias_range_rejected", lcd.SetBias(8) != nil)
	lcd.DrawLine(0, 0, 83, 47, true)
	ok := lcd.Show() == nil &&
		lcd.ShowPage(0) == nil &&
		lcd.SetContrast(70) == nil &&
		lcd.SetContrast(60) == nil &&
		lcd.SetBias(4) == nil &&
		lcd.SetBias(3) == nil &&
		lcd.SetTempCoefficient(2) == nil &&
		lcd.SetTempCoefficient(0) == nil &&
		lcd.SetInvert(true) == nil &&
		lcd.SetInvert(false) == nil &&
		lcd.SetAllOn(true) == nil &&
		lcd.SetAllOn(false) == nil &&
		lcd.SetDisplay(false) == nil &&
		lcd.SetDisplay(true) == nil &&
		lcd.Sleep() == nil &&
		lcd.Wake() == nil &&
		lcd.Refresh() == nil
	check("commands_accepted", ok)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
