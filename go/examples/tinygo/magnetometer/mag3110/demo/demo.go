//go:build tinygo

// MAG3110 demo example — TinyGo / Raspberry Pi Pico W.
//
// Compass with hard-iron calibration: ID and die temperature, calibrateOffsets while the board is
// rotated, field magnitude and heading every 200 ms for 20 s, then Trigger from STANDBY and SensorReset.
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

	conn := connection.NewI2CConnection(i2c, magnetometer.MAG3110Address, nil, nil) // Create I2C connection, (i2c, addr=0x0E) → (*I2CConnection)

	chip, err := magnetometer.NewMAG3110Full(conn) // Create MAG3110 driver, (connection) → (*MAG3110Full, error)
	chk(err)
	chk(chip.Init()) // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → error

	// --- Identity and die temperature ---
	id, err := chip.WhoAmI() // Device ID, () → (uint8 0xC4, error)
	chk(err)
	temp, err := chip.ReadTemperature() // Die temperature, () → (float64 °C, error)
	chk(err)
	fmt.Printf("WHO_AM_I 0x%02X  die temperature %.0f C\n", id, temp)

	// --- Hard-iron calibration ---
	// Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
	fmt.Println("rotate the board for 10 s ...")
	ox, oy, oz, err := chip.CalibrateOffsets(800) // Hard-iron calibration, (samples) → (x, y, z int counts, error)
	chk(err)
	fmt.Printf("stored offsets %d %d %d counts\n", ox, oy, oz)

	// --- Compass: every 200 ms for 20 s ---
	// The Earth's field is 25–65 µT depending on the location.
	for i := 0; i < 100; i++ {
		x, y, z, err := chip.ReadField() // Read magnetic field, () → (x, y, z float64 µT, error)
		if err != nil {
			fmt.Println("read failed:", err)
			continue
		}
		heading, _ := chip.Heading() // Compass heading, () → (float64 degrees 0–360, error)
		fmt.Printf("%6.1f uT  heading %5.1f deg\n", math.Sqrt(x*x+y*y+z*z), heading)
		time.Sleep(200 * time.Millisecond)
	}

	// --- Triggered measurement from STANDBY ---
	// The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
	chk(chip.Standby())               // STANDBY, () → error
	tx, ty, tz, err := chip.Trigger() // Triggered measurement, () → (x, y, z float64 µT, error)
	chk(err)
	fmt.Printf("triggered %.1f %.1f %.1f uT\n", tx, ty, tz)
	chk(chip.Active()) // ACTIVE, () → error

	// --- Magnetic sensor reset ---
	// Restores operation after a field above ±1000 µT (e.g. a magnet held close).
	chk(chip.SensorReset()) // Magnetic sensor reset, () → error
	fmt.Println(chip.ReadField())
}
