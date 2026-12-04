//go:build tinygo

// IST8310 demo example — TinyGo / Raspberry Pi Pico W.
//
// Digital compass: identity and sensitivity, self-test, hard-iron calibration, 20 s of field
// strength and heading at 5 Hz, status flags (DRDY clears on reading ST2) and the DRDY interrupt.
package main

import (
	"fmt"
	"machine"
	"math"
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
	chk(chip.Init()) // Check WAI, set 16× averaging and normal pulse duration, () → error

	// --- Identity ---
	id, _ := chip.WhoAmI() // Device ID, () → (uint8 0x10, error)
	fmt.Printf("WAI 0x%02x\n", id)

	// --- Hard-iron calibration ---
	// Rotate the board slowly through all orientations for 10 s.
	fmt.Println("rotate the board for 10 s ...")
	ox, oy, oz, err := chip.Calibrate(10) // Min/max calibration, (seconds) → (x, y, z float64 µT, error)
	fmt.Printf("offset %.1f %.1f %.1f uT %v\n", ox, oy, oz, err)
	fmt.Println(chip.GetOffset()) // Hard-iron offset, () → (x, y, z float64 µT)

	// --- Digital compass: 5 Hz for 20 s ---
	for i := 0; i < 100; i++ {
		x, y, z, err := chip.ReadField() // Measure magnetic field, () → (x, y, z float64 µT, error)
		heading, herr := chip.Heading(0) // Compass heading, (declinationDeg) → (float64 degrees, error)
		if err == nil && herr == nil && i%5 == 0 {
			fmt.Printf("%6.1f uT  heading %5.1f deg\n", math.Sqrt(x*x+y*y+z*z), heading)
		}
		time.Sleep(200 * time.Millisecond)
	}

	// --- Averaging and noise at rest ---
	// Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
	for _, n := range []int{1, 4, 16} {
		chk(chip.SetAveraging(n, n)) // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → error
		lo, hi := int16(math.MaxInt16), int16(math.MinInt16)
		for i := 0; i < 20; i++ {
			if rx, _, _, err := chip.ReadRaw(); err == nil { // Raw counts, () → (x, y, z int16, error)
				if rx < lo {
					lo = rx
				}
				if rx > hi {
					hi = rx
				}
			}
		}
		fmt.Printf("%2dx averaging: X spread %d counts\n", n, int(hi)-int(lo))
	}

	// --- Status flags ---
	ready, _ := chip.DataReady()     // DRDY flag, () → (bool, error)
	overrun, _ := chip.DataOverrun() // Data-overrun flag, () → (bool, error)
	fmt.Printf("data ready %v overrun %v\n", ready, overrun)

	// --- Soft reset restores the defaults (16x averaging) ---
	chk(chip.SoftReset())   // Software reset, () → error
	chip.SetOffset(0, 0, 0) // Hard-iron offset, (x, y, z µT) → void
	fmt.Println(chip.ReadField())
	// ResetPin() pulses RSTN instead; it needs an OutputPin passed as rstPin.
}
