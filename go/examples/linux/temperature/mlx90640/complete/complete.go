//go:build linux && !tinygo

// MLX90640 complete example — Linux host.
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

const writeEEPROM = false // set true to program a new I2C address (limited EEPROM write cycles)

// stats returns the minimum, maximum and hotspot index of the valid pixels.
func stats(frame []float32) (lo, hi float32, hot int) {
	lo, hi = float32(math.Inf(1)), float32(math.Inf(-1))
	for i, t := range frame {
		if t != t {
			continue
		}
		if t < lo {
			lo = t
		}
		if t > hi {
			hi, hot = t, i
		}
	}
	return
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x33"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create I2C connection, (bus=1, addr=0x33, regBytes=2) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	s, err := temperature.NewMLX90640Full(conn) // Create MLX90640 Full driver, (conn) → (*MLX90640Full, error)
	must(err)                                   // waits 80 ms + one refresh period, reads 832 EEPROM words

	frame, err := s.ReadFrame() // Read frame, () → ([]float32 768 °C, error)
	must(err)                   // two subpages, NaN for failed pixels
	lo, hi, _ := stats(frame)
	report("frame min", lo)
	report("frame max", hi)
	amb, err := s.ReadAmbient() // Read ambient, () → (float32 °C, error)
	must(err)                   // Ta from a new subpage
	report("ambient", amb)
	sp, values, err := s.ReadSubpage() // Read subpage, () → (int, []float32, error)
	must(err)                          // only that subpage's chess pixels are valid
	show("subpage", uint64(sp))
	report("subpage pixel (0,0)", values[0])
	px, err := s.ReadPixel(12, 16) // Read pixel, (row, column) → (float32 °C, error)
	must(err)                      // from the latest frame
	report("pixel (12,16)", px)
	raw, err := s.ReadRaw() // Read raw RAM, () → ([]int16 832 words, error)
	must(err)               // 0x0400–0x073F
	show("raw VDDpix", uint64(uint16(raw[810])))
	ready, err := s.DataReady() // Read new_data, () → (bool, error)
	must(err)                   // status register bit 3
	if ready {
		show("data ready", 1)
	}
	must(s.ClearDataReady()) // Clear new_data, () → error

	must(s.SetRefreshRate(4)) // Set refresh rate, (hertz) → error
	//                           0.5–64 Hz per subpage
	hz, err := s.GetRefreshRate() // Read refresh rate, () → (float32 Hz, error)
	must(err)
	report("refresh rate", hz)
	must(s.SetResolution(19)) // Set ADC resolution, (bits) → error
	//                           16–19, corrected in the calculation
	bits, err := s.GetResolution() // Read ADC resolution, () → (int bits, error)
	must(err)
	show("resolution", uint64(bits))
	must(s.SetResolution(18))   // Set ADC resolution, (bits) → error
	must(s.SetChessMode(false)) // Set reading pattern, (chess) → error
	//                             interleaved: offset correction, lower accuracy
	must(s.SetChessMode(true))                            // Set reading pattern, (chess) → error
	must(s.SetSubpageMode(temperature.MLX90640Subpage0))  // Set subpage mode, (mode) → error
	must(s.SetSubpageMode(temperature.MLX90640Alternate)) // Set subpage mode, (mode) → error

	must(s.SetEmissivity(0.95)) // Set emissivity, (epsilon) → error
	//                             0.1–1.0, driver-side only
	report("emissivity", s.GetEmissivity())        // Read emissivity, () → float32
	s.SetReflectedTemperature(20)                  // Set reflected temperature, (celsius) → —
	s.SetReflectedTemperature(float32(math.NaN())) // Set reflected temperature, (celsius) → — NaN = Ta − 8 °C
	must(s.SetEmissivity(1.0))                     // Set emissivity, (epsilon) → error

	bad := s.BadPixels() // List bad pixels, () → []int
	//                      frame indices: failed (0x0000) or outlier
	show("bad pixels", uint64(len(bad)))
	s.CorrectBadPixels(true) // Enable bad-pixel correction, (on) → —
	//                          mean of the valid neighbours in ReadFrame
	_, err = s.ReadFrame() // Read frame, () → ([]float32 768 °C, error)
	must(err)
	s.CorrectBadPixels(false) // Enable bad-pixel correction, (on) → —

	must(s.StepMeasurement()) // Start step measurement, () → error
	//                           sets start_of_measurement in 0x8000

	control, err := s.ReadRegister(0x800D) // Read register, (addr) → (uint16, error)
	must(err)                              // control register 1
	show("control register 1", uint64(control))
	must(s.WriteRegister(0x800D, control)) // Write register, (addr, value) → error
	//                                        EEPROM region 0x2400–0x273F refused
	if writeEEPROM {
		must(s.SetI2CAddress(0x34, true)) // Program I2C address, (address, allowEEPROMWrite) → error
		//                                   erase + write 0x240F, active after power cycle
	}
}
