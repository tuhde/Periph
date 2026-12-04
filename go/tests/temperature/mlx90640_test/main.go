//go:build linux && !tinygo

// MLX90640 hardware test — Linux host.
package main

import (
	"fmt"
	"math"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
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

func report(label string, v float32) { fmt.Printf("%s %.2f\n", label, v) }

func show(label string, v uint64) { fmt.Printf("%s 0x%X\n", label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x33"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create I2C connection, (bus=1, addr=0x33, regBytes=2) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	m, err := temperature.NewMLX90640Minimal(conn)
	must(err)
	s, err := temperature.NewMLX90640Full(conn)
	must(err)
	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			println("PASS", label)
			passed++
		} else {
			println("FAIL", label)
			failed++
		}
	}
	plausible := func(v []float32) bool {
		for _, t := range v {
			if t == t && (t < -40 || t > 300) {
				return false
			}
		}
		return true
	}
	countValid := func(v []float32) int {
		n := 0
		for _, t := range v {
			if t == t {
				n++
			}
		}
		return n
	}

	frame, err := m.ReadFrame()
	check("frame", err == nil && len(frame) == 768 && plausible(frame) && countValid(frame) >= 760)
	amb, err := m.ReadAmbient()
	check("ambient", err == nil && amb > -40 && amb < 85)

	control, err := s.ReadRegister(0x800D)
	check("control_chess", err == nil && control&0x1000 != 0)
	sp1, v1, err1 := s.ReadSubpage()
	sp2, _, err2 := s.ReadSubpage()
	check("subpages_alternate", err1 == nil && err2 == nil && sp1 != sp2)
	n := countValid(v1)
	check("subpage_half_valid", n >= 380 && n <= 384)
	px, err := s.ReadPixel(12, 16)
	check("read_pixel", err == nil && px > -40 && px < 300)
	_, err = s.ReadPixel(0, 32)
	check("read_pixel_range", err == temperature.ErrMLX90640Argument)
	raw, err := s.ReadRaw()
	check("read_raw", err == nil && len(raw) == 832 && raw[778] != 0)

	must(s.ClearDataReady())
	ready, _ := s.DataReady()
	check("data_ready_cleared", !ready)
	sleep(1200)
	ready, _ = s.DataReady()
	check("data_ready_set", ready)

	must(s.SetRefreshRate(4))
	hz, _ := s.GetRefreshRate()
	check("refresh_rate", hz == 4)
	check("refresh_rate_invalid", s.SetRefreshRate(3) == temperature.ErrMLX90640Argument)
	must(s.SetResolution(19))
	bits, _ := s.GetResolution()
	check("resolution", bits == 19)
	frame, err = s.ReadFrame()
	check("frame_19bit", err == nil && plausible(frame))
	must(s.SetResolution(18))
	must(s.SetSubpageMode(temperature.MLX90640Subpage1))
	c, _ := s.ReadRegister(0x800D)
	check("subpage_mode_reg", c&0x0079 == 0x0019)
	must(s.ClearDataReady())
	sleep(600)
	spA, _, _ := s.ReadSubpage()
	spB, _, _ := s.ReadSubpage()
	check("subpage_repeat", spA == 1 && spB == 1)
	must(s.SetSubpageMode(temperature.MLX90640Alternate))
	must(s.SetChessMode(false))
	c, _ = s.ReadRegister(0x800D)
	check("interleaved", c&0x1000 == 0)
	must(s.SetChessMode(true))

	check("emissivity_set", s.SetEmissivity(0.95) == nil && s.GetEmissivity() > 0.949 && s.GetEmissivity() < 0.951)
	check("emissivity_range", s.SetEmissivity(0) == temperature.ErrMLX90640Argument)
	must(s.SetEmissivity(1.0))
	s.SetReflectedTemperature(20)
	frame, err = s.ReadFrame()
	check("reflected_frame", err == nil && plausible(frame))
	s.SetReflectedTemperature(float32(math.NaN()))

	check("bad_pixels_few", len(s.BadPixels()) <= 8)
	s.CorrectBadPixels(true)
	frame, err = s.ReadFrame()
	check("corrected_frame_valid", err == nil && countValid(frame) == 768)
	s.CorrectBadPixels(false)

	check("i2c_address_guard", s.SetI2CAddress(0x34, false) == temperature.ErrMLX90640EEPROMGuard)
	check("write_register_eeprom", s.WriteRegister(0x240C, 0x1901) == temperature.ErrMLX90640Protected)
	must(s.WriteRegister(0x800D, control))
	c, _ = s.ReadRegister(0x800D)
	check("write_register", c == control)

	println("===DONE:", passed, "passed,", failed, "failed===")
}
