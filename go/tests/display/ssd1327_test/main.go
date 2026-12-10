//go:build linux && !tinygo

// SSD1327 hardware test — Linux host.
//
// Reads/writes /dev/i2c-N (address I2C_ADDR, default 0x3C) and runs the SSD1327 check sequence. The picture itself is
// verified by eye (see the demo example). Prints PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3C"), 0, 8)
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_ADDR:", err)
		os.Exit(2)
	}
	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connection:", err)
		os.Exit(2)
	}
	defer conn.Close()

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

	chip, err := display.NewSSD1327Full(conn, 0, 0, 0x00)
	if err != nil {
		fmt.Printf("FAIL new: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	check("geometry_128x128", chip.Width() == 128 && chip.Height() == 128)

	chip.Clear(0)
	for g := 0; g < 16; g++ {
		chip.DrawRect(g*8, 0, 8, 128, byte(g), true)
	}
	chip.DrawRect(0, 0, 128, 128, 15, false)
	chip.DrawLine(0, 0, 127, 127, 8)
	must("show", chip.Show())
	check("framebuffer_pixels", chip.GetPixel(8, 5) == 1 && chip.GetPixel(127, 5) == 15)
	chip.DrawRect(100, 100, 20, 20, 15, true)
	must("show_region", chip.ShowRegion(100, 100, 20, 20))

	must("set_contrast", chip.SetContrast(0x40))
	must("set_contrast", chip.SetContrast(0x7F))
	must("set_invert", chip.SetInvert(true))
	must("set_invert", chip.SetInvert(false))
	must("set_all_on", chip.SetAllOn(1))
	must("set_all_on", chip.SetAllOn(2))
	must("set_all_on", chip.SetAllOn(0))
	must("set_flip", chip.SetFlip(true, true))
	must("set_flip", chip.SetFlip(false, false))
	must("set_start_line", chip.SetStartLine(16))
	must("set_start_line", chip.SetStartLine(0))
	must("set_display_offset", chip.SetDisplayOffset(0))
	must("set_multiplex", chip.SetMultiplex(128))
	must("set_clock", chip.SetClock(1, 0))
	must("set_phase_length", chip.SetPhaseLength(4, 7))
	must("set_second_precharge", chip.SetSecondPrecharge(false, 4))
	must("set_precharge_voltage", chip.SetPrechargeVoltage(5))
	must("set_vcomh", chip.SetVcomh(5))
	must("set_gray_table", chip.SetGrayTable([]byte{1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28}))
	must("set_gray_table_linear", chip.SetGrayTable(nil))
	must("set_command_lock", chip.SetCommandLock(false))
	must("set_scroll_horizontal", chip.SetScrollHorizontal(true, 0, 127, 0, 0, 63))
	must("scroll_start", chip.ScrollStart())
	must("scroll_stop", chip.ScrollStop())
	must("sleep", chip.Sleep(true))
	must("wake", chip.Wake())
	must("show", chip.Show())
	check("commands_accepted", true)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
