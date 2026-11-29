//go:build linux && !tinygo

// VCNL4040 complete example — Linux host.
//
// Exercises every method of VCNL4040Full: proximity, lux, raw ALS / white
// channels, ALS and PS configuration, thresholds, cancellation, active force,
// logic output, ID, status and interrupts.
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

	conn, err := connection.NewI2CConnection(bus, light.VCNL4040I2CAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x60) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	sensor, err := light.NewVCNL4040Full(conn) // Create VCNL4040 driver, (conn) → (*VCNL4040Full, error)
	must(err)
	// checks ID 0x0186, ALS 80 ms on, PS 16 bit / duty 1/160 / 50 mA on
	id, err := sensor.DeviceID() // Read the ID register, () → (uint16, error)
	must(err)
	// 0x0186 for the VCNL4040
	show("id", id)
	proximity, err := sensor.ReadProximity() // Read proximity, () → (uint16 counts, error)
	must(err)
	// PS_DATA; larger = closer
	lux, err := sensor.ReadLux() // Read ambient light, () → (float32 lux, error)
	must(err)
	// ALS_DATA × sensitivity of the current integration time
	als, err := sensor.ReadALS() // Read raw ALS, () → (uint16 counts, error)
	must(err)
	// ALS_DATA, 0–65535
	show("proximity", proximity, "lux", lux, "als", als)
	must(sensor.SetWhiteChannel(true)) // White channel, (on) → error
	// WHITE_EN is active low: true writes 0
	time.Sleep(100 * time.Millisecond)
	white, err := sensor.ReadWhite() // Read raw white channel, () → (uint16 counts, error)
	must(err)
	// WHITE_DATA, 0–65535
	show("white", white)
	sens, _ := light.VCNL4040ALSSensitivity(640) // ALS resolution, (milliseconds) → (float32 lx/count, error)
	// 0.1, 0.05, 0.025, 0.0125 lx/count
	rng, _ := light.VCNL4040ALSMaxRange(640) // ALS range, (milliseconds) → (float32 lx, error)
	// 65535 × sensitivity
	show("640 ms", sens, "lx/count", rng, "lx")

	must(sensor.SetALSIntegrationTime(160)) // ALS integration time, (milliseconds 80/160/320/640) → error
	// 160 ms = 0.05 lx/count, 3276.8 lx range
	it, err := sensor.ALSIntegrationTime() // ALS integration time, () → (uint16 ms, error)
	must(err)
	// read back from ALS_CONF
	show("als it ms", it)
	must(sensor.SetALSPersistence(2)) // ALS persistence, (count 1/2/4/8) → error
	// consecutive results outside the window
	must(sensor.SetALSThresholds(1000, 20000)) // ALS window, (low, high counts) → error
	// counts = lux / sensitivity
	lo, hi, err := sensor.ALSThresholds() // ALS window, () → (low, high uint16, error)
	must(err)
	// ALS_THDL, ALS_THDH
	show("als window", lo, hi)
	must(sensor.ALSDisable()) // ALS off, () → error
	// ALS_SD = 1
	must(sensor.ALSEnable()) // ALS on, () → error
	// ALS_SD = 0; next result after one integration

	must(sensor.SetPSResolution(16)) // PS resolution, (bits 12/16) → error
	// set before the thresholds
	must(sensor.SetPSDuty(160)) // IRED duty, (ratio 40/80/160/320) → error
	// on/off ratio 1/160
	must(sensor.SetPSIntegrationTime(2)) // PS integration time, (t 1/1.5/2/2.5/3/3.5/4/8) → error
	// in units of T
	must(sensor.SetPSPersistence(2)) // PS persistence, (count 1–4) → error
	// consecutive hits for an interrupt
	must(sensor.SetPSMultiPulse(2)) // Multi-pulse, (count 1/2/4/8) → error
	// IRED pulses per measurement
	must(sensor.SetLEDCurrent(100)) // IRED current, (milliamperes 50–200) → error
	// 50, 75, 100, 120, 140, 160, 180 or 200 mA
	must(sensor.SetPSThresholds(1000, 3000)) // PS window, (low away, high close) → error
	// ErrVCNL4040Argument above 4095 at 12 bit
	lo, hi, err = sensor.PSThresholds() // PS window, () → (low, high uint16, error)
	must(err)
	// PS_THDL, PS_THDH
	show("ps window", lo, hi)
	must(sensor.SetPSCancellation(0)) // Cancellation, (level 0–65535) → error
	// subtracted from every PS result
	must(sensor.SetPSSunlightCancel(true)) // Sunlight cancellation, (on) → error
	// PS_SC_EN
	must(sensor.SetPSSmartPersistence(true)) // Smart persistence, (on) → error
	// faster response with persistence > 1
	must(sensor.PSDisable()) // PS off, () → error
	// PS_SD = 1
	must(sensor.PSEnable()) // PS on, () → error
	// PS_SD = 0

	must(sensor.SetPSActiveForce(true)) // Active-force mode, (on) → error
	// PS measures only on trigger
	triggered, err := sensor.TriggerPS() // One PS measurement, () → (uint16 counts, error)
	must(err)
	// writes PS_TRIG, waits 20 ms, reads PS_DATA
	show("triggered", triggered)
	must(sensor.SetPSActiveForce(false))
	must(sensor.SetPSLogicOutput(true)) // Logic-output mode, (on) → error
	// INT low while close, high once away
	time.Sleep(time.Second)
	must(sensor.SetPSLogicOutput(false))

	flags, err := sensor.Status() // Interrupt flags, () → (uint8, error)
	must(err)
	// INT_FLAG high byte; reading clears it
	show("status", flags)
	must(sensor.EnableInterrupt(light.VCNL4040SourceALSHigh | light.VCNL4040SourcePSClose)) // Enable sources, (source) → error
	// ALS_INT_EN covers both ALS sources; ErrVCNL4040LogicOutput in logic-output mode
	pending, err := sensor.PollInterrupt() // Pending flags, () → (uint8, error)
	must(err)
	// reads and clears INT_FLAG
	show("pending", pending)
	must(sensor.OnInterrupt(func(f uint8) { show("interrupt", f) })) // Subscribe, (callback(flags)) → error
	// falling edge on the connection's INT pin, or poll every 100 ms
	time.Sleep(10 * time.Second)
	must(sensor.OffInterrupt()) // Unsubscribe, () → error
	must(sensor.DisableInterrupt(light.VCNL4040SourceALSHigh | light.VCNL4040SourceALSLow |
		light.VCNL4040SourcePSClose | light.VCNL4040SourcePSAway)) // Disable sources, (source) → error
	// clears ALS_INT_EN and PS_INT
}
