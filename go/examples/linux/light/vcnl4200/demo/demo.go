//go:build linux && !tinygo

// VCNL4200 demo example — Linux host.
//
// Presence-activated display light: prints the ID and settings, reads
// proximity and lux every 0.2 s for 10 s, calibrates the cancellation with
// nothing in front of the sensor, reports close/away and room-light events
// for 15 s, steps through the ALS integration times, the PS resolutions and
// IRED currents, shows active-force mode and the logic output, then powers
// both sensors down.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

const all = light.VCNL4200SourcePSClose | light.VCNL4200SourcePSAway | light.VCNL4200SourceALSHigh | light.VCNL4200SourceALSLow

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func show(a ...interface{}) { fmt.Println(a...) }

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, light.VCNL4200I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x51) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVCNL4200Full(conn) // Create VCNL4200 driver, (conn) → (*VCNL4200Full, error)
	must(err)
	id, err := sensor.DeviceID() // Read the ID register, () → (uint16, error)
	must(err)
	it, err := sensor.ALSIntegrationTime() // ALS integration time, () → (uint16 ms, error)
	must(err)
	show("id", id, "als integration ms", it)

	/* Live readings: move a hand towards the sensor. The proximity count
	   rises as more IRED light is reflected; the lux value follows the room. */
	for i := 0; i < 50; i++ {
		p, _ := sensor.ReadProximity() // Read proximity, () → (uint16 counts, error)
		lx, _ := sensor.ReadLux()      // Read ambient light, () → (float32 lux, error)
		w, _ := sensor.ReadWhite()     // Read raw white channel, () → (uint16 counts, error)
		a, _ := sensor.ReadALS()       // Read raw ALS, () → (uint16 counts, error)
		show("proximity", p, "lux", lx, "white", w, "als", a)
		time.Sleep(200 * time.Millisecond)
	}

	/* Calibrate the cancellation: with nothing in front of the sensor the
	   count is cross talk from the cover glass; subtracting it makes
	   "no target" read close to 0. */
	show("remove any object in front of the sensor")
	time.Sleep(3 * time.Second)
	var sum uint32
	for i := 0; i < 8; i++ {
		p, _ := sensor.ReadProximity()
		sum += uint32(p)
	}
	must(sensor.SetPSCancellation(uint16(sum / 8))) // Cancellation, (level 0–65535) → error
	show("cancellation level", sum/8)

	/* Close/away window: above the high threshold the PS reports "close",
	   below the low threshold "away"; persistence 2 ignores single noisy
	   samples and smart persistence keeps the response fast. The ALS window
	   reports a change of the room light. */
	must(sensor.SetPSThresholds(300, 1000)) // PS window, (low away, high close) → error
	lo, hi, _ := sensor.PSThresholds()      // PS window, () → (low, high uint16, error)
	show("ps window", lo, hi)
	must(sensor.SetPSPersistence(2))                     // PS persistence, (count 1–4) → error
	must(sensor.SetPSSmartPersistence(true))             // Smart persistence, (on) → error
	must(sensor.SetPSSunlight(true, true, false, false)) // Sunlight, (cancel, doubleImmunity, capability1_5x, outputFF) → error
	als, _ := sensor.ReadALS()
	high := uint32(als) * 2
	if high > 65535 {
		high = 65535
	}
	must(sensor.SetALSThresholds(als/2, uint16(high))) // ALS window, (low, high counts) → error
	lo, hi, _ = sensor.ALSThresholds()                 // ALS window, () → (low, high uint16, error)
	show("als window", lo, hi)
	must(sensor.SetALSPersistence(4))           // ALS persistence, (count 1/2/4/8) → error
	must(sensor.SetALSInterruptChannel(false))  // ALS interrupt channel, (white) → error
	sensor.Status()                             // Interrupt flags, () → (uint8, error) (clears stale flags)
	must(sensor.EnableInterrupt(all))           // Enable sources, (source) → error
	must(sensor.OnInterrupt(func(flags uint8) { // Subscribe, (callback(flags)) → error
		if flags&light.VCNL4200SourcePSClose != 0 {
			show("close: wake the display")
		}
		if flags&light.VCNL4200SourcePSAway != 0 {
			show("away: dim the display")
		}
		if flags&(light.VCNL4200SourceALSHigh|light.VCNL4200SourceALSLow) != 0 {
			show("room light changed")
		}
		if flags&light.VCNL4200FlagSunlightProtect != 0 {
			show("PS sunlight protection")
		}
		if flags&light.VCNL4200FlagPSSaturated != 0 {
			show("PS saturated")
		}
	}))
	show("wave a hand in front of the sensor for 15 s")
	time.Sleep(15 * time.Second)
	must(sensor.OffInterrupt())          // Unsubscribe, () → error
	pending, _ := sensor.PollInterrupt() // Pending flags, () → (uint8, error)
	show("pending", pending)
	must(sensor.DisableInterrupt(all)) // Disable sources, (source) → error

	/* ALS integration times: longer integration gives finer resolution but a
	   smaller range. */
	for _, ms := range []uint16{50, 100, 200, 400} {
		must(sensor.SetALSIntegrationTime(ms)) // ALS integration time, (milliseconds) → error
		time.Sleep(time.Duration(ms) * 2 * time.Millisecond)
		sens, _ := light.VCNL4200ALSSensitivity(ms) // ALS resolution, (milliseconds) → (float32 lx/count, error)
		rng, _ := light.VCNL4200ALSMaxRange(ms)     // ALS range, (milliseconds) → (float32 lx, error)
		lx, _ := sensor.ReadLux()
		show(ms, "ms", sens, "lx/count range", rng, "lx", lx, "lx")
	}
	must(sensor.SetALSIntegrationTime(50))

	/* PS resolution and IRED current: 12-bit output saturates at 4095; a
	   higher IRED current reaches further but costs current (average = pulse
	   current × duty ratio). */
	for _, bits := range []uint8{12, 16} {
		must(sensor.SetPSResolution(bits)) // PS resolution, (bits 12/16) → error
		for _, ma := range []uint8{50, 75, 100, 120, 140, 160, 180, 200} {
			must(sensor.SetLEDCurrent(ma)) // IRED current, (milliamperes) → error
			time.Sleep(50 * time.Millisecond)
			p, _ := sensor.ReadProximity()
			show(bits, "bit", ma, "mA proximity", p)
		}
	}
	must(sensor.SetLEDCurrent(50))
	must(sensor.SetPSDuty(320))            // IRED duty, (ratio 160/320/640/1280) → error
	must(sensor.SetPSIntegrationTime(1.5)) // PS integration time, (t) → error
	must(sensor.SetPSMultiPulse(2))        // Multi-pulse, (count 1/2/4/8) → error

	/* Active force: the PS stays in standby and measures only when
	   triggered, the lowest-power way to sample proximity. */
	must(sensor.SetPSActiveForce(true)) // Active-force mode, (on) → error
	for i := 0; i < 5; i++ {
		p, _ := sensor.TriggerPS() // One PS measurement, () → (uint16 counts, error)
		show("triggered proximity", p)
		time.Sleep(500 * time.Millisecond)
	}
	must(sensor.SetPSActiveForce(false))

	/* Logic output: INT follows the close/away state directly, e.g. to gate
	   a backlight without the host. */
	must(sensor.SetPSLogicOutput(true)) // Logic-output mode, (on) → error
	show("INT is now a close/away output for 5 s")
	time.Sleep(5 * time.Second)
	must(sensor.SetPSLogicOutput(false))

	/* Shut down: both sensors stop measuring; the IRED is off. */
	must(sensor.PSDisable())  // PS off, () → error
	must(sensor.ALSDisable()) // ALS off, () → error
	must(sensor.PSEnable())   // PS on, () → error
	must(sensor.ALSEnable())  // ALS on, () → error
	must(sensor.PSDisable())
	must(sensor.ALSDisable())
	show("both sensors shut down")
}
