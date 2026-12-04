//go:build linux && !tinygo

// IST8310 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the IST8310 check sequence. Prints
// PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/magnetometer"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x0E"), 0, 8)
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

	chip, _ := magnetometer.NewIST8310Full(conn, nil)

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

	check("init", chip.Init() == nil)
	id, err := chip.WhoAmI()
	check("who_am_i", err == nil && id == 0x10)
	x, y, z, err := chip.ReadField()
	check("read_field", err == nil && math.Abs(x) < 1600 && math.Abs(y) < 1600 && math.Abs(z) < 2500)
	mag := math.Sqrt(x*x + y*y + z*z)
	check("field_magnitude", mag > 5 && mag < 200)
	_, _, _, err = chip.ReadRaw()
	check("read_raw", err == nil)
	h, err := chip.Heading(0)
	check("heading", err == nil && h >= 0 && h < 360)
	ready, err := chip.DataReady()
	check("data_ready_cleared", err == nil && !ready)
	dor, err := chip.DataOverrun()
	check("data_overrun", err == nil && !dor)
	check("averaging_1x", chip.SetAveraging(1, 1) == nil)
	check("averaging_invalid", chip.SetAveraging(3, 1) != nil)
	chip.SetOffset(1, 2, 3)
	ox, oy, oz := chip.GetOffset()
	check("offset", ox == 1 && oy == 2 && oz == 3)
	chip.SetOffset(0, 0, 0)
	check("soft_reset", chip.SoftReset() == nil)
	id, err = chip.WhoAmI()
	check("who_am_i_after_reset", err == nil && id == 0x10)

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
