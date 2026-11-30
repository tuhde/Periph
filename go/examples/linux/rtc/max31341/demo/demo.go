//go:build linux && !tinygo

// MAX31341 demo example — Linux host.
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

func now(clock *rtc.MAX31341Full) string {
	year, month, day, _, hour, minute, second, err := clock.GetDatetime()
	must(err)
	return fmt.Sprintf("%04d-%02d-%02d %02d:%02d:%02d", year, month, day, hour, minute, second)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.MAX31341Address, nil, nil) // Create I2C connection, (bus=1, addr=0x69) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewMAX31341Full(conn) // Create MAX31341 Full driver, (conn) → (*MAX31341Full, error)
	must(err)
	rev, err := clock.Revision() // Read REVID, () → (uint8, error)
	must(err)
	fmt.Println("MAX31341 revision", rev)

	// --- A stopped oscillator means the time is not valid ---
	// OSF is set after the first power-up; the chip comes out of reset with the
	// oscillator off, which the constructor fixes. Set a known time once.
	if stopped, err := clock.OscillatorStopped(); err == nil && stopped { // Read and consume OSF, () → (bool, error)
		must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0)) // Write date/time, (year, month, day, weekday, hour, minute, second int) → error
		fmt.Println("oscillator had stopped - clock set")
	}
	_, err = clock.ClearFlags() // Drop stale flags, () → (uint8, error)
	must(err)
	must(clock.SetTimeout(true)) // Keep the I²C bus timeout, (enabled bool) → error

	// --- The running clock ---
	for i := 0; i < 10; i++ {
		fmt.Println(now(clock)) // Read date/time, () → (year, month, day, weekday, hour, minute, second int, error)
		time.Sleep(1 * time.Second)
	}

	// --- Alarm 1 five seconds ahead (hour, minute and second match) ---
	_, _, _, _, hour, minute, second, err := clock.GetDatetime()
	must(err)
	total := hour*3600 + minute*60 + second + 5
	alarm := rtc.NewMAX31341Alarm()
	alarm.Second, alarm.Minute, alarm.Hour = total%60, total/60%60, total/3600%24
	must(clock.SetAlarm(1, alarm)) // Program alarm, (index int, MAX31341Alarm) → error
	set, err := clock.GetAlarm(1)  // Decode alarm, (index int) → (MAX31341Alarm, error)
	must(err)
	fmt.Printf("alarm 1 set: %+v\n", set)
	must(clock.EnableInterrupt(rtc.MAX31341SourceAlarm1)) // A1IE + INTCN = 1, (source uint8) → error
	fired := false
	for i := 0; i < 16 && !fired; i++ {
		status, err := clock.PollInterrupt() // Read and clear flags, () → (uint8, error)
		must(err)
		fmt.Printf("flags 0x%02X\n", status)
		fired = status&rtc.MAX31341SourceAlarm1 != 0
		time.Sleep(500 * time.Millisecond)
	}
	fmt.Println("alarm 1 fired:", fired)
	must(clock.DisableInterrupt(rtc.MAX31341SourceAlarm1)) // Clear A1IE, (source uint8) → error
	must(clock.DisableAlarm(1))                            // A1IE = 0, (index int) → error
	flag, err := clock.AlarmFlag(1)                        // Read and consume A1F, (index int) → (bool, error)
	must(err)
	fmt.Println("alarm 1 flag now", flag)

	// --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
	must(clock.SetTimer(32, 16, true)) // Countdown, (count, frequencyHz int, repeat bool) → error
	for i := 0; i < 3; i++ {
		time.Sleep(2100 * time.Millisecond)
		flags, err := clock.ClearFlags()
		must(err)
		count, err := clock.ReadTimer() // Read Timer_Count, () → (uint8, error)
		must(err)
		fmt.Println("timer flag", flags&rtc.MAX31341SourceTimer != 0, "count", count)
	}
	must(clock.PauseTimer()) // TPAUSE = 1, () → error
	held, err := clock.ReadTimer()
	must(err)
	time.Sleep(1 * time.Second)
	still, err := clock.ReadTimer()
	must(err)
	fmt.Println("paused at", held, "-> still", still)
	must(clock.ResumeTimer()) // TPAUSE = 0, () → error
	must(clock.StopTimer())   // TE = 0, () → error

	// --- 1 Hz square wave on INTB/CLKOUT ---
	must(clock.SetExternalClock(0)) // Internal oscillator, (frequencyHz int) → error
	must(clock.SetSquareWave(1))    // Square wave, (frequencyHz int) → error
	fmt.Println("1 Hz square wave on INTB/CLKOUT")
	time.Sleep(3 * time.Second)

	// --- 64 bytes of RAM ---
	must(clock.WriteRAM(0, []byte("hello MAX31341"))) // Write RAM, (address int, data []byte) → error
	ram, err := clock.ReadRAM(0, 14)                  // Read RAM, (address, length int) → ([]byte, error)
	must(err)
	fmt.Printf("RAM: %s\n", ram)

	// --- Backup supply on AIN ---
	// Only with a super-capacitor or rechargeable cell on AIN: power management
	// with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
	supercapAttached := false
	if supercapAttached {
		must(clock.SetPowerManagement(rtc.MAX31341SupplyAuto)) // D_MODE = 01, automatic, (supply int) → error
		must(clock.SetTrickleCharger(3, false))                // 3 kΩ + Schottky, (resistorKohm int, diode bool) → error
	} else {
		must(clock.SetTrickleCharger(0, false)) // Charger off
		fmt.Println("trickle charger skipped (no super-capacitor)")
	}

	// --- Analog comparator and digital input ---
	// Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
	must(clock.SetComparator(1.7, false))          // D_MODE = 00, BREF, AIP, (thresholdV float64, rising bool) → error
	must(clock.SetDigitalInterruptPolarity(false)) // D1 falling edge, (rising bool) → error
	_, err = clock.ClearFlags()
	must(err)
	time.Sleep(3 * time.Second)
	flags, err := clock.ClearFlags()
	must(err)
	fmt.Println("analog flag", flags&rtc.MAX31341SourceAnalog != 0, "digital flag", flags&rtc.MAX31341SourceDigital != 0)

	// --- Data retention: 5 nA, the clock stops ---
	before := now(clock)
	must(clock.EnterDataRetention()) // DATA_RETEN, then OSCONZ, () → error
	time.Sleep(2 * time.Second)
	must(clock.ExitDataRetention()) // back to normal operation, () → error
	fmt.Println("before", before, "after", now(clock))

	// --- Stopping the oscillator sets OSF ---
	must(clock.StopOscillator()) // OSCONZ = 1, () → error
	time.Sleep(1 * time.Second)
	must(clock.StartOscillator()) // OSCONZ = 0, () → error
	osf, err := clock.OscillatorStopped()
	must(err)
	fmt.Println("OSF after stop/start:", osf)
	must(clock.SoftReset()) // SWRSTN 0 → 1, () → error
}
