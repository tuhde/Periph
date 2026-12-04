//go:build linux && !tinygo

// MLX90640 demo example — Linux host.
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
	must(err)

	// --- Camera setup: 4 Hz per subpage, defaults otherwise ---
	must(s.SetRefreshRate(4))    // Set refresh rate, (hertz) → error
	hz, _ := s.GetRefreshRate()  // Read refresh rate, () → (float32 Hz, error)
	bits, _ := s.GetResolution() // Read ADC resolution, () → (int bits, error)
	report("refresh Hz", hz)
	show("resolution bits", uint64(bits))
	for _, p := range s.BadPixels() { // List bad pixels, () → []int
		show("bad pixel", uint64(p))
	}
	s.CorrectBadPixels(true) // Enable bad-pixel correction, (on) → —

	// --- Thermal camera: one frame per second for 20 s ---
	for i := 0; i < 20; i++ {
		start := time.Now()
		frame, err := s.ReadFrame() // Read frame, () → ([]float32 768 °C, error)
		must(err)
		lo, hi, hot := stats(frame)
		span := hi - lo
		if span <= 0 {
			span = 1
		}
		for r := 0; r < 24; r++ {
			line := make([]byte, 32)
			for c := 0; c < 32; c++ {
				t := frame[r*32+c]
				if t != t {
					line[c] = '?'
					continue
				}
				b := int((t - lo) / span * 8)
				if b > 7 {
					b = 7
				}
				line[c] = " .:-=+*#"[b]
			}
			println(string(line))
		}
		report("min", lo)
		report("max", hi)
		show("hotspot row", uint64(hot/32))
		show("hotspot column", uint64(hot%32))
		amb, err := s.ReadAmbient() // Read ambient, () → (float32 °C, error)
		must(err)
		report("ambient", amb)
		if d := time.Second - time.Since(start); d > 0 {
			time.Sleep(d)
		}
	}

	// --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
	centre, _ := s.ReadPixel(12, 16)               // Read pixel, (row, column) → (float32 °C, error)
	must(s.SetEmissivity(0.95))                    // Set emissivity, (epsilon) → error
	s.SetReflectedTemperature(float32(math.NaN())) // Set reflected temperature, (celsius) → — NaN = Ta − 8 °C
	_, err = s.ReadFrame()                         // Read frame, () → ([]float32 768 °C, error)
	must(err)
	hotter, _ := s.ReadPixel(12, 16) // Read pixel, (row, column) → (float32 °C, error)
	report("centre eps 1.0", centre)
	report("emissivity", s.GetEmissivity()) // Read emissivity, () → float32
	report("centre eps 0.95", hotter)
	must(s.SetEmissivity(1.0)) // Set emissivity, (epsilon) → error

	// --- 16-bit resolution and subpage 0 only ---
	must(s.SetResolution(16))                            // Set ADC resolution, (bits) → error
	must(s.SetSubpageMode(temperature.MLX90640Subpage0)) // Set subpage mode, (mode) → error
	must(s.ClearDataReady())                             // Clear new_data, () → error
	for {
		ready, err := s.DataReady() // Read new_data, () → (bool, error)
		must(err)
		if ready {
			break
		}
		sleep(10)
	}
	sp, values, err := s.ReadSubpage() // Read subpage, () → (int, []float32, error)
	must(err)
	show("subpage", uint64(sp))
	report("16-bit centre", values[12*32+16])
	raw, err := s.ReadRaw() // Read raw RAM, () → ([]int16 832 words, error)
	must(err)
	show("raw Ta_PTAT", uint64(uint16(raw[800])))

	// --- Step mode trigger and raw register access ---
	must(s.StepMeasurement())           // Start step measurement, () → error
	status, _ := s.ReadRegister(0x8000) // Read register, (addr) → (uint16, error)
	show("status", uint64(status))

	// --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
	must(s.SetChessMode(true))                            // Set reading pattern, (chess) → error
	must(s.SetSubpageMode(temperature.MLX90640Alternate)) // Set subpage mode, (mode) → error
	must(s.SetResolution(18))                             // Set ADC resolution, (bits) → error
	control, _ := s.ReadRegister(0x800D)                  // Read register, (addr) → (uint16, error)
	must(s.WriteRegister(0x800D, control&^0x0380|2<<7))   // Write register, (addr, value) → error
	hz, _ = s.GetRefreshRate()                            // Read refresh rate, () → (float32 Hz, error)
	report("restored Hz", hz)

	// --- Skipped: writes the EEPROM (about 10 write cycles) ---
	// must(s.SetI2CAddress(0x34, true)) // Program I2C address, (address, allowEEPROMWrite) → error
}
