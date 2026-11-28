//go:build linux && !tinygo

// BQ32000 demo example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
	"github.com/tuhde/Periph/go/periph/connection"
)

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.BQ32000Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewBQ32000Full(conn) // Create BQ32000 Full driver, (conn) → (*BQ32000Full, error)
	must(err)
	supercap := len(os.Args) > 1 && os.Args[1] == "--supercap"

	show := func() {
		year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
		must(err)
		fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d\n", year, month, day, hour, minute, second)
	}

	// --- Is the stored time valid? ---
	// OF is always set after the very first power-up and after any oscillator
	// dropout. Then the oscillator is force-started (STOP 1 → 0) and the clock
	// seeded; SetDatetime also clears OF.
	failed, err := clock.OscillatorFailed() // Query oscillator-fail flag, () → (bool, error)
	must(err)
	fmt.Println("oscillator_failed:", failed)
	if failed {
		must(clock.StopOscillator())  // Stop the oscillator, () → error
		must(clock.StartOscillator()) // Start the oscillator, () → error
		t := time.Now()
		must(clock.SetDatetime(t.Year(), int(t.Month()), t.Day(), int(t.Weekday()), // Set clock/calendar, (year, month, day, weekday 0=Sun, hour, minute, second) → error
			t.Hour(), t.Minute(), t.Second()))
		fmt.Println("clock seeded from host time")
	}

	// --- Watch it tick ---
	for i := 0; i < 10; i++ {
		show()
		time.Sleep(1 * time.Second)
	}

	// --- Trim the crystal ---
	// +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm = +12.21 ppm).
	// Verify the direction with a frequency counter on the 1 Hz output.
	must(clock.SetCalibration(12.2))   // Set calibration, (ppm −126.5…+63.5) → error
	ppm, err := clock.GetCalibration() // Read calibration, () → (float64 ppm, error)
	must(err)
	fmt.Printf("calibration: %.2f ppm\n", ppm)

	// --- 1 Hz calibration signal on IRQ for 5 s ---
	// Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz
	// output includes the ppm adjustment; 512 Hz would not.
	must(clock.SetCalibrationOutput(rtc.BQ32000Calibration1Hz)) // Output test signal on IRQ, (Off|512Hz|1Hz) → error
	time.Sleep(5 * time.Second)
	must(clock.SetCalibrationOutput(rtc.BQ32000CalibrationOff)) // Turn the test signal off, (Off) → error

	// --- Optional: charge a supercap ---
	if supercap {
		must(clock.EnableTrickleCharge(false)) // Enable trickle charger, (fetBypass bool) → error
		fmt.Println("trickle charger enabled (supercap)")
	}

	// --- Backup switchover ---
	// Manual step: disconnect VCC for a few seconds while VBACK (coin cell or
	// supercap) stays connected, then reconnect it. The clock keeps running;
	// wait > 1 s after VCC returns before trusting the registers.
	fmt.Println("disconnect VCC briefly now, then reconnect it ...")
	time.Sleep(16100 * time.Millisecond)
	show()
}
