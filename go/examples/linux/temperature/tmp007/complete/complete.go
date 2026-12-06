//go:build linux && !tinygo

// TMP007 complete example — Linux host.
package main

import (
	"fmt"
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

func report(label string, v float32) { fmt.Printf("%s %.3f\n", label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x40"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x40) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	s, err := temperature.NewTMP007Full(conn) // Create TMP007 Full driver, (conn) → (*TMP007Full, error)
	must(err)                                 // checks DEVICE_ID == 0x0078

	id, err := s.DeviceID() // Read device ID, () → (uint16, error)
	must(err)
	printHex("device id", id)

	obj, err := s.ObjectTemperature() // Read object temperature, () → (float32 °C, error)
	must(err)                         // waits for the first conversion; TOBJ >> 2 x 0.03125
	die, err := s.DieTemperature()    // Read die temperature, () → (float32 °C, error)
	must(err)
	report("object", obj)
	report("die", die)
	ro, err := s.ObjectTemperatureRaw() // Read raw object count, () → (int16, error)
	must(err)
	rd, err := s.DieTemperatureRaw() // Read raw die count, () → (int16, error)
	must(err)
	println("raw", ro, rd)      // signed 14-bit counts, 0.03125 °C per LSB
	v, err := s.SensorVoltage() // Read thermopile voltage, () → (float32 V, error)
	must(err)
	report("voltage uV", v*1e6) // 156.25 nV per LSB
	valid, err := s.DataValid() // Read data validity, () → (bool, error)
	must(err)
	println("valid", valid)     // TOBJ bit 0 (nDV) = 0
	ready, err := s.DataReady() // Read conversion-ready flag, () → (bool, error)
	must(err)
	println("ready", ready)   // CRTF, cleared by the read
	st, err := s.ReadStatus() // Read STATUS, () → (uint16, error)
	must(err)
	printHex("status", st) // clears latched interrupt-mode flags

	must(s.SetConversionRate(1)) // Set conversion rate, (rate uint8) → error
	// 0..7; 1 = 2 averages, 0.51 s; restarts the conversion
	ct, err := s.ConversionTime() // Read conversion time, () → (float32 s, error)
	must(err)
	report("conversion time", ct)
	must(s.SetTransientCorrection(true)) // Set transient correction, (enable bool) → error
	// TC bit, enables the output filter

	must(s.SetObjectLimits(20, 40)) // Set object limits, (low, high float32) → error
	// 0.5 °C resolution, -256..+255.5 °C
	must(s.SetDieLimits(0, 60))        // Set die limits, (low, high float32) → error
	lo, hi, err := s.GetObjectLimits() // Read object limits, () → (low, high float32 °C, error)
	must(err)
	report("object low", lo)
	report("object high", hi)
	lo, hi, err = s.GetDieLimits() // Read die limits, () → (low, high float32 °C, error)
	must(err)
	report("die low", lo)
	report("die high", hi)
	must(s.SetAlertMode(false)) // Set alert mode, (comparator bool) → error
	// false = interrupt mode (flags latch until STATUS is read)

	co, err := s.GetCoefficients() // Read coefficients, () → (TMP007Coefficients, error)
	must(err)                      // S0, A1, A2, B0, B1, B2, C2, TC0, TC1
	report("A1 x1e6", co.A1*1e6)
	must(s.SetCoefficients(co))                              // Write all coefficients, (TMP007Coefficients) → error
	must(s.SetCoefficient(temperature.TMP007CoeffS0, co.S0)) // Write one coefficient, (which int, value float32) → error
	// volatile registers only, the store command is not supported

	must(s.EnableInterrupt(temperature.TMP007SourceConversionReady)) // Enable interrupt source, (source uint16) → error
	// sets the source bit in STATUS_MASK and ALRTEN
	must(s.OnInterrupt(func(status uint16) { printHex("ALERT status", status) })) // Subscribe to ALERT, (callback func(uint16)) → error
	// callback(status), falling edge or polling
	sleep(3000)
	p, err := s.PollInterrupt() // Poll STATUS, () → (uint16, error)
	must(err)
	printHex("poll", p)
	must(s.OffInterrupt())                                            // Unsubscribe, () → error
	must(s.DisableInterrupt(temperature.TMP007SourceConversionReady)) // Disable interrupt source, (source uint16) → error

	must(s.PowerDown()) // Power down, () → error
	// MOD = 0, registers keep their values
	must(s.PowerUp()) // Power up, () → error
	// MOD = 1, first result after one conversion time
	must(s.Reset()) // Reset, () → error
	// RST bit, restores the power-on registers, re-checks DEVICE_ID
}

func printHex(label string, v uint16) { fmt.Printf("%s 0x%04X\n", label, v) }
