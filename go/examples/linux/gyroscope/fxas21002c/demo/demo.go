//go:build linux && !tinygo

// FXAS21002C demo example — Linux host.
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

	// --- Configure for a yaw integrator at 200 Hz, ±500 dps ---
	// 200 Hz gives a 5 ms integration step; ±500 dps leaves headroom for brisk
	// hand rotation; LPF code 0 keeps the widest bandwidth.
	must(gyro.Configure(200, 500, 0, false)) // Configure, (odr Hz, fullScale dps, bandwidth 0-2, doubleRange) → error

	// --- Calibrate the zero-rate offset (keep the device still) ---
	// Averaging 200 samples (1 s) gives the per-axis bias to subtract later.
	fmt.Println("Calibrating, keep the device stationary...")
	var sx, sy, sz float32
	for i := 0; i < 200; i++ {
		for {
			ready, err := gyro.DataReady() // Check data ready, () → (bool, error)
			must(err)
			if ready {
				break
			}
			time.Sleep(time.Millisecond)
		}
		x, y, z, err := gyro.Gyro() // Read angular rate, () → (float32, float32, float32, error) rad/s
		must(err)
		sx += x
		sy += y
		sz += z
	}
	offX, offY, offZ := sx/200, sy/200, sz/200
	fmt.Printf("offsets: x=%.5f y=%.5f z=%.5f rad/s\n", offX, offY, offZ)

	// --- Integrate yaw for 10 s, flag shakes ---
	// Accumulate the offset-corrected z rate over the measured step time and
	// print the angle once per second. A vector magnitude above 3 rad/s prints SHAKE.
	start := time.Now()
	last := start
	nextPrint := time.Second
	var yaw float32
	for time.Since(start) < 10*time.Second {
		ready, err := gyro.DataReady()
		must(err)
		if !ready {
			time.Sleep(time.Millisecond)
			continue
		}
		x, y, z, err := gyro.Gyro()
		must(err)
		now := time.Now()
		yaw += (z - offZ) * float32(now.Sub(last).Seconds())
		last = now
		if x*x+y*y+z*z > 9 {
			fmt.Println("SHAKE")
		}
		if now.Sub(start) >= nextPrint {
			fmt.Printf("yaw = %.3f rad\n", yaw)
			nextPrint += time.Second
		}
	}

	// --- Rate-threshold events ---
	// Trigger at 100 dps on all axes with a 5-sample debounce and report the
	// events through PollInterrupt for 5 s.
	must(gyro.SetRateThreshold(100, gyroscope.FXAS21002CAxisX|gyroscope.FXAS21002CAxisY|gyroscope.FXAS21002CAxisZ, 5, true, false)) // Set rate threshold, (thresholdDps, axes, count, latch, clearOnBelow) → error
	must(gyro.EnableInterrupt(gyroscope.FXAS21002CSourceRateThreshold, 1))                                                          // Enable interrupt source, (source, pin 1/2) → error
	until := time.Now().Add(5 * time.Second)
	for time.Now().Before(until) {
		flags, err := gyro.PollInterrupt() // Read interrupt sources, () → (uint8, error)
		must(err)
		if flags&gyroscope.FXAS21002CSourceRateThreshold != 0 {
			rt, err := gyro.ReadRateThreshold() // Read RT_SRC (clears latch), () → (uint8, error)
			must(err)
			fmt.Printf("rate threshold event: RT_SRC=0x%02X\n", rt)
		}
		time.Sleep(50 * time.Millisecond)
	}
	must(gyro.DisableInterrupt(gyroscope.FXAS21002CSourceRateThreshold)) // Disable interrupt source, (source) → error

	// --- Temperature and self-test ---
	// The temperature sensor is 1 degC/LSB; the self-test needs a stationary device.
	temp, err := gyro.Temperature() // Read temperature, () → (int8, error) °C
	must(err)
	fmt.Println("temperature:", temp, "degC")
	dx, dy, dz, err := gyro.SelfTest() // Run self-test, () → (int, int, int, error) count deltas
	must(err)
	fmt.Printf("self-test deltas: x=%d y=%d z=%d\n", dx, dy, dz)

	// --- Drain the FIFO in circular mode ---
	// Let the FIFO fill for 100 ms, then read everything it holds.
	must(gyro.SetFifo(gyroscope.FXAS21002CFifoCircular, 0)) // Configure FIFO, (mode, watermark 0-32) → error
	time.Sleep(100 * time.Millisecond)
	n, err := gyro.FifoCount() // Read FIFO sample count, () → (uint8, error)
	must(err)
	fmt.Println("FIFO holds", n, "samples")
	samples, err := gyro.ReadFifo() // Drain the FIFO, () → ([][3]float32, error) rad/s
	must(err)
	fmt.Println("drained", len(samples), "samples")
	must(gyro.SetFifo(gyroscope.FXAS21002CFifoOff, 0))
}
