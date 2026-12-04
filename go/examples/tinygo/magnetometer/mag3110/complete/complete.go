//go:build tinygo

// MAG3110 complete example — TinyGo / Raspberry Pi Pico W.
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

	conn := connection.NewI2CConnection(i2c, magnetometer.MAG3110Address, nil, nil) // Create I2C connection, (i2c, addr=0x0E) → (*I2CConnection)

	chip, err := magnetometer.NewMAG3110Full(conn) // Create MAG3110 driver, (connection) → (*MAG3110Full, error)
	chk(err)
	// The FXMS3110CD variant answers at 0x0F; the same driver works there.
	chk(chip.Init()) // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → error
	// Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).

	fmt.Println(chip.WhoAmI())    // Device ID, () → (uint8 0xC4, error)
	fmt.Println(chip.ReadField()) // Read magnetic field, () → (x, y, z float64 µT, error)
	// Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
	fmt.Println(chip.ReadRaw()) // Raw counts, () → (x, y, z int16, error)
	// Signed 16-bit counts; ±10000 counts = ±1000 µT.
	fmt.Println(chip.Heading()) // Compass heading, () → (float64 degrees 0–360, error)
	// atan2(y, x); the board must be level (no tilt compensation).
	fmt.Println(chip.ReadTemperature()) // Die temperature, () → (float64 °C, error)
	// 1 °C/LSB with an untrimmed offset.
	fmt.Println(chip.ReadStatus())    // DR_STATUS, () → (uint8, error)
	fmt.Println(chip.PollInterrupt()) // ZYXDR flag, () → (bool, error)
	chk(chip.SetRate(10, 32))         // Data rate, (odrHz, oversampling: 16/32/64/128) → error
	// Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
	fmt.Println(chip.GetRate()) // Data rate, () → (odrHz float64, oversampling int, error)
	chk(chip.SetRate(80, 16))
	chk(chip.SetFastRead(true)) // Fast read, (on bool) → error
	// Only the MSB registers are read: 256 counts (25.6 µT) resolution.
	fmt.Println(chip.ReadRaw())
	chk(chip.SetFastRead(false))
	chk(chip.SetOffsets(100, -200, 50)) // User offsets, (x, y, z counts ±10000) → error
	fmt.Println(chip.GetOffsets())      // User offsets, () → (x, y, z int counts, error)
	chk(chip.SetOffsets(0, 0, 0))
	chk(chip.SetRawMode(true)) // Raw mode, (raw bool) → error
	// RAW = 1 ignores the user offsets (the factory calibration stays applied).
	chk(chip.SetRawMode(false))
	fmt.Println(chip.CalibrateOffsets(200)) // Hard-iron calibration, (samples) → (x, y, z int counts, error)
	// Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
	chk(chip.Standby())         // STANDBY, () → error
	fmt.Println(chip.Trigger()) // Triggered measurement, () → (x, y, z float64 µT, error)
	// One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
	chk(chip.Active())      // ACTIVE, () → error
	chk(chip.SensorReset()) // Magnetic sensor reset, () → error
	// Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
	chk(chip.OnInterrupt(func(x, y, z float64) { fmt.Println("INT1", x, y, z) })) // Data-ready callback, (callback) → error
	// Uses the connection's IntPin on INT1 when present, otherwise polls at the ODR period.
	time.Sleep(100 * time.Millisecond)
	chk(chip.OffInterrupt()) // Stop callbacks, () → error
}
