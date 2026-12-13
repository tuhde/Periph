//go:build linux && !tinygo

// ST7789 hardware test — Linux host (Raspberry Pi).
//
// The picture itself is verified by eye (see the demo example). Wire DIN/CLK/CS to SPI0,
// DC = GPIO25, RES = GPIO17, BL = GPIO24 (same as the examples).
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
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 32_000_000, dc, res, nil, connection.WireModeSimplex)
	must(err)
	defer conn.Close()
	bl, err := connection.NewGpioOutputPin(24)
	must(err)
	must(conn.SetBacklightPin(bl))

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

	tft, err := display.NewST7789Full(conn, 240, 320, -1, -1, 0, true, false)
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	check("geometry_240x320", tft.Width() == 240 && tft.Height() == 320)
	check("rotation_swaps_size", tft.SetRotation(1) == nil && tft.Width() == 320 && tft.Height() == 240 && tft.SetRotation(0) == nil)
	check("color565", display.TFTColor565(255, 0, 0) == display.TFTRed)
	check("window_outside_rejected", tft.BeginPixels(0, 0, 241, 1) != nil)
	ok := tft.Fill(display.TFTBlue) == nil &&
		tft.FillRect(10, 10, 40, 30, display.TFTRed) == nil &&
		tft.DrawLine(0, 0, 239, 319, display.TFTWhite) == nil &&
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
		tft.SetGammaCurve(1) == nil &&
		tft.SetBrightness(255) == nil &&
		tft.SetFrameRate(15, false) == nil &&
		tft.Sleep() == nil &&
		tft.Wake() == nil &&
		tft.DisplayOff() == nil &&
		tft.DisplayOn() == nil
	check("commands_accepted", ok)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
