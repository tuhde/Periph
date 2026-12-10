//go:build linux && !tinygo

// LSM6DSL demo example — Linux host.
//
// Motion monitor: self-tests, ±4 g / ±500 dps at 416 Hz, pedometer, tap, free
// fall, orientation and a continuous FIFO; prints roll, pitch, gyro magnitude,
// temperature and steps every 100 ms for 60 s.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/imu"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x6A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x6A) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	chip, err := imu.NewLSM6DSLFull(conn) // Create LSM6DSL driver, (connection) → (*LSM6DSLFull, error)
	must(err)

	// --- Built-in self-tests ---
	// The self-tests need the board lying still; the driver is re-created
	// afterwards so the sensors return to their default configuration.
	accelOK, _, err := chip.SelfTestAccel() // Run accel self-test, () → (bool, [3]float32 m/s², error)
	must(err)
	fmt.Println("accel self-test:", passFail(accelOK))
	gyroOK, _, err := chip.SelfTestGyro() // Run gyro self-test, () → (bool, [3]float32 rad/s, error)
	must(err)
	fmt.Println("gyro self-test:", passFail(gyroOK))
	must(chip.Reset()) // Soft reset, () → error

	// --- Configure ±4 g / ±500 dps at 416 Hz ---
	// 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
	// bandwidth down and the timestamp counts in 6.4 ms steps.
	must(chip.ConfigureAccel(1, 6, false))             // Configure accelerometer, (fullScale, odr, lowPower) → error
	must(chip.ConfigureGyro(2, 6, false))              // Configure gyroscope, (fullScale, odr, lowPower) → error
	must(chip.ConfigureGyroFilters(true, 1, false, 0)) // Configure gyro filters, (lpf1, bandwidth, highPass, hpCutoff) → error
	must(chip.EnableTimestamp(true, false))            // Enable timestamp counter, (enabled, highResolution) → error

	// --- Motion events ---
	// Steps, single/double taps, free fall and orientation changes are all
	// read back through PollInterrupt; the latched flags clear on read.
	must(chip.ConfigurePedometer(16, false, 6, 6))                      // Configure pedometer, (threshold, use4g, debounceTime, debounceSteps) → error
	must(chip.EnablePedometer(true))                                    // Enable pedometer, (enabled) → error
	must(chip.ConfigureTap(1.0, 0x07, 1, 1, 3, true))                   // Configure tap, (thresholdG, axes, shock, quiet, duration, doubleTap) → error
	must(chip.ConfigureFreeFall(312, 3))                                // Configure free fall, (thresholdMg, duration) → error
	must(chip.ConfigureOrientation(80, false))                          // Configure orientation, (thresholdDeg, fourD) → error
	must(chip.ConfigureInterruptPins(false, false, true, false, false)) // Configure interrupt pads, (activeLow, openDrain, latched, pulsedDataReady, allOnInt1) → error

	// --- Stream into the FIFO ---
	// Continuous mode with a watermark of 60 words is drained once per second;
	// with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
	must(chip.ConfigureFifo(6, 4, 1, 1, 60, false, false)) // Configure FIFO, (mode, odr, gyroDecimation, accelDecimation, watermark, stopOnThreshold, temperature) → error
	time.Sleep(200 * time.Millisecond)

	lastFifo := time.Now()
	for iteration := 0; iteration < 600; iteration++ {
		xl, g, _, err := chip.DataReady() // Check for new data, () → (bool, bool, bool, error)
		must(err)
		if xl && g {
			accel, gyro, temp, err := chip.ReadAll() // Read one coherent sample, () → ([3]float32 m/s², [3]float32 rad/s, float32 °C, error)
			must(err)
			roll := math.Atan2(float64(accel[1]), float64(accel[2])) * 180 / math.Pi
			pitch := math.Atan2(-float64(accel[0]), math.Hypot(float64(accel[1]), float64(accel[2]))) * 180 / math.Pi
			gmag := math.Sqrt(float64(gyro[0]*gyro[0] + gyro[1]*gyro[1] + gyro[2]*gyro[2]))
			steps, err := chip.StepCount() // Read step count, () → (uint16, error)
			must(err)
			fmt.Printf("roll %.1f pitch %.1f |gyro| %.3f rad/s  %.1f C  steps %d\n", roll, pitch, gmag, temp, steps)
		}

		status, err := chip.PollInterrupt() // Poll interrupt status, () → (uint16, error)
		must(err)
		if status&(imu.LSM6DSLSourceSingleTap|imu.LSM6DSLSourceDoubleTap) != 0 {
			_, axes, _, err := chip.TapStatus() // Read tap event, () → (uint8, uint8, bool, error)
			must(err)
			kind := "single"
			if status&imu.LSM6DSLSourceDoubleTap != 0 {
				kind = "double"
			}
			fmt.Printf("TAP %s on axis mask %d\n", kind, axes)
		}
		if status&imu.LSM6DSLSourceFreeFall != 0 {
			fmt.Println("FREE FALL")
		}
		if status&imu.LSM6DSLSourceOrientation != 0 {
			o, err := chip.Orientation() // Read orientation source, () → (byte, error)
			must(err)
			fmt.Printf("orientation 0x%02X\n", o)
		}
		if time.Since(lastFifo) >= time.Second {
			lastFifo = time.Now()
			pattern, err := chip.FifoPattern() // Read FIFO pattern, () → (int, error)
			must(err)
			words, err := chip.FifoCount() // Read unread FIFO words, () → (int, error)
			must(err)
			data, err := chip.ReadFifo(-1) // Drain the FIFO, (words) → ([]byte, error)
			must(err)
			ts, err := chip.Timestamp() // Read timestamp counter, () → (uint32, error)
			must(err)
			fmt.Printf("FIFO: %d words (%d bytes), pattern %d, %d sets, t=%d\n", words, len(data), pattern, len(data)/12, ts)
		}
		time.Sleep(100 * time.Millisecond)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func passFail(ok bool) string {
	if ok {
		return "PASS"
	}
	return "FAIL"
}
