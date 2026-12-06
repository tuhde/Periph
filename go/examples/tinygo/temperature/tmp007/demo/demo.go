//go:build tinygo

// TMP007 demo example — TinyGo (Raspberry Pi Pico W).
package main

import (
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

// report prints a value in milli-units (TinyGo's println has no float formatting).
func report(label string, v float32) { println(label, "(milli)", int32(v*1000)) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 400 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, temperature.TMP007I2CAddress, nil, nil) // Create I2C connection, (i2c, addr=0x40) → *I2CConnection
	defer conn.Close()

	s, err := temperature.NewTMP007Full(conn) // Create TMP007 Full driver, (conn) → (*TMP007Full, error)
	must(err)

	// --- Four averages (1.01 s), transient correction on ---
	must(s.SetConversionRate(2))         // Set conversion rate, (rate uint8) → error
	must(s.SetTransientCorrection(true)) // Set transient correction, (enable bool) → error
	ct, err := s.ConversionTime()        // Read conversion time, () → (float32 s, error)
	must(err)
	report("conversion time", ct)

	// --- Object limits 20..40 °C, interrupt mode, object high/low sources only ---
	must(s.SetObjectLimits(20, 40))                                                                 // Set object limits, (low, high float32) → error
	must(s.SetDieLimits(-20, 80))                                                                   // Set die limits, (low, high float32) → error
	must(s.SetAlertMode(false))                                                                     // Set alert mode, (comparator bool) → error
	must(s.EnableInterrupt(temperature.TMP007SourceObjectHigh | temperature.TMP007SourceObjectLow)) // Enable interrupt sources, (source uint16) → error

	// --- Monitor for 30 s ---
	for i := 0; i < 30; i++ {
		for {
			ready, err := s.DataReady() // Read conversion-ready flag, () → (bool, error)
			must(err)
			if ready {
				break
			}
			sleep(50)
		}
		valid, err := s.DataValid() // Read data validity, () → (bool, error)
		must(err)
		if !valid {
			println("invalid sample")
			continue
		}
		obj, err := s.ObjectTemperature() // Read object temperature, () → (float32 °C, error)
		must(err)
		die, err := s.DieTemperature() // Read die temperature, () → (float32 °C, error)
		must(err)
		volts, err := s.SensorVoltage() // Read thermopile voltage, () → (float32 V, error)
		must(err)
		status, err := s.ReadStatus() // Read STATUS, () → (uint16, error)
		must(err)
		report("object", obj)
		report("die", die)
		report("sensor uV", volts*1e6)
		printHex("status", status)
		flags, err := s.PollInterrupt() // Poll STATUS, () → (uint16, error)
		must(err)
		flags |= status
		if flags&temperature.TMP007SourceObjectHigh != 0 {
			report("ALERT: object above limit", obj)
		}
		if flags&temperature.TMP007SourceObjectLow != 0 {
			report("ALERT: object below limit", obj)
		}
	}

	// --- Comparator mode: 35 °C high, 30 °C low (hysteresis) ---
	must(s.SetObjectLimits(30, 35))                                                                  // Set object limits, (low, high float32) → error
	must(s.SetAlertMode(true))                                                                       // Set alert mode, (comparator bool) → error
	must(s.DisableInterrupt(temperature.TMP007SourceObjectHigh | temperature.TMP007SourceObjectLow)) // Disable interrupt sources, (source uint16) → error
	println("comparator mode")

	// --- Power down, then resume and reset ---
	must(s.PowerDown()) // Power down, () → error
	sleep(1000)
	must(s.PowerUp()) // Power up, () → error
	must(s.Reset())   // Reset, () → error
}

func printHex(label string, v uint16) { println(label, v) }
