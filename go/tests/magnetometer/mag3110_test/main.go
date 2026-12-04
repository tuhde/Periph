//go:build linux && !tinygo

// MAG3110 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the MAG3110 check sequence. Prints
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

	chip, _ := magnetometer.NewMAG3110Full(conn)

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
	check("who_am_i", err == nil && id == 0xC4)
	x, y, z, err := chip.ReadField()
	check("read_field", err == nil && math.Abs(x) <= 1000 && math.Abs(y) <= 1000 && math.Abs(z) <= 1000)
	mag := math.Sqrt(x*x + y*y + z*z)
	check("field_magnitude", mag > 5 && mag < 200)
	_, _, _, err = chip.ReadRaw()
	check("read_raw", err == nil)
	h, err := chip.Heading()
	check("heading", err == nil && h >= 0 && h < 360)
	tc, err := chip.ReadTemperature()
	check("temperature", err == nil && tc >= -40 && tc <= 125)
	check("set_rate", chip.SetRate(10, 32) == nil)
	odr, osr, err := chip.GetRate()
	check("get_rate", err == nil && math.Abs(odr-10) < 0.01 && osr == 32)
	_, _, _, err = chip.ReadField()
	check("rate_read", err == nil)
	check("rate_invalid", chip.SetRate(10, 48) != nil)
	check("rate_80", chip.SetRate(80, 16) == nil)
	check("set_offsets", chip.SetOffsets(100, -200, 300) == nil)
	ox, oy, oz, err := chip.GetOffsets()
	check("get_offsets", err == nil && ox == 100 && oy == -200 && oz == 300)
	_ = chip.SetOffsets(0, 0, 0)
	check("raw_mode", chip.SetRawMode(true) == nil)
	_, _, _, err = chip.ReadField()
	check("raw_read", err == nil)
	_ = chip.SetRawMode(false)
	check("fast_read", chip.SetFastRead(true) == nil)
	fx, fy, fz, err := chip.ReadRaw()
	check("fast_read_raw", err == nil && fx%256 == 0 && fy%256 == 0 && fz%256 == 0)
	_ = chip.SetFastRead(false)
	_, _, _, err = chip.Trigger()
	st, serr := chip.ReadStatus()
	check("trigger", err == nil && serr == nil && st&0x08 == 0)
	check("active", chip.Active() == nil)
	check("sensor_reset", chip.SensorReset() == nil)
	_, err = chip.PollInterrupt()
	check("poll_interrupt", err == nil)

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
