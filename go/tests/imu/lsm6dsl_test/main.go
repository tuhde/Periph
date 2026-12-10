//go:build linux && !tinygo

// LSM6DSL hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the LSM6DSL check sequence. Prints
// PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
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

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x6A"), 0, 8)
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_ADDR:", err)
		os.Exit(2)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connection:", err)
		os.Exit(2)
	}
	defer conn.Close()

	chip, err := imu.NewLSM6DSLFull(conn)
	if err != nil {
		fmt.Fprintln(os.Stderr, "new:", err)
		os.Exit(2)
	}

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Println("PASS", label)
			passed++
		} else {
			fmt.Println("FAIL", label)
			failed++
		}
	}

	ax, ay, az, err := chip.Accel()
	check("accel_no_error", err == nil)
	gmag := math.Sqrt(float64(ax*ax + ay*ay + az*az))
	check("gravity_magnitude", err == nil && gmag > 7 && gmag < 12.6)

	gx, gy, gz, err := chip.Gyro()
	check("gyro_no_error", err == nil)
	check("gyro_plausible", err == nil && math.Abs(float64(gx)) < 10 && math.Abs(float64(gy)) < 10 && math.Abs(float64(gz)) < 10)

	_, _, tc, err := chip.ReadAll()
	check("read_all_temperature_range", err == nil && tc > -40 && tc < 85)
	t, err := chip.Temperature()
	check("temperature_matches", err == nil && math.Abs(float64(t-tc)) < 5)

	rax, ray, raz, err := chip.AccelRaw()
	rawMag := math.Sqrt(float64(rax)*float64(rax) + float64(ray)*float64(ray) + float64(raz)*float64(raz))
	check("accel_raw_gravity", err == nil && rawMag > 8000 && rawMag < 24000)
	_, _, _, err = chip.GyroRaw()
	check("gyro_raw_no_error", err == nil)
	_, _, _, err = chip.DataReady()
	check("data_ready_callable", err == nil)

	check("enable_timestamp", chip.EnableTimestamp(true, false) == nil)
	ts1, err := chip.Timestamp()
	time.Sleep(200 * time.Millisecond)
	ts2, err2 := chip.Timestamp()
	check("timestamp_advances", err == nil && err2 == nil && ts1 != ts2)

	check("configure_accel", chip.ConfigureAccel(1, 5, false) == nil)
	check("configure_gyro", chip.ConfigureGyro(2, 5, false) == nil)
	time.Sleep(200 * time.Millisecond)
	bx, by, bz, err := chip.Accel()
	bmag := math.Sqrt(float64(bx*bx + by*by + bz*bz))
	check("accel_after_reconfig", err == nil && bmag > 7 && bmag < 12.6)
	check("restore_accel", chip.ConfigureAccel(0, 4, false) == nil)
	check("restore_gyro", chip.ConfigureGyro(1, 4, false) == nil)
	check("configure_filters", chip.ConfigureGyroFilters(true, 1, false, 0) == nil && chip.ConfigureAccelFilters(false, false, false, 0, false, false) == nil)
	time.Sleep(200 * time.Millisecond)

	check("configure_fifo", chip.ConfigureFifo(6, 4, 1, 1, 30, false, false) == nil)
	time.Sleep(300 * time.Millisecond)
	count, err := chip.FifoCount()
	check("fifo_count_positive", err == nil && count > 0)
	data, err := chip.ReadFifo(-1)
	check("read_fifo_whole_words", err == nil && len(data) > 0 && len(data)%2 == 0)
	check("reset_fifo", chip.ResetFifo() == nil)
	check("fifo_bypass", chip.ConfigureFifo(0, 4, 1, 1, 0, false, false) == nil)

	check("configure_wake_up", chip.ConfigureWakeUp(0.5, 0, true) == nil)
	check("configure_free_fall", chip.ConfigureFreeFall(312, 3) == nil)
	check("configure_tap", chip.ConfigureTap(1.0, 0x07, 1, 1, 3, true) == nil)
	check("configure_orientation", chip.ConfigureOrientation(80, false) == nil)
	_, err = chip.Orientation()
	check("orientation_callable", err == nil)
	check("enable_pedometer", chip.EnablePedometer(true) == nil)
	_, err = chip.StepCount()
	check("step_count_callable", err == nil)
	check("reset_step_count", chip.ResetStepCount() == nil)
	check("enable_pedometer_off", chip.EnablePedometer(false) == nil)
	check("enable_basic_interrupts_off", chip.EnableBasicInterrupts(false) == nil)
	time.Sleep(100 * time.Millisecond)

	status, err := chip.PollInterrupt()
	check("poll_interrupt_callable", err == nil && status <= 0xFFFF)

	accelOK, _, err := chip.SelfTestAccel()
	check("self_test_accel", err == nil && accelOK)
	gyroOK, _, err := chip.SelfTestGyro()
	check("self_test_gyro", err == nil && gyroOK)
	check("reset", chip.Reset() == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed != 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
