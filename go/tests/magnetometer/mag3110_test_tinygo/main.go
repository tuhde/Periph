//go:build tinygo

// MAG3110 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a MAG3110 on I2C1 (GP4 = SDA,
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
	conn := connection.NewI2CConnection(i2c, magnetometer.MAG3110Address, nil, nil)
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
}
