//go:build linux && !tinygo

// MCP7940N complete example — Linux host.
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

	conn, err := connection.NewI2CConnection(bus, rtc.MCP7940NAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x6F) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewMCP7940NFull(conn) // Create MCP7940N Full driver, (conn) → (*MCP7940NFull, error)
	must(err)                               // reads RTCSEC/RTCWKDAY; no writes

	failed, err := clock.PowerFailed() // Read PWRFAIL, () → (bool, error)
	must(err)
	down, up, err := clock.ReadPowerFailTimes() // Read time-stamps, () → (powerDown, powerUp MCP7940NPowerFailTime, error)
	must(err)                                   // month, day, hour, minute; zero when PWRFAIL is clear
	must(clock.ClearPowerFail())                // PWRFAIL = 0, () → error
	// also resets the time-stamps

	must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0)) // Write date/time, (year, month, day, weekday, hour, minute, second int) → error
	// 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
	year, month, day, weekday, hour, minute, second, err := clock.GetDatetime() // Read date/time, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)
	leap, err := clock.IsLeapYear() // Read LPYR, () → (bool, error)
	must(err)

	must(clock.EnableBattery(true)) // VBATEN, (on bool) → error
	// without it the clock stops when VCC fails
	must(clock.StopOscillator())              // ST = 0, () → error
	must(clock.StartOscillator())             // ST = 1, () → error
	running, err := clock.OscillatorRunning() // Read OSCRUN, () → (bool, error)
	must(err)

	must(clock.SetAlarm(0, rtc.MCP7940NAlarm{Second: 30, Hour: 12, Weekday: 5, Date: 1, Month: 1, Match: rtc.MCP7940NMatchAll})) // Program alarm, (index int, MCP7940NAlarm) → error
	// clears ALMxIF and sets ALMxEN; Match selects the compared fields
	must(clock.SetAlarm(1, rtc.MCP7940NAlarm{Minute: 15, Date: 1, Month: 1, Match: rtc.MCP7940NMatchMinutes, ActiveHigh: true}))
	// ActiveHigh sets ALMPOL, shared by both alarms
	alarm0, err := clock.GetAlarm(0) // Decode alarm, (index int) → (MCP7940NAlarm, error)
	must(err)
	flag, err := clock.AlarmFlag(0) // Read ALMxIF, (index int) → (bool, error)
	must(err)
	must(clock.ClearAlarmFlag(0)) // ALMxIF = 0, (index int) → error
	must(clock.DisableAlarm(1))   // ALMxEN = 0, (index int) → error

	must(clock.SetSquareWave(1)) // MFP square wave, (frequencyHz int: 1/4096/8192/32768/64, 0 = off) → error
	// clears both alarm enables; 64 = coarse-trim output
	must(clock.SetSquareWave(0))
	must(clock.DisableAlarm(0))
	must(clock.SetOutput(true)) // MFP general-purpose output, (level bool) → error
	// only with SQWEN = 0 and both alarms off

	must(clock.SetTrim(10, false)) // Digital trim, (ppm float64, coarse bool) → error
	// ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
	trim, err := clock.GetTrim() // Read trim, () → (float64, error)
	must(err)
	must(clock.UseExternalClock(false)) // EXTOSC, (on bool) → error

	must(clock.WriteSRAM(0, []byte("Periph"))) // Write SRAM, (address int, data []byte) → error
	sram, err := clock.ReadSRAM(0, 6)          // Read SRAM, (address, length int) → ([]byte, error)
	must(err)

	must(clock.OnInterrupt(func(flags uint8) { fmt.Printf("alarm flags 0x%02X\n", flags) })) // Subscribe, (callback func(uint8)) → error
	// MFP edge per ALMPOL, else 1 s polling goroutine
	both := rtc.MCP7940NSourceAlarm0 | rtc.MCP7940NSourceAlarm1
	must(clock.EnableInterrupt(both))   // ALMxEN = 1, SQWEN = 0, (source uint8) → error
	flags, err := clock.PollInterrupt() // Read and clear alarm flags, () → (uint8, error)
	must(err)
	must(clock.DisableInterrupt(both)) // ALMxEN = 0, (source uint8) → error
	must(clock.OffInterrupt())         // Unsubscribe, () → error

	fmt.Println("power failed", failed, "down", down, "up", up)
	fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d weekday %d leap %v running %v\n", year, month, day, hour, minute, second, weekday, leap, running)
	fmt.Printf("alarm0 %+v flag %v trim %.2f ppm sram %s flags 0x%02X\n", alarm0, flag, trim, sram, flags)
}
