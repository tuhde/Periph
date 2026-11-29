//go:build linux && !tinygo

// TSL2591 demo example — Linux host.
//
// A wide-range light meter: prints the ID, reads raw counts and lux for 15 s
// at medium gain, auto-gains while you cover and uncover the sensor, compares
// the lux across all gains and three integration times, reports the lux when a
// threshold window (persistence 3) is left, shows the no-persist interrupt,
// forced interrupts, sleep-after-interrupt, power control and reset.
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

func gainName(gain uint8) string {
	switch gain {
	case light.TSL2591GainLow:
		return "low"
	case light.TSL2591GainMedium:
		return "medium"
	case light.TSL2591GainHigh:
		return "high"
	}
	return "max"
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.TSL2591I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x29) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewTSL2591Full(conn) // Create TSL2591 Full driver, (conn) → (*TSL2591Full, error)
	must(err)
	id, _ := sensor.DeviceID() // Read the ID register, () → (uint8, error)
	fmt.Println("ID", id)

	// --- Light meter at the default medium gain ---
	// Medium gain and 100 ms suit indoor light; both channels are read in one
	// block so the pair always belongs to the same integration.
	for i := 0; i < 15; i++ {
		ch0, ch1, _ := sensor.ReadRaw() // Read both channels, () → (uint16, uint16, error)
		lx, err := sensor.Read()        // Read illuminance, () → (float32 lux, error)
		fmt.Println("ch0", ch0, "ch1", ch1, "lux", lx, err)
		time.Sleep(time.Second)
	}

	// --- Auto-gain: cover and uncover the sensor ---
	// The gain steps up in darkness and down in bright light until channel 0
	// lies between 100 and 30 000 counts.
	for i := 0; i < 10; i++ {
		gain, _ := sensor.AutoGain(light.TSL2591AutoGainMinCount, light.TSL2591AutoGainMaxCount) // Auto-gain, (minCount=100, maxCount=30000) → (uint8, error)
		lx, err := sensor.ReadLux()                                                              // Read illuminance, () → (float32 lux, error)
		fmt.Println("gain", gainName(gain), sensor.IntegrationTime(), "s", lx, err)              // Integration time, () → float32 s
		time.Sleep(time.Second)
	}

	// --- Compare the lux estimate across settings on a constant light ---
	// Every gain/integration pair should give about the same lux; saturated
	// settings are reported instead of a meaningless value.
	for _, atime := range []uint8{light.TSL2591ATime100ms, light.TSL2591ATime200ms, light.TSL2591ATime400ms} {
		must(sensor.SetIntegrationTime(atime)) // Set integration time, (atime 0–5) → error
		for _, gain := range []uint8{light.TSL2591GainLow, light.TSL2591GainMedium, light.TSL2591GainHigh, light.TSL2591GainMax} {
			must(sensor.SetGain(gain))                             // Set ADC gain, (gain) → error
			ch0, ch1, _ := sensor.ReadRaw()                        // Read both channels, () → (uint16, uint16, error)
			ms := (int(sensor.IntegrationTimeSetting()) + 1) * 100 // Current integration setting, () → uint8
			lx, err := sensor.ReadLux()                            // Read illuminance, () → (float32 lux, error)
			if err != nil {
				fmt.Println(ms, "ms", gainName(gain), "saturated")
				continue
			}
			calc, _ := sensor.LuxFromRaw(ch0, ch1, gain, atime)                          // Lux from counts, (ch0, ch1, gain, atime) → (float32 lux, error)
			fmt.Println(ms, "ms", gainName(sensor.Gain()), lx, "lx (formula", calc, ")") // Current gain, () → uint8
		}
	}
	must(sensor.SetIntegrationTime(light.TSL2591ATime100ms))
	must(sensor.SetGain(light.TSL2591GainMedium))

	// --- Alarm: report the lux whenever the window is left ---
	// A window of ±50 % around the current channel-0 count with persistence 3
	// ignores short flickers; cover the sensor to trigger it.
	ch0, _, _ := sensor.ReadRaw()
	low := ch0 / 2
	high := uint16(65535)
	if v := uint32(ch0) * 3 / 2; v < 65535 {
		high = uint16(v)
	}
	must(sensor.SetThresholds(low, high, false))         // Set persist window, (low, high, noPersist=false) → error
	must(sensor.SetPersistence(3))                       // Persist filter, (cycles 0–60) → error
	must(sensor.ClearInterrupt(false, true))             // Clear interrupts, (noPersist=false, both=false) → error
	must(sensor.EnableInterrupt(light.TSL2591SourceALS)) // Enable interrupt source, (source) → error
	must(sensor.OnInterrupt(func(uint8) {                // Subscribe, (callback(status)) → error
		lx, _ := sensor.ReadLux()
		fmt.Println("left window:", lx, "lx")
	}))
	fmt.Println("cover the sensor now")
	time.Sleep(10 * time.Second)
	must(sensor.OffInterrupt()) // Unsubscribe, () → error
	for i := 0; i < 5; i++ {
		pending, _ := sensor.PollInterrupt() // Pending sources, () → (uint8, error)
		fmt.Println("pending", pending)
		time.Sleep(time.Second)
	}
	must(sensor.DisableInterrupt(light.TSL2591SourceALS)) // Disable interrupt source, (source) → error

	// --- No-persist interrupt ---
	// The no-persist window fires after a single integration outside it.
	must(sensor.SetThresholds(low, high, true))                // Set no-persist window, (low, high, noPersist=true) → error
	must(sensor.EnableInterrupt(light.TSL2591SourceNoPersist)) // Enable interrupt source, (source) → error
	fmt.Println("cover the sensor briefly")
	for i := 0; i < 5; i++ {
		st, _ := sensor.Status() // Decoded status, () → (TSL2591Status, error)
		fmt.Println("no-persist pending", st.NPIntr)
		time.Sleep(time.Second)
	}
	must(sensor.ClearInterrupt(true, false))                    // Clear interrupts, (noPersist=false, both=false) → error
	must(sensor.DisableInterrupt(light.TSL2591SourceNoPersist)) // Disable interrupt source, (source) → error

	// --- Forced interrupt and sleep-after-interrupt ---
	// 0xE4 sets both interrupt flags by software; with SAI set the chip powers
	// down after an interrupt cycle until the interrupt is cleared.
	must(sensor.ForceInterrupt()) // Force an interrupt, () → error
	st, _ := sensor.Status()      // Decoded status, () → (TSL2591Status, error)
	fmt.Println("forced aint", st.AInt, "npintr", st.NPIntr)
	must(sensor.ClearInterrupt(false, true))   // Clear interrupts, (noPersist=false, both=false) → error
	must(sensor.SetSleepAfterInterrupt(true))  // Sleep after interrupt, (enabled) → error
	must(sensor.SetSleepAfterInterrupt(false)) // Sleep after interrupt, (enabled) → error

	// --- Power control and reset ---
	// Disable powers the chip down; Enable restarts conversion and the first
	// reading waits one integration. Reset restores the Minimal defaults.
	must(sensor.Disable())         // Power down, () → error
	valid, _ := sensor.DataValid() // Integration complete, () → (bool, error)
	fmt.Println("valid after disable", valid)
	must(sensor.Enable())    // Power up, () → error
	lx, err := sensor.Read() // Read illuminance, () → (float32 lux, error)
	fmt.Println(lx, "lx", err)
	must(sensor.Reset())                                                                               // Reset the chip, () → error
	fmt.Println("after reset gain", gainName(sensor.Gain()), "atime", sensor.IntegrationTimeSetting()) // Current settings, () → uint8
}
