//go:build linux && !tinygo

// SSD1675A hardware test — Linux host (Raspberry Pi).
//
// Needs a panel: Show waits for the real refresh (several seconds). Wire DIN/CLK/CS to SPI0,
// DC = GPIO25, RST = GPIO17, BUSY = GPIO24 (same as the examples).
package main

import (
	"fmt"
	"os"
	"time"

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
	busy, err := connection.NewGpioInputPin(24)
	must(err)
	conn, err := connection.NewDisplayConnectionHardwareSPI(0, 0, 4_000_000, dc, res, busy, connection.WireModeSimplex)
	must(err)
	defer conn.Close()
	conn.SetResetTiming(10*time.Millisecond, 10*time.Millisecond)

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

	epd, err := display.NewSSD1675AFull(conn, 160, 296, 30*time.Second)
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	epd.Clear(display.SSD1675AWhite)
	epd.SetPixel(1, 1, display.SSD1675ABlack)
	check("pixel_black_readback", epd.GetPixel(1, 1) == display.SSD1675ABlack)
	epd.SetPixel(3, 1, display.SSD1675ARed)
	check("pixel_red_readback", epd.GetPixel(3, 1) == display.SSD1675ARed)
	epd.DrawRect(0, 0, 160, 296, display.SSD1675ABlack, false)
	epd.DrawLine(0, 0, 159, 295, display.SSD1675ABlack)
	check("drawing_accepted", epd.GetPixel(0, 0) == display.SSD1675ABlack)
	// show waits for the real refresh (several seconds).
	check("show_completes", epd.Show() == nil)
	check("show_region_completes", epd.ShowRegion(8, 8, 32, 32) == nil)
	check("sleep_accepted", epd.Sleep(true) == nil)
	check("wake_completes", epd.Wake() == nil && epd.Sleep(true) == nil)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
