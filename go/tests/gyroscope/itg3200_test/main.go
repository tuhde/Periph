//go:build linux && !tinygo

// ITG3200 hardware test — Linux host.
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
	small := func(x, y, z, lim float32) bool {
		return x > -lim && x < lim && y > -lim && y < lim && z > -lim && z < lim
	}
	sleep(100)

	who, err := g.WhoAmI()
	must(err)
	check("who_am_i", who&0x7E == 0x68)
	x, y, z, err := g.ReadGyro()
	must(err)
	check("rates_at_rest_plausible", small(x, y, z, 50))
	rx, _, _, err := g.ReadRaw()
	must(err)
	check("raw_plausible", rx > -800 && rx < 800)
	t, err := g.ReadTemperature()
	must(err)
	check("temperature_plausible", t >= -40 && t <= 125)
	t2, _, _, _, err := g.ReadAll()
	must(err)
	check("read_all", t2 > t-5 && t2 < t+5)

	check("default_sample_rate", g.GetSampleRate() == 1000)
	must(g.SetSampleRate(100))
	check("set_sample_rate", g.GetSampleRate() == 100)
	must(g.SetDlpf(42))
	check("set_dlpf_keeps_rate", g.GetSampleRate() > 99 && g.GetSampleRate() < 101)
	must(g.SetDlpf(256))
	must(g.SetSampleRate(1000))

	check("clock_source", g.SetClockSource(0) == nil && g.SetClockSource(1) == nil)
	check("clock_source_invalid", g.SetClockSource(6) != nil)
	must(g.SetStandby(false, false, true))
	must(g.SetStandby(false, false, false))
	must(g.Sleep())
	must(g.Wake())
	sleep(50)
	check("standby_sleep_wake", true)

	ox, oy, oz, err := g.Calibrate(20)
	must(err)
	check("calibrate_offset_small", small(ox, oy, oz, 20))
	x, y, z, err = g.ReadGyro()
	must(err)
	check("calibrated_rate_near_zero", small(x, y, z, 5))
	g.SetOffset(0, 0, 0)
	ox, oy, oz = g.GetOffset()
	check("offset_cleared", ox == 0 && oy == 0 && oz == 0)

	must(g.ConfigureInterrupt(false, false, true, true))
	must(g.EnableInterrupt(gyroscope.ITG3200SourceDataReady))
	sleep(50)
	st, err := g.PollInterrupt()
	must(err)
	check("data_ready_flag", st&gyroscope.ITG3200SourceDataReady != 0)
	must(g.DisableInterrupt(gyroscope.ITG3200SourceDataReady))

	must(g.Reset())
	check("reset_restores_defaults", g.GetSampleRate() == 1000)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed != 0 {
		os.Exit(1)
	}
}
