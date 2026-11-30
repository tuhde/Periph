//go:build linux && !tinygo

// MAX31341 complete example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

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

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.MAX31341Address, nil, nil) // Create I2C connection, (bus=1, addr=0x69) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewMAX31341Full(conn) // Create MAX31341 Full driver, (conn) → (*MAX31341Full, error)
	// checks REVID, leaves reset and starts the oscillator if needed
	must(err)

	must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0)) // Write date/time, (year, month, day, weekday, hour, minute, second int) → error
	// one burst, then Set_RTC pulse (10 ms); runs one second later
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime() // Read date/time, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)
	rev, err := clock.Revision() // Read REVID, () → (uint8, error)
	must(err)

	stopped, err := clock.OscillatorStopped() // Read and consume OSF, () → (bool, error)
	// Int_status_reg clears on read; other flags are kept
	must(err)
	must(clock.StopOscillator())  // OSCONZ = 1, () → error
	must(clock.StartOscillator()) // OSCONZ = 0, () → error
	must(clock.SoftReset())       // SWRSTN 0 → 1, () → error

	a1 := rtc.NewMAX31341Alarm() // All fields masked, () → MAX31341Alarm
	a1.Second, a1.Minute, a1.Hour = 30, 0, 12
	must(clock.SetAlarm(1, a1)) // Program alarm, (index int, MAX31341Alarm) → error
	// MAX31341Any fields are masked; also sets A1IE/A2IE
	a2 := rtc.NewMAX31341Alarm()
	a2.Minute, a2.Hour, a2.Day = 0, 7, 1
	must(clock.SetAlarm(2, a2))      // Alarm 2 has no seconds; Day = weekday match, Date = day of month
	alarm1, err := clock.GetAlarm(1) // Decode alarm, (index int) → (MAX31341Alarm, error)
	must(err)
	flag, err := clock.AlarmFlag(1) // Read and consume A1F/A2F, (index int) → (bool, error)
	must(err)
	must(clock.DisableAlarm(2))      // A2IE = 0, (index int) → error
	flags, err := clock.ClearFlags() // Read all flags and drop them, () → (uint8, error)
	must(err)

	must(clock.SetTimer(32, 16, true)) // Countdown, (count 1..255, frequencyHz 1024/256/64/16, repeat bool) → error
	// TIF every 32 / 16 Hz = 2 s
	must(clock.PauseTimer())        // TPAUSE = 1, () → error
	count, err := clock.ReadTimer() // Read Timer_Count, () → (uint8, error)
	must(err)
	must(clock.ResumeTimer()) // TPAUSE = 0, () → error
	must(clock.StopTimer())   // TE = 0, () → error

	must(clock.SetSquareWave(1))    // Square wave on INTB/CLKOUT, (frequencyHz 1/4096/8192/32768, 0 = interrupt output) → error
	must(clock.SetExternalClock(0)) // Sync input on INTA/CLKIN, (frequencyHz 1/50/60/32768, 0 = internal) → error

	must(clock.SetComparator(2.0, false))                  // AIN comparator, (thresholdV 1.3/1.7/2.0/2.2, rising bool) → error
	must(clock.SetPowerManagement(rtc.MAX31341SupplyAuto)) // AIN = backup supply, (supply MAX31341SupplyAuto/VCC/Backup) → error
	// automatic switch-over; analog flag = power fail
	must(clock.SetTrickleCharger(0, false)) // Trickle charger, (resistorKohm 3/6/11, 0 = off, diode bool) → error
	// only enable with a rechargeable cell on AIN
	must(clock.SetDigitalInterruptPolarity(true)) // D1 edge, (rising bool) → error
	must(clock.SetTimeout(true))                  // I²C bus timeout, (enabled bool) → error

	must(clock.EnterDataRetention()) // DATA_RETEN = 1, OSCONZ = 1, () → error
	// 5 nA; clock stops, RAM and registers are kept
	must(clock.ExitDataRetention()) // DATA_RETEN = 0, OSCONZ = 0, () → error

	must(clock.WriteRAM(0, []byte("Periph"))) // Write RAM, (address 0..63, data []byte) → error
	ram, err := clock.ReadRAM(0, 6)           // Read RAM, (address, length int) → ([]byte, error)
	must(err)

	must(clock.OnInterrupt(func(status uint8) { fmt.Printf("interrupt status 0x%02X\n", status) })) // Subscribe, (callback func(uint8)) → error
	// IntPin edge if wired, else a polling goroutine
	must(clock.EnableInterrupt(rtc.MAX31341SourceAlarm1 | rtc.MAX31341SourceTimer)) // Int_en bits + INTCN = 1, (source uint8) → error
	status, err := clock.PollInterrupt()                                            // Read and clear flags, () → (uint8, error)
	must(err)
	must(clock.DisableInterrupt(rtc.MAX31341SourceAlarm1 | rtc.MAX31341SourceTimer)) // Clear Int_en bits, (source uint8) → error
	must(clock.OffInterrupt())                                                       // Unsubscribe, () → error

	fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d weekday %d revision %d osf %v\n", year, month, day, hour, minute, second, weekday, rev, stopped)
	fmt.Printf("alarm1 %+v flag %v flags 0x%02X timer %d ram %q status 0x%02X\n", alarm1, flag, flags, count, ram, status)
}
