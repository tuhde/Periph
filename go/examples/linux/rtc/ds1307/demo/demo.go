//go:build linux && !tinygo

// DS1307 demo example — Linux host.
//
// A battery-backed clock with a scratch-pad RAM: checks whether the clock holds a valid time
// and sets a fixed date and time if it was halted, prints the time every second for 10 s,
// switches to 12-hour mode and back, halts and restarts the oscillator, outputs a 1 Hz square
// wave and then a static high/low level on SQW/OUT, stores a short message in the
// battery-backed RAM and reads it back, and finally invites you to cycle the main supply to see
// that time and RAM survive on the backup cell (only with --battery).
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

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.DS1307Address, nil, nil) // Create I2C connection, (bus=1, addr=0x68) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	clock, err := rtc.NewDS1307Full(conn) // Create DS1307 Full driver, (conn) → (*DS1307Full, error)
	must(err)
	battery := len(os.Args) > 1 && os.Args[1] == "--battery"

	show := func() {
		year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
		must(err)
		fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d\n", year, month, day, hour, minute, second)
	}

	// --- Is the stored time valid? ---
	// A fresh chip (or one whose backup cell was missing) powers up with CH = 1: the oscillator
	// is stopped and the time is meaningless. SetDatetime writes all seven registers in one
	// transaction and clears CH, starting the clock.
	valid, err := clock.Valid() // Query time validity, () → (bool, error)
	must(err)
	if !valid {
		must(clock.SetDatetime(2026, 11, 29, 7, 12, 0, 0)) // Set clock/calendar, (year, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → error
		fmt.Println("clock was halted: set to 2026-11-29 12:00:00")
	}
	running, err := clock.IsRunning() // Query oscillator, () → (bool, error)
	must(err)
	fmt.Println("running:", running)

	// --- Watch it tick ---
	for i := 0; i < 10; i++ {
		show()
		time.Sleep(time.Second)
	}

	// --- 12-hour mode ---
	// The chip can count in 12-hour AM/PM format; the driver still returns 0–23, so only the
	// raw HOURS register changes (bit 6 = 12-hour, bit 5 = PM).
	must(clock.SetHourMode(true))   // Select 12/24-hour mode, (hour12 bool) → error
	h, m, s, err := clock.GetTime() // Read the time, () → (hour, minute, second int, error)
	must(err)
	fmt.Printf("12-hour mode, time %02d:%02d:%02d\n", h, m, s)
	must(clock.SetHourMode(false)) // Back to 24-hour mode, (hour12 bool) → error

	// --- Halt and restart ---
	// While halted (CH = 1) the time stands still and the backup current drops.
	must(clock.Halt()) // Stop the oscillator, () → error
	_, _, before, err := clock.GetTime()
	must(err)
	time.Sleep(2 * time.Second)
	_, _, after, err := clock.GetTime()
	must(err)
	fmt.Printf("halted for 2 s: second %d -> %d\n", before, after)
	must(clock.Start()) // Start the oscillator, () → error

	// --- Correct the time and date separately ---
	h, m, _, err = clock.GetTime()
	must(err)
	must(clock.SetTime(h, m, 0))         // Set the time, (hour, minute, second) → error
	must(clock.SetDate(2026, 11, 29, 7)) // Set the date, (year, month, day, weekday) → error
	y, mo, d, wd, err := clock.GetDate() // Read the date, () → (year, month, day, weekday int, error)
	must(err)
	fmt.Printf("date: %04d-%02d-%02d weekday %d\n", y, mo, d, wd)

	// --- SQW/OUT ---
	// Connect an LED (with resistor) or a scope to SQW/OUT with a pull-up. At 1 Hz the LED
	// blinks; the clock registers update on its falling edge.
	must(clock.SetSquareWave(1))       // Enable square wave, (frequencyHz 1|4096|8192|32768|0=off) → error
	control, err := clock.GetControl() // Read CONTROL, () → (uint8, error)
	must(err)
	fmt.Printf("1 Hz square wave for 5 s, CONTROL=0x%02X\n", control)
	time.Sleep(5 * time.Second)
	must(clock.SetOutput(false)) // Drive SQW/OUT as a level, (level bool) → error
	fmt.Println("static low for 2 s")
	time.Sleep(2 * time.Second)
	must(clock.SetOutput(true))
	control, err = clock.GetControl()
	must(err)
	fmt.Printf("static high (released), CONTROL=0x%02X\n", control)

	// --- Battery-backed RAM ---
	// 56 bytes survive a power loss as long as the backup cell is fitted.
	must(clock.WriteRAM(0, []byte("hello DS1307"))) // Write battery-backed RAM, (address 0–55, data []byte) → error
	text, err := clock.ReadRAM(0, 12)               // Read battery-backed RAM, (address 0–55, length) → ([]byte, error)
	must(err)
	fmt.Printf("RAM: %s\n", text)

	// --- Power cycle (only with a backup cell) ---
	// Manual step: remove the 5 V supply for a few seconds while the 3 V cell on VBAT stays
	// connected, then restore it. Time keeps running and the RAM keeps the message.
	if battery {
		fmt.Println("remove VCC briefly now, then restore it ...")
		time.Sleep(15 * time.Second)
		show()
		text, err = clock.ReadRAM(0, 12)
		must(err)
		fmt.Printf("RAM after power cycle: %s\n", text)
	}
}
