//go:build linux && !tinygo

// IL91874 hardware test — Linux host (Raspberry Pi).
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

	epd, err := display.NewIL91874Full(conn, 320, 300, 30*time.Second)
	check("init_valid", err == nil)
	if err != nil {
		fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
		return
	}
	epd.Clear(display.IL91874White)
	epd.SetPixel(1, 1, display.IL91874Black)
	check("pixel_black_readback", epd.GetPixel(1, 1) == display.IL91874Black)
	epd.SetPixel(3, 1, display.IL91874White)
	check("pixel_white_readback", epd.GetPixel(3, 1) == display.IL91874White)
	epd.DrawRect(0, 0, 320, 300, display.IL91874Black, false)
	epd.DrawLine(0, 0, 319, 299, display.IL91874Black)
	check("drawing_accepted", epd.GetPixel(0, 0) == display.IL91874Black)
	// show waits for the real refresh (tens of seconds).
	check("show_completes", epd.Show() == nil)
	check("sleep_accepted", epd.Sleep() == nil)
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
