//go:build linux && !tinygo

// AK8975 demo example — Linux host.
//
// Digital compass: identity and sensitivity, self-test, hard-iron calibration, 20 s of field
// strength and heading at 5 Hz, status flags (DRDY clears on reading ST2) and the DRDY interrupt.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x0C"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x0C) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := magnetometer.NewAK8975Full(conn) // Create AK8975 driver, (connection) → (*AK8975Full, error)
	chk(err)
	chk(chip.Init()) // Check WIA, read the fuse-ROM sensitivity, () → error

	// --- Identity ---
	id, _ := chip.WhoAmI()                     // Device ID, () → (uint8, error)
	info, _ := chip.Info()                     // AKM device information, () → (uint8, error)
	asax, asay, asaz := chip.ReadSensitivity() // Fuse-ROM sensitivity values, () → (asax, asay, asaz uint8)
	fmt.Printf("WIA 0x%02x  INFO 0x%02x  ASA %d %d %d\n", id, info, asax, asay, asaz)

	// --- Self-test ---
	// The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
	passed, sx, sy, sz, err := chip.SelfTest() // Self-test, () → (passed bool, x, y, z float64, error)
	fmt.Printf("self-test passed=%v (%.0f %.0f %.0f) %v\n", passed, sx, sy, sz, err)

	// --- Hard-iron calibration ---
	// Rotate the board slowly in all directions for 10 s.
	fmt.Println("rotate the board for 10 s ...")
	ox, oy, oz, err := chip.Calibrate(10) // Min/max calibration, (seconds) → (x, y, z float64 µT, error)
	fmt.Printf("offset %.1f %.1f %.1f uT %v\n", ox, oy, oz, err)

	// --- Digital compass: 5 Hz for 20 s ---
	for i := 0; i < 100; i++ {
		x, y, z, err := chip.ReadField() // Measure magnetic field, () → (x, y, z float64 µT, error)
		heading, herr := chip.Heading(0) // Compass heading, (declinationDeg) → (float64 degrees, error)
		if err == nil && herr == nil && i%5 == 0 {
			fmt.Printf("%6.1f uT  heading %5.1f deg\n", math.Sqrt(x*x+y*y+z*z), heading)
		}
		time.Sleep(200 * time.Millisecond)
	}

	// --- Status flags: DRDY clears when ST2 is read ---
	chip.ReadField()
	fmt.Println(chip.ReadStatus()) // Status flags, () → (drdy, hofl, derr bool, error)
	fmt.Println("after reading ST2:")
	fmt.Println(chip.ReadStatus())

	// --- DRDY interrupt (pin if wired, else polled every 5 ms) ---
	fmt.Println(chip.PollInterrupt())                                                                 // DRDY flag, () → (bool, error)
	chk(chip.OnInterrupt(func(x, y, z float64) { fmt.Printf("DRDY  %.1f %.1f %.1f uT\n", x, y, z) })) // Subscribe to DRDY, (callback(x, y, z)) → error
	time.Sleep(time.Second)
	chk(chip.OffInterrupt())      // Unsubscribe, () → error
	chip.SetOffset(0, 0, 0)       // Hard-iron offset, (x, y, z µT) → void
	fmt.Println(chip.GetOffset()) // Hard-iron offset, () → (x, y, z float64 µT)
	chk(chip.PowerDown())         // Power-down mode, () → error
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
