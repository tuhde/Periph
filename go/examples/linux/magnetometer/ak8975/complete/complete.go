//go:build linux && !tinygo

// AK8975 complete example — Linux host.
//
// Calls every public method of the Full driver once.
package main

import (
	"fmt"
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x0C"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x0C) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := magnetometer.NewAK8975Full(conn) // Create AK8975 driver, (connection) → (*AK8975Full, error)
	chk(err)
	// Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
	chk(chip.Init()) // Check WIA, read the fuse-ROM sensitivity, () → error
	// The chip stays in power-down; every read starts a single measurement.

	fmt.Println(chip.WhoAmI())          // Device ID, () → (uint8, error)
	fmt.Println(chip.Info())            // AKM device information, () → (uint8, error)
	fmt.Println(chip.ReadSensitivity()) // Fuse-ROM sensitivity values, () → (asax, asay, asaz uint8)
	fmt.Println(chip.ReadField())       // Measure magnetic field, () → (x, y, z float64 µT, error)
	// Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); fails on HOFL / DERR / timeout.
	fmt.Println(chip.ReadRaw()) // Raw counts, () → (x, y, z int16, error)
	// Signed counts without the sensitivity adjustment.
	fmt.Println(chip.ReadStatus()) // Status flags, () → (drdy, hofl, derr bool, error)
	// Reading ST2 clears DRDY.
	fmt.Println(chip.Heading(2.5)) // Compass heading, (declinationDeg) → (float64 degrees 0–360, error)
	// Board flat: atan2(y, x) plus the declination.
	fmt.Println(chip.SelfTest()) // Self-test, () → (passed bool, x, y, z float64, error)
	// Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
	chip.SetOffset(1.0, -2.0, 0.5) // Hard-iron offset, (x, y, z µT) → void
	fmt.Println(chip.GetOffset())  // Hard-iron offset, () → (x, y, z float64 µT)
	chip.SetOffset(0, 0, 0)
	fmt.Println(chip.Calibrate(5)) // Min/max calibration, (seconds) → (x, y, z float64 µT, error)
	// Rotate the board while it runs; the offset is stored and subtracted by ReadField.
	fmt.Println(chip.PollInterrupt())                                                             // DRDY flag, () → (bool, error)
	chk(chip.OnInterrupt(func(x, y, z float64) { fmt.Printf("DRDY %.1f %.1f %.1f\n", x, y, z) })) // Subscribe to DRDY, (callback(x, y, z)) → error
	// Rising edge on the DRDY pin (connection IntPin), otherwise a 5 ms polling goroutine.
	time.Sleep(time.Second)
	chk(chip.OffInterrupt()) // Unsubscribe, () → error
	chk(chip.PowerDown())    // Power-down mode, () → error
	// chk(chip.DisableI2C(true)) // Disable I²C until power cycle, (confirm) → error
	// Irreversible without a power cycle.
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
