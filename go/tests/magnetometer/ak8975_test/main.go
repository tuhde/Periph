//go:build linux && !tinygo

// AK8975 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the AK8975 check sequence. Prints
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x0C"), 0, 8)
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

	chip, _ := magnetometer.NewAK8975Full(conn)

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
	check("who_am_i", err == nil && id == 0x48)
	a, b, c := chip.ReadSensitivity()
	check("sensitivity", a > 0 && b > 0 && c > 0)
	x, y, z, err := chip.ReadField()
	check("read_field", err == nil && math.Abs(x) < 1300 && math.Abs(y) < 1300 && math.Abs(z) < 1300)
	mag := math.Sqrt(x*x + y*y + z*z)
	check("field_magnitude", mag > 5 && mag < 200)
	rx, _, _, err := chip.ReadRaw()
	check("read_raw", err == nil && rx >= -4096 && rx <= 4095)
	h, err := chip.Heading(0)
	check("heading", err == nil && h >= 0 && h < 360)
	passed2, _, _, _, err := chip.SelfTest()
	check("self_test", err == nil && passed2)
	chip.SetOffset(1, 2, 3)
	ox, oy, oz := chip.GetOffset()
	check("offset", ox == 1 && oy == 2 && oz == 3)
	chip.SetOffset(0, 0, 0)
	chip.ReadStatus()
	drdy, _, _, err := chip.ReadStatus()
	check("status_cleared", err == nil && !drdy)
	check("power_down", chip.PowerDown() == nil)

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
