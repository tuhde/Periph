//go:build linux && !tinygo

// LSM6DSL complete example — Linux host.
//
// Calls every method of the Full driver once.
package main

import (
	"fmt"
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

	ax, ay, az, err := chip.Accel() // Read 3-axis acceleration, () → (float32, float32, float32 m/s², error)
	must(err)
	gx, gy, gz, err := chip.Gyro() // Read 3-axis angular rate, () → (float32, float32, float32 rad/s, error)
	must(err)
	rax, ray, raz, err := chip.AccelRaw() // Read raw acceleration counts, () → (int16, int16, int16, error)
	must(err)
	rgx, rgy, rgz, err := chip.GyroRaw() // Read raw angular-rate counts, () → (int16, int16, int16, error)
	must(err)
	accel, gyro, temp, err := chip.ReadAll() // Read all in one burst, () → ([3]float32 m/s², [3]float32 rad/s, float32 °C, error)
	must(err)
	t, err := chip.Temperature() // Read die temperature, () → (float32 °C, error)
	must(err)
	xlReady, gReady, tReady, err := chip.DataReady() // Read new-data flags, () → (bool, bool, bool, error)
	must(err)

	must(chip.ConfigureAccel(1, 6, false))                                // Configure accelerometer, (fullScale, odr, lowPower) → error
	must(chip.ConfigureGyro(2, 6, false))                                 // Configure gyroscope, (fullScale, odr, lowPower) → error
	must(chip.ConfigureAccelFilters(true, false, false, 0, false, false)) // Configure accel filters, (lpf1OdrDiv4, analogBw400Hz, lpf2, cutoff, highPass, lowNoise) → error
	must(chip.ConfigureGyroFilters(true, 1, false, 0))                    // Configure gyro filters, (lpf1, bandwidth, highPass, hpCutoff) → error
	must(chip.SetGyroSleep(false))                                        // Set gyro sleep mode, (enabled) → error

	must(chip.EnableTimestamp(true, false)) // Enable timestamp counter, (enabled, highResolution) → error
	ts, err := chip.Timestamp()             // Read timestamp counter, () → (uint32, error)
	must(err)
	must(chip.ResetTimestamp())              // Reset timestamp counter, () → error
	must(chip.SetAccelOffset(0.0, 0.0, 0.0)) // Set accel user offsets, (x, y, z m/s²) → error

	must(chip.ConfigureFifo(6, 4, 1, 1, 60, false, false)) // Configure FIFO, (mode, odr, gyroDecimation, accelDecimation, watermark, stopOnThreshold, temperature) → error
	time.Sleep(200 * time.Millisecond)
	fifoStatus, err := chip.FifoStatus() // Read FIFO status flags, () → (byte, error)
	must(err)
	fifoWords, err := chip.FifoCount() // Read unread FIFO words, () → (int, error)
	must(err)
	pattern, err := chip.FifoPattern() // Read FIFO pattern, () → (int, error)
	must(err)
	data, err := chip.ReadFifo(-1) // Drain the FIFO, (words) → ([]byte, error)
	must(err)
	must(chip.ResetFifo()) // Empty the FIFO, () → error

	must(chip.ConfigureWakeUp(0.5, 0, true))          // Configure wake-up, (thresholdG, duration, slopeFilter) → error
	must(chip.ConfigureFreeFall(312, 3))              // Configure free fall, (thresholdMg, duration) → error
	must(chip.ConfigureTap(1.0, 0x07, 1, 1, 3, true)) // Configure tap, (thresholdG, axes, shock, quiet, duration, doubleTap) → error
	taps, tapAxes, negative, err := chip.TapStatus()  // Read tap event, () → (uint8, uint8, bool, error)
	must(err)
	must(chip.ConfigureOrientation(80, false)) // Configure orientation, (thresholdDeg, fourD) → error
	orient, err := chip.Orientation()          // Read orientation source, () → (byte, error)
	must(err)
	must(chip.ConfigureInactivity(1, 2))   // Configure inactivity, (mode, sleepDuration) → error
	must(chip.EnableBasicInterrupts(true)) // Enable basic interrupts, (enabled) → error

	must(chip.ConfigurePedometer(16, false, 6, 6)) // Configure pedometer, (threshold, use4g, debounceTime, debounceSteps) → error
	must(chip.EnablePedometer(true))               // Enable pedometer, (enabled) → error
	steps, err := chip.StepCount()                 // Read step count, () → (uint16, error)
	must(err)
	must(chip.ResetStepCount())              // Reset step counter, () → error
	must(chip.EnableTilt(true))              // Enable tilt detection, (enabled) → error
	must(chip.ConfigureSignificantMotion(6)) // Configure significant motion, (threshold) → error
	must(chip.EnableSignificantMotion(true)) // Enable significant motion, (enabled) → error

	must(chip.ConfigureInterruptPins(false, false, true, false, false)) // Configure interrupt pads, (activeLow, openDrain, latched, pulsedDataReady, allOnInt1) → error
	must(chip.EnableInterrupt(imu.LSM6DSLSourceWakeUp, 1))              // Route a source to a pin, (source, pin) → error
	status, err := chip.PollInterrupt()                                 // Poll interrupt status, () → (uint16, error)
	must(err)
	must(chip.DisableInterrupt(imu.LSM6DSLSourceWakeUp, 1))                        // Remove a source from a pin, (source, pin) → error
	must(chip.OnInterrupt(func(s uint16) { fmt.Printf("interrupt 0x%04X\n", s) })) // Subscribe to interrupts, (callback) → error
	time.Sleep(100 * time.Millisecond)
	must(chip.OffInterrupt()) // Unsubscribe from interrupts, () → error

	accelOK, accelSelf, err := chip.SelfTestAccel() // Run accel self-test, () → (bool, [3]float32 m/s², error)
	must(err)
	gyroOK, gyroSelf, err := chip.SelfTestGyro() // Run gyro self-test, () → (bool, [3]float32 rad/s, error)
	must(err)
	must(chip.Reset()) // Soft reset, () → error

	fmt.Println(ax, ay, az, gx, gy, gz, rax, ray, raz, rgx, rgy, rgz, accel, gyro, temp, t, xlReady, gReady, tReady)
	fmt.Println(ts, fifoStatus, fifoWords, pattern, len(data), taps, tapAxes, negative, orient, steps, status)
	fmt.Println(accelOK, accelSelf, gyroOK, gyroSelf)
	fmt.Println("Complete example done")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
