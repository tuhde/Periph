//go:build tinygo

// GC9A01 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Wiring: SDA=GP19 (SPI0 TX), SCL=GP18, CS=GP17, DC=GP20, RES=GP21, BL=GP22.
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
		Frequency: 10_000_000,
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

	if err := conn.SetBacklightPin(connection.NewGpioOutputPin(machine.GP22)); err != nil {
		fmt.Printf("FAIL backlight: %v\n", err)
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

	tft, err := display.NewGC9A01Full(conn, 0, true, true, true)
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	check("geometry_240x240", tft.Width() == 240 && tft.Height() == 240)
	check("rotation_keeps_size", tft.SetRotation(1) == nil && tft.Width() == 240 && tft.Height() == 240 && tft.SetRotation(0) == nil)
	check("color565", display.TFTColor565(255, 0, 0) == display.TFTRed)
	check("window_outside_rejected", tft.BeginPixels(0, 0, 241, 1) != nil)
	ok := tft.Fill(display.TFTBlue) == nil &&
		tft.FillRect(10, 10, 40, 30, display.TFTRed) == nil &&
		tft.DrawLine(0, 0, 239, 239, display.TFTWhite) == nil &&
		tft.DrawRect(20, 60, 50, 40, display.TFTGreen, false) == nil &&
		tft.Blit(5, 5, 4, 4, make([]byte, 32)) == nil &&
		tft.BeginPixels(100, 100, 8, 8) == nil &&
		tft.WritePixels(make([]byte, 128)) == nil &&
		tft.EndPixels() == nil &&
		tft.SetScrollArea(0, 0) == nil &&
		tft.Scroll(10) == nil &&
		tft.ScrollOff() == nil &&
		tft.SetPartialArea(0, 99) == nil &&
		tft.PartialOff() == nil &&
		tft.SetIdle(true) == nil &&
		tft.SetIdle(false) == nil &&
		tft.SetDotInversion(4) == nil &&
		tft.SetBrightness(255) == nil &&
		tft.SetPowerControl(19, 19, 34) == nil &&
		tft.Sleep() == nil &&
		tft.Wake() == nil &&
		tft.DisplayOff() == nil &&
		tft.DisplayOn() == nil
	check("commands_accepted", ok)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
