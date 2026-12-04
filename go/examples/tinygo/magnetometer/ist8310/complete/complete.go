//go:build tinygo

// IST8310 complete example — TinyGo / Raspberry Pi Pico W.
//
// Calls every public method of the Full driver once.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/magnetometer"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

var _ = fmt.Sprint
var _ = time.Second

func main() {
	i2c := machine.I2C1
	chk(i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}))

	conn := connection.NewI2CConnection(i2c, magnetometer.IST8310Address, nil, nil) // Create I2C connection, (i2c, addr=0x0E) → (*I2CConnection)

	chip, err := magnetometer.NewIST8310Full(conn, nil) // Create IST8310 driver, (connection, rstPin=nil) → (*IST8310Full, error)
	chk(err)
	// Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
	chk(chip.Init()) // Check WAI, set 16× averaging and normal pulse duration, () → error

	fmt.Println(chip.WhoAmI())    // Device ID, () → (uint8 0x10, error)
	fmt.Println(chip.ReadField()) // Measure magnetic field, () → (x, y, z float64 µT, error)
	// Single measurement (CNTL1 = 0x01), waits for DRDY (≤ 50 ms); fails on a timeout.
	fmt.Println(chip.ReadRaw()) // Raw counts, () → (x, y, z int16, error)
	// Signed 16-bit counts, 3.3 LSB/µT.
	fmt.Println(chip.Heading(2.5)) // Compass heading, (declinationDeg) → (float64 degrees 0–360, error)
	// Sensor plane level: atan2(y, x) plus the declination.
	fmt.Println(chip.DataReady())   // DRDY flag, () → (bool, error)
	fmt.Println(chip.DataOverrun()) // Data-overrun flag, () → (bool, error)
	chk(chip.SetAveraging(4, 4))    // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → error
	// More samples lower the noise at the cost of a longer measurement.
	chip.SetOffset(1.0, -2.0, 0.5) // Hard-iron offset, (x, y, z µT) → void
	fmt.Println(chip.GetOffset())  // Hard-iron offset, () → (x, y, z float64 µT)
	chip.SetOffset(0, 0, 0)
	fmt.Println(chip.Calibrate(5)) // Min/max calibration, (seconds) → (x, y, z float64 µT, error)
	// Rotate the board while it runs; the offset is stored and subtracted by ReadField.
	chk(chip.SoftReset()) // Software reset, () → error
	// CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
	// chk(chip.ResetPin()) // Pulse RSTN, () → error
	// Needs an OutputPin on RSTN passed as rstPin to NewIST8310Full.
}
