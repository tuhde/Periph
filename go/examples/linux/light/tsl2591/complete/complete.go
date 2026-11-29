//go:build linux && !tinygo

// TSL2591 complete example — Linux host.
//
// Exercises every method in the public API: lux and raw counts, gain and
// integration time, auto-gain, lux from raw counts, status, both threshold
// windows, persistence, sleep-after-interrupt, the special-function interrupt
// commands and interrupt delivery, power control and reset.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.TSL2591I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x29) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewTSL2591Full(conn) // Create TSL2591 Full driver, (conn) → (*TSL2591Full, error)
	// checks ID 0x50, CONFIG ← 0x10 (medium, 100 ms), ENABLE ← 0x03, waits for AVALID
	must(err)

	id, _ := sensor.DeviceID() // Read the ID register, () → (uint8, error)
	// 0x50 for the TSL2591 / TSL25911
	fmt.Println("id", id)
	lx, err := sensor.Read() // Read illuminance, () → (float32 lux, error)
	// *TSL2591SaturatedError on a saturated channel
	fmt.Println("lux", lx, err)
	lx, err = sensor.ReadLux() // Read illuminance, () → (float32 lux, error)
	// same as Read
	ch0, ch1, _ := sensor.ReadRaw() // Read both channels, () → (uint16, uint16, error)
	// one block read at 0xB4: ch0 visible+IR, ch1 IR
	fmt.Println("ch0", ch0, "ch1", ch1)
	calc, _ := sensor.LuxFromRaw(ch0, ch1, light.TSL2591GainMedium, light.TSL2591ATime100ms) // Lux from counts, (ch0, ch1, gain, atime) → (float32 lux, error)
	// pure computation of the ams formula, no bus access
	calc2, _ := light.TSL2591CalculateLux(ch0, ch1, light.TSL2591GainMedium, light.TSL2591ATime100ms) // Lux from counts, (ch0, ch1, gain, atime) → (float32 lux, error)
	// package-level form of LuxFromRaw
	fmt.Println("calculated", calc, calc2)
	fmt.Println("full scale", light.TSL2591SaturationCount(light.TSL2591ATime100ms)) // Full-scale count, (atime) → uint16
	// 36863 at 100 ms, 65535 at 200 ms and longer

	must(sensor.SetGain(light.TSL2591GainHigh)) // Set ADC gain, (gain GainLow…GainMax) → error
	// ≈ 428×; restarts the integration
	must(sensor.SetIntegrationTime(light.TSL2591ATime300ms)) // Set integration time, (atime 0–5) → error
	// 300 ms; restarts the integration
	fmt.Println("gain", sensor.Gain(), "atime", sensor.IntegrationTimeSetting()) // Current settings, () → uint8, () → uint8
	// GainLow 0x00 … GainMax 0x30; ATime100ms 0 … ATime600ms 5
	fmt.Println("integration", sensor.IntegrationTime(), "s") // Integration time, () → float32 s
	// (ATIME + 1) × 0.1
	gain, err := sensor.AutoGain(light.TSL2591AutoGainMinCount, light.TSL2591AutoGainMaxCount) // Auto-gain, (minCount=100, maxCount=30000) → (uint8, error)
	// steps the gain until ch0 lies within the limits
	fmt.Println("auto gain", gain, err)
	must(sensor.SetIntegrationTime(light.TSL2591ATime100ms))

	valid, _ := sensor.DataValid() // Integration complete, () → (bool, error)
	// STATUS.AVALID
	st, _ := sensor.Status() // Decoded status, () → (TSL2591Status, error)
	// AValid, AInt, NPIntr
	fmt.Println("valid", valid, "avalid", st.AValid, "aint", st.AInt, "npintr", st.NPIntr)

	must(sensor.SetThresholds(100, 20000, false)) // Set persist window, (low, high counts, noPersist=false) → error
	// AILT/AIHT, compared with channel 0
	must(sensor.SetThresholds(50, 30000, true)) // Set no-persist window, (low, high, noPersist=true) → error
	// NPAILT/NPAIHT, bypasses the persist filter
	must(sensor.SetPersistence(3)) // Persist filter, (cycles 0–60) → error
	// 3 consecutive out-of-range cycles raise AINT
	must(sensor.SetSleepAfterInterrupt(false)) // Sleep after interrupt, (enabled) → error
	// ENABLE.SAI: power down after an interrupt cycle
	must(sensor.EnableInterrupt(light.TSL2591SourceALS)) // Enable interrupt source, (source) → error
	// ENABLE.AIEN drives INT on AINT
	must(sensor.ForceInterrupt()) // Force an interrupt, () → error
	// special function 0xE4 sets AINT and NPINTR
	pending, _ := sensor.PollInterrupt() // Pending sources, () → (uint8, error)
	// reads STATUS and clears what it reports
	fmt.Println("pending", pending)
	must(sensor.ClearInterrupt(false, true)) // Clear interrupts, (noPersist=false, both=false) → error
	// 0xE6 ALS, 0xEA no-persist, 0xE7 both
	must(sensor.OnInterrupt(func(s uint8) { fmt.Println("interrupt", s) })) // Subscribe, (callback(status)) → error
	// falling edge on INT, or a polling goroutine once per integration
	time.Sleep(10 * time.Second)
	must(sensor.OffInterrupt())                                                          // Unsubscribe, () → error
	must(sensor.DisableInterrupt(light.TSL2591SourceALS | light.TSL2591SourceNoPersist)) // Disable interrupt sources, (source) → error
	// clears ENABLE.AIEN / NPIEN

	must(sensor.Disable()) // Power down, () → error
	// ENABLE.PON = AEN = 0
	must(sensor.Enable()) // Power up, () → error
	// ENABLE.PON | AEN; first data after one integration
	must(sensor.SetGain(light.TSL2591GainLow))
	must(sensor.Reset()) // Reset the chip, () → error
	// CONFIG.SRESET, then the Minimal defaults again
	lx, err = sensor.Read()
	fmt.Println("after reset", lx, err)
}
