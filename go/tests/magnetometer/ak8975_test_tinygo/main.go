//go:build tinygo

// AK8975 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a AK8975 on I2C1 (GP4 = SDA,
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
	conn := connection.NewI2CConnection(i2c, 0x0C, nil, nil)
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
}
