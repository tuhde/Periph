//go:build linux && !tinygo

// ITG3200 demo — Linux host.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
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

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func report3(label string, x, y, z float32) { fmt.Printf("%s %.3f %.3f %.3f\n", label, x, y, z) }
func report(label string, v float32)        { fmt.Printf("%s %.3f\n", label, v) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x68"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	g, err := gyroscope.NewITG3200Full(conn) // Create ITG3200 Full driver, (conn) → (*ITG3200Full, error)
	must(err)

	who, err := g.WhoAmI() // Read WHO_AM_I, () → (uint8, error)
	must(err)
	report("who_am_i", float32(who))
	println("Keep the board still: calibrating...")
	sleep(500)
	ox, oy, oz, err := g.Calibrate(100) // Calibrate, (samples int) → (x, y, z float32 °/s, error)
	must(err)
	report3("offset", ox, oy, oz)

	must(g.SetSampleRate(100)) // Set sample rate, (hz float32) → error
	println("Rotate the board about Z for 10 s")
	var heading float32
	for i := 0; i < 1000; i++ {
		_, _, z, err := g.ReadGyro() // Read angular rates, () → (x, y, z float32 °/s, error)
		must(err)
		heading += z * 0.01
		sleep(10)
	}
	report("heading_change_deg", heading)

	for _, bw := range []uint16{256, 42, 5} {
		must(g.SetDlpf(bw)) // Set low-pass bandwidth, (bandwidthHz uint16) → error
		sleep(50)
		var s [100]float32
		var sum float32
		for i := range s {
			_, _, z, err := g.ReadGyro()
			must(err)
			s[i] = z
			sum += z
			sleep(10)
		}
		mean := sum / 100
		var sq float32
		for _, v := range s {
			sq += (v - mean) * (v - mean)
		}
		sigma := float32(math.Sqrt(float64(sq / 100)))
		report(fmt.Sprint("noise_dps_", bw), sigma)
	}

	t, err := g.ReadTemperature() // Read temperature, () → (float32 °C, error)
	must(err)
	report("temperature", t)

	must(g.ConfigureInterrupt(false, false, true, true))      // Configure INT pin, (activeLow, openDrain, latch, anyReadClear bool) → error
	must(g.EnableInterrupt(gyroscope.ITG3200SourceDataReady)) // Enable source, (source uint8) → error
	ready := 0
	for i := 0; i < 100; i++ {
		st, err := g.PollInterrupt() // Read INT_STATUS, () → (uint8, error)
		must(err)
		if st&gyroscope.ITG3200SourceDataReady != 0 {
			ready++
		}
		sleep(10)
	}
	report("data_ready_flags_per_s", float32(ready))
	must(g.DisableInterrupt(gyroscope.ITG3200SourceDataReady)) // Disable source, (source uint8) → error

	must(g.Sleep()) // Enter sleep mode, () → error
	sleep(500)
	must(g.Wake())                         // Leave sleep mode, () → error
	must(g.SetStandby(true, false, false)) // Set axis standby, (x, y, z bool) → error
	sleep(500)
	must(g.SetStandby(false, false, false))
	must(g.Reset()) // Reset, () → error
}
