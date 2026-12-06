//go:build linux && !tinygo

// ITG3200 complete example — Linux host.
package main

import (
	"fmt"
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

	g, err := gyroscope.NewITG3200Full(conn) // Create ITG3200 Full driver, (conn) → (*ITG3200Full, error); writes the defaults
	must(err)

	who, err := g.WhoAmI() // Read WHO_AM_I, () → (uint8, error); 0x68 at AD0 = 0
	must(err)
	report("who_am_i", float32(who))
	x, y, z, err := g.ReadGyro() // Read angular rates, () → (x, y, z float32 °/s, error)
	must(err)
	report3("rates", x, y, z)
	rx, ry, rz, err := g.ReadRaw() // Read raw counts, () → (x, y, z int16, error)
	must(err)
	report3("raw", float32(rx), float32(ry), float32(rz))
	t, err := g.ReadTemperature() // Read temperature, () → (float32 °C, error); 35 + (raw + 13200) / 280
	must(err)
	report("temperature", t)
	t, x, y, z, err = g.ReadAll() // Read all, () → (°C, x, y, z, error); one 8-byte burst
	must(err)

	must(g.SetSampleRate(100))               // Set sample rate, (hz float32) → error; SMPLRT_DIV
	report("sample_rate", g.GetSampleRate()) // Read sample rate, () → float32 Hz
	must(g.SetDlpf(42))                      // Set low-pass bandwidth, (bandwidthHz uint16) → error; keeps the output rate
	must(g.SetClockSource(1))                // Set clock source, (source uint8) → error; 1 = PLL on the X gyro

	must(g.SetStandby(false, false, true)) // Set axis standby, (x, y, z bool) → error
	must(g.SetStandby(false, false, false))
	must(g.Sleep()) // Enter sleep mode, () → error
	must(g.Wake())  // Leave sleep mode, () → error
	sleep(50)

	ox, oy, oz, err := g.Calibrate(100) // Calibrate, (samples int) → (x, y, z float32 °/s, error); keep still
	must(err)
	report3("offset", ox, oy, oz)
	g.SetOffset(0, 0, 0)       // Set offset, (x, y, z float32 °/s)
	ox, oy, oz = g.GetOffset() // Read offset, () → (x, y, z float32 °/s)

	must(g.ConfigureInterrupt(false, false, true, true))      // Configure INT pin, (activeLow, openDrain, latch, anyReadClear bool) → error
	must(g.EnableInterrupt(gyroscope.ITG3200SourceDataReady)) // Enable source, (source uint8) → error
	st, err := g.PollInterrupt()                              // Read INT_STATUS, () → (uint8, error); clears the flags
	must(err)
	report("status", float32(st))
	must(g.DisableInterrupt(gyroscope.ITG3200SourceDataReady)) // Disable source, (source uint8) → error

	must(g.OnInterrupt(func(status uint8) { report("data_ready", float32(status)) })) // Subscribe, (callback func(uint8)) → error
	sleep(1000)
	must(g.OffInterrupt()) // Unsubscribe, () → error

	must(g.Reset()) // Reset, () → error; waits 50 ms and re-applies the defaults
}
