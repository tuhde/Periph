//go:build linux && !tinygo

// IL0376F hardware test — Linux host (Raspberry Pi).
//
// Needs a panel: Show waits for the real refresh (tens of seconds). Wire DIN/CLK/CS to SPI0,
// DC = GPIO25, RST = GPIO17, BUSY_N = GPIO24 (same as the examples).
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

	// Placeholder waveform: all zero does not drive the panel. Replace it with the module vendor's
	// 120-byte LUT set (eight 15-byte tables for commands 0x20..0x27).
	waveform := make([]byte, 120)
	epd, err := display.NewIL0376FFull(conn, waveform, 200, 300, 30*time.Second)
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	epd.Clear(display.IL0376FWhite)
	epd.SetPixel(1, 1, display.IL0376FBlack)
	check("pixel_black_readback", epd.GetPixel(1, 1) == display.IL0376FBlack)
	epd.SetPixel(3, 1, display.IL0376FWhite)
	check("pixel_white_readback", epd.GetPixel(3, 1) == display.IL0376FWhite)
	epd.DrawRect(0, 0, 200, 300, display.IL0376FBlack, false)
	epd.DrawLine(0, 0, 199, 299, display.IL0376FBlack)
	check("drawing_accepted", epd.GetPixel(0, 0) == display.IL0376FBlack)
	// show waits for the real refresh (tens of seconds).
	check("show_completes", epd.Show() == nil)
	check("sleep_accepted", epd.Sleep() == nil)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
