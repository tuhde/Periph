//go:build linux && !tinygo

// DS1371 demo example — Linux host.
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

	// --- A stopped oscillator means the counter is meaningless ---
	// OSF is set at first power-up and after any oscillator stop. The counter
	// has no epoch of its own, so seed it with Unix time.
	stopped, err := clock.OscillatorStopped() // Read OSF, () → (bool, error)
	must(err)
	if stopped {
		must(clock.SetSeconds(uint32(time.Now().Unix()))) // Write counter, (seconds uint32) → error
		fmt.Println("oscillator was stopped - counter set")
	}

	// --- Elapsed-time clock: the counter is plain Unix time ---
	for i := 0; i < 10; i++ {
		seconds, err := clock.GetSeconds() // Read counter, () → (uint32, error)
		must(err)
		year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read UTC date/time, () → (..., error)
		must(err)
		fmt.Printf("%d  %s\n", seconds, iso(year, month, day, hour, minute, second))
		time.Sleep(1 * time.Second)
	}

	// --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
	must(clock.SetSquareWave(1))       // Square wave, (frequencyHz int) → error
	control, err := clock.GetControl() // Read CONTROL, () → (uint8, error)
	must(err)
	fmt.Printf("1 Hz square wave on SQW/INT, CONTROL=0x%02X\n", control)
	time.Sleep(3 * time.Second)

	// --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
	fired := make(chan uint8, 1)
	must(clock.OnInterrupt(func(status uint8) { // Subscribe, (callback func(uint8)) → error
		select {
		case fired <- status:
		default:
		}
	}))
	must(clock.SetAlarm(5, true))                      // Periodic alarm, (seconds uint32, enableInterrupt bool) → error
	must(clock.EnableInterrupt(rtc.DS1371SourceAlarm)) // Alarm mode + INTCN/AIE/WACE, (source uint8) → error
	select {
	case status := <-fired:
		fmt.Printf("alarm fired, STATUS 0x%02X\n", status)
	case <-time.After(7 * time.Second):
		fmt.Println("alarm did not fire")
	}
	must(clock.OffInterrupt())                                                                 // Unsubscribe, () → error
	if status, err := clock.PollInterrupt(); err == nil && status&rtc.DS1371StatusAlarm != 0 { // Read STATUS and clear AF, () → (uint8, error)
		fmt.Println("AF was still set - cleared")
	}
	if af, err := clock.AlarmFlag(); err == nil && af { // Read AF, () → (bool, error)
		must(clock.ClearAlarmFlag()) // Clear AF, () → error
	}
	must(clock.DisableInterrupt(rtc.DS1371SourceAlarm)) // Clear AIE/WACE/INTCN, (source uint8) → error

	// --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
	must(clock.SetWatchdog(2048)) // Arm watchdog, (ticks uint32) → error
	for i := 0; i < 3; i++ {
		time.Sleep(200 * time.Millisecond)
		must(clock.FeedWatchdog()) // Reload watchdog, () → error
		af, _ := clock.AlarmFlag()
		fmt.Println("fed watchdog, AF =", af)
	}
	ticks, err := clock.GetWatchdog() // Read counter seed (also feeds), () → (uint32, error)
	must(err)
	fmt.Println("watchdog seed", ticks, "ticks")
	time.Sleep(600 * time.Millisecond)
	af, _ := clock.AlarmFlag()
	fmt.Println("watchdog expired, AF =", af) // AF stays set during the 250 ms pulse
	time.Sleep(300 * time.Millisecond)
	af, _ = clock.AlarmFlag()
	fmt.Println("after the 250 ms pulse, AF =", af)        // AF clears itself in watchdog mode
	must(clock.DisableInterrupt(rtc.DS1371SourceWatchdog)) // Clear AIE/WACE/INTCN, (source uint8) → error

	// --- With the counter disabled its three bytes are RAM ---
	must(clock.DisableAlarm())                     // WACE = AIE = 0, () → error
	must(clock.WriteRAM([]byte{0xCA, 0xFE, 0x42})) // Write RAM, (data []byte) → error
	ram, err := clock.ReadRAM()                    // Read RAM, () → ([]byte, error)
	must(err)
	fmt.Printf("RAM %X\n", ram)

	// --- Stopping the oscillator halts the counter and sets OSF ---
	must(clock.StopOscillator()) // EOSC = 1, () → error
	time.Sleep(1 * time.Second)
	stopped, _ = clock.OscillatorStopped()
	fmt.Println("OSF after stop:", stopped)
	must(clock.StartOscillator())     // EOSC = 0, () → error
	must(clock.ClearOscillatorFlag()) // Clear OSF, () → error
	stopped, _ = clock.OscillatorStopped()
	fmt.Println("OSF after restart and clear:", stopped)

	// --- SetDatetime takes calendar fields instead of seconds ---
	must(clock.SetDatetime(2027, 1, 1, 5, 0, 0, 0)) // Write UTC date/time, (year, month, day, weekday, hour, minute, second int) → error
	year, month, day, _, hour, minute, second, err := clock.GetDatetime()
	must(err)
	fmt.Println("counter set to", iso(year, month, day, hour, minute, second))
}
