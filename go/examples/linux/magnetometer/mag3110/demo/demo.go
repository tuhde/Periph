//go:build linux && !tinygo

// MAG3110 demo example — Linux host.
//
// Compass with hard-iron calibration: ID and die temperature, calibrateOffsets while the board is
// rotated, field magnitude and heading every 200 ms for 20 s, then Trigger from STANDBY and SensorReset.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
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
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	chk(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x0E"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x0E) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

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

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
