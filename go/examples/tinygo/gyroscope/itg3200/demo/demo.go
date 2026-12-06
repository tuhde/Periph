//go:build tinygo

// ITG3200 demo — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"
	"math"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

// TinyGo's println has no float formatting: values are printed in milli-units.
func report3(label string, x, y, z float32) {
	println(label, "(milli)", int32(x*1000), int32(y*1000), int32(z*1000))
}
func report(label string, v float32) { println(label, "(milli)", int32(v*1000)) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, gyroscope.ITG3200I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x68) → *I2CConnection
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
		println("noise (milli deg/s) at", bw, "Hz:", int32(sigma*1000))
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
