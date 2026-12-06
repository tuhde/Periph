//go:build linux && !tinygo

// FXAS21002C complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x20"), 0, 8)
	must(err)
	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x20) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	gyro, err := gyroscope.NewFXAS21002CFull(conn) // Create FXAS21002C driver, (connection) → (*FXAS21002CFull, error)
	must(err)

	must(gyro.Configure(200, 500, 0, false)) // Configure, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange) → error
	// sets ODR=200 Hz, full scale=±500 dps, LPF widest, FS_DOUBLE off

	must(gyro.SetHighPass(true, 1)) // Set high-pass filter, (enable, cutoff 0-3) → error
	// enables the HPF with cutoff code 1

	must(gyro.SetFifo(gyroscope.FXAS21002CFifoCircular, 16)) // Configure FIFO, (mode, watermark 0-32) → error
	// circular buffer with a watermark flag at 16 samples

	must(gyro.SetRateThreshold(100, gyroscope.FXAS21002CAxisX|gyroscope.FXAS21002CAxisY|gyroscope.FXAS21002CAxisZ, 5, true, false)) // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow) → error
	// flags |rate| above 100 dps on any axis for 5 samples, latched

	must(gyro.SetInterruptPin(false, false)) // Set INT pin electrical mode, (activeHigh, openDrain) → error
	// INT pins active-low push-pull

	must(gyro.EnableInterrupt(gyroscope.FXAS21002CSourceRateThreshold, 1)) // Enable interrupt source, (source, pin 1/2) → error
	// routes the rate-threshold event to INT1

	must(gyro.SetWrapToOne(false)) // Set auto-increment wrap, (enable) → error
	// register pointer wraps to STATUS after OUT_Z_LSB

	who, err := gyro.WhoAmI() // Read WHO_AM_I, () → (uint8, error)
	must(err)
	fmt.Printf("WHO_AM_I: 0x%02X\n", who) // returns 0xD7
	temp, err := gyro.Temperature()       // Read temperature, () → (int8, error) °C
	must(err)
	fmt.Println("temperature:", temp, "degC")
	status, err := gyro.ReadStatus() // Read DR_STATUS, () → (uint8, error)
	must(err)
	fmt.Printf("status: 0x%02X\n", status)

	for {
		ready, err := gyro.DataReady() // Check data ready, () → (bool, error)
		must(err)
		if ready {
			x, y, z, err := gyro.Gyro() // Read angular rate, () → (float32, float32, float32, error) rad/s
			must(err)
			dx, dy, dz, err := gyro.GyroDps() // Read angular rate, () → (float32, float32, float32, error) deg/s
			must(err)
			rx, ry, rz, err := gyro.GyroRaw() // Read raw counts, () → (int16, int16, int16, error)
			must(err)
			fmt.Printf("rad/s=(%.3f,%.3f,%.3f) dps=(%.1f,%.1f,%.1f) raw=(%d,%d,%d)\n", x, y, z, dx, dy, dz, rx, ry, rz)
			n, err := gyro.FifoCount() // Read FIFO sample count, () → (uint8, error)
			must(err)
			if n >= 16 {
				samples, err := gyro.ReadFifo() // Drain the FIFO, () → ([][3]float32, error) rad/s
				must(err)
				fmt.Println("FIFO:", len(samples), "samples")
			}
			flags, err := gyro.PollInterrupt() // Read interrupt sources, () → (uint8, error)
			must(err)
			if flags&gyroscope.FXAS21002CSourceRateThreshold != 0 {
				rt, err := gyro.ReadRateThreshold() // Read RT_SRC (clears latch), () → (uint8, error)
				must(err)
				fmt.Printf("rate threshold: 0x%02X\n", rt)
			}
		}
		time.Sleep(5 * time.Millisecond)
	}
}
