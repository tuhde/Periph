//go:build linux && !tinygo

// MCP7940N demo example — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"sync"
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

func now(clock *rtc.MCP7940NFull) string {
	year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read date/time, () → (year, month, day, weekday, hour, minute, second int, error)
	must(err)
	return fmt.Sprintf("%04d-%02d-%02d %02d:%02d:%02d", year, month, day, hour, minute, second)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.MCP7940NAddress, nil, nil) // Create I2C connection, (bus=1, addr=0x6F) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewMCP7940NFull(conn) // Create MCP7940N Full driver, (conn) → (*MCP7940NFull, error)
	must(err)

	// --- Power-fail time-stamps ---
	// Read them first: writing the weekday register (SetDatetime, EnableBattery)
	// clears PWRFAIL and the stamps.
	if pf, _ := clock.PowerFailed(); pf { // Read PWRFAIL, () → (bool, error)
		down, up, err := clock.ReadPowerFailTimes() // Read time-stamps, () → (powerDown, powerUp, error)
		must(err)
		fmt.Printf("power failed: down %+v up %+v\n", down, up)
	} else {
		fmt.Println("no power failure logged")
	}

	// --- Set the clock and start the oscillator ---
	t := time.Now()
	must(clock.SetDatetime(t.Year(), int(t.Month()), t.Day(), int(t.Weekday()), t.Hour(), t.Minute(), t.Second())) // Write date/time, ST = 1, (year, month, day, weekday, hour, minute, second int) → error
	must(clock.EnableBattery(true))                                                                                // VBATEN = 1: keep time on VBAT, (on bool) → error
	for i := 0; i < 50; i++ {
		if ok, _ := clock.OscillatorRunning(); ok { // Read OSCRUN, () → (bool, error)
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	running, _ := clock.OscillatorRunning()
	fmt.Println("oscillator running:", running)

	// --- The running clock ---
	for i := 0; i < 10; i++ {
		fmt.Println(now(clock))
		time.Sleep(time.Second)
	}

	// --- Two alarms through the interrupt callback ---
	// Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
	_, _, _, _, _, minute, second, err := clock.GetDatetime()
	must(err)
	must(clock.SetAlarm(0, rtc.MCP7940NAlarm{Minute: (minute + 1) % 60, Date: 1, Month: 1, Match: rtc.MCP7940NMatchMinutes})) // Program alarm, (index int, MCP7940NAlarm) → error
	must(clock.SetAlarm(1, rtc.MCP7940NAlarm{Second: (second + 1) % 60, Date: 1, Month: 1, Match: rtc.MCP7940NMatchSeconds}))
	a0, _ := clock.GetAlarm(0) // Decode alarm, (index int) → (MCP7940NAlarm, error)
	fmt.Printf("alarm 0: %+v\n", a0)
	var mu sync.Mutex
	var seen uint8
	must(clock.OnInterrupt(func(flags uint8) { mu.Lock(); seen |= flags; mu.Unlock() })) // Subscribe, (callback func(uint8)) → error
	both := rtc.MCP7940NSourceAlarm0 | rtc.MCP7940NSourceAlarm1
	must(clock.EnableInterrupt(both)) // ALMxEN = 1, SQWEN = 0, (source uint8) → error
	for i := 0; i < 130; i++ {        // up to 65 s
		mu.Lock()
		s := seen
		mu.Unlock()
		if s == both {
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	fmt.Println("alarm 0 fired:", seen&rtc.MCP7940NSourceAlarm0 != 0, "alarm 1 fired:", seen&rtc.MCP7940NSourceAlarm1 != 0)
	must(clock.OffInterrupt())         // Unsubscribe, () → error
	must(clock.DisableInterrupt(both)) // ALMxEN = 0, (source uint8) → error

	// --- Battery-backed SRAM: a counter that survives VCC loss ---
	b, err := clock.ReadSRAM(0, 1) // Read SRAM, (address, length int) → ([]byte, error)
	must(err)
	must(clock.WriteSRAM(0, []byte{b[0] + 1})) // Write SRAM, (address int, data []byte) → error
	fmt.Println("SRAM counter:", b[0]+1)

	// --- Digital trimming ---
	must(clock.SetTrim(10, false)) // +10 ppm (add clocks), (ppm float64, coarse bool) → error
	trim, _ := clock.GetTrim()     // Read trim, () → (float64, error)
	fmt.Printf("trim: %.2f ppm\n", trim)
}
