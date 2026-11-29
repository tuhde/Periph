//go:build linux && !tinygo

// DS1371 complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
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

func iso(year, month, day, hour, minute, second int) string {
	return fmt.Sprintf("%04d-%02d-%02dT%02d:%02d:%02dZ", year, month, day, hour, minute, second)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.DS1371Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewDS1371Full(conn) // Create DS1371 Full driver, (conn) → (*DS1371Full, error)
	must(err)

	must(clock.SetSeconds(1798761600)) // Write 32-bit counter, (seconds uint32) → error
	// one 4-byte write; resets the divider chain and clears OSF
	seconds, err := clock.GetSeconds() // Read 32-bit counter, () → (uint32, error)
	must(err)
	must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0)) // Write UTC date/time, (year, month, day, weekday, hour, minute, second int) → error
	// converted to Unix seconds; weekday is only range-checked
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime() // Read UTC date/time, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)

	stopped, err := clock.OscillatorStopped() // Read oscillator stop flag, () → (bool, error)
	must(err)
	must(clock.ClearOscillatorFlag()) // Clear OSF, () → error
	must(clock.StopOscillator())      // Stop oscillator (EOSC = 1), () → error
	// low-power standby; the counter halts and OSF is set
	must(clock.StartOscillator())      // Start oscillator (EOSC = 0), () → error
	control, err := clock.GetControl() // Read CONTROL, () → (uint8, error)
	must(err)

	must(clock.SetSquareWave(1)) // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768, 0 off) → error
	// INTCN = 0; 0 selects interrupt mode with AIE = 0 (pin idle)

	must(clock.DisableAlarm())                     // Disable counter (WACE = AIE = 0), () → error
	must(clock.WriteRAM([]byte{0x12, 0x34, 0x56})) // Write the 3 counter bytes as RAM, (data []byte) → error
	ram, err := clock.ReadRAM()                    // Read the 3 counter bytes as RAM, () → ([]byte, error)
	must(err)

	must(clock.SetAlarm(5, true)) // Periodic alarm, (seconds uint32: 1..16777215, enableInterrupt bool) → error
	// AF is set every 5 s; SQW/INT low until AF is cleared
	flag, err := clock.AlarmFlag() // Read AF, () → (bool, error)
	must(err)
	must(clock.ClearAlarmFlag()) // Clear AF, () → error

	must(clock.SetWatchdog(2048)) // Arm watchdog, (ticks uint32: 1..16777215) → error
	// timeout = ticks / 4096 s = 0.5 s; WDS must be low
	must(clock.FeedWatchdog())        // Reload watchdog, () → error
	ticks, err := clock.GetWatchdog() // Read counter seed, () → (uint32, error)
	// reading the counter also reloads the watchdog
	must(err)

	must(clock.OnInterrupt(func(status uint8) { fmt.Printf("alarm status 0x%02X\n", status) })) // Subscribe, (callback func(uint8)) → error
	// callback gets the pre-clear STATUS byte when AF was set
	must(clock.EnableInterrupt(rtc.DS1371SourceAlarm)) // Alarm/watchdog mode + INTCN/AIE/WACE, (source uint8) → error
	status, err := clock.PollInterrupt()               // Read STATUS and clear AF, () → (uint8, error)
	must(err)
	must(clock.DisableInterrupt(rtc.DS1371SourceAlarm)) // Clear AIE, WACE and INTCN, (source uint8) → error
	must(clock.OffInterrupt())                          // Unsubscribe, () → error

	fmt.Printf("seconds %d utc %s weekday %d osf %v control 0x%02X\n", seconds,
		iso(year, month, day, hour, minute, second), weekday, stopped, control)
	fmt.Printf("ram %X af %v watchdog %d status 0x%02X\n", ram, flag, ticks, status)
	time.Sleep(10 * time.Millisecond)
}
