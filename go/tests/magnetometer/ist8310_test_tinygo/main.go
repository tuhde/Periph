//go:build tinygo

// IST8310 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a IST8310 on I2C1 (GP4 = SDA,
// GP5 = SCL). Prints PASS/FAIL per check and ends with the
// standard ===DONE: ... === line.
package main

import (
	"fmt"
	"machine"
	"math"

	"github.com/tuhde/Periph/go/periph/chips/magnetometer"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}); err != nil {
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	conn := connection.NewI2CConnection(i2c, magnetometer.IST8310Address, nil, nil)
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
}
