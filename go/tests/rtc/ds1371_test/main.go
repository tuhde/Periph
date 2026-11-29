//go:build linux && !tinygo

// DS1371 hardware test — Linux host.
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

var passed, failed int

func check(label string, cond bool) {
	if cond {
		fmt.Println("PASS", label)
		passed++
	} else {
		fmt.Println("FAIL", label)
		failed++
	}
}

func must(err error) {
	if err != nil {
		fmt.Fprintln(os.Stderr, "error:", err)
		os.Exit(2)
	}
}

func done() {
	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed > 0 {
		os.Exit(1)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)

	conn, err := connection.NewI2CConnection(bus, rtc.DS1371Address, nil, nil)
	must(err)
	defer conn.Close()
	clock, err := rtc.NewDS1371Minimal(conn)
	check("construct_minimal", err == nil)
	if err != nil {
		done()
		return
	}
	must(clock.SetSeconds(1798761600))
	seconds, err := clock.GetSeconds()
	check("seconds_roundtrip", err == nil && seconds >= 1798761600 && seconds <= 1798761602)
	must(clock.SetDatetime(2027, 1, 1, 5, 12, 0, 0))
	year, month, day, weekday, hour, minute, _, err := clock.GetDatetime()
	check("datetime_roundtrip_date", err == nil && year == 2027 && month == 1 && day == 1 && weekday == 5)
	check("datetime_roundtrip_time", err == nil && hour == 12 && minute == 0)

	full, err := rtc.NewDS1371Full(conn)
	check("construct_full", err == nil)
	if err != nil {
		done()
		return
	}
	stopped, err := full.OscillatorStopped()
	check("oscillator_running_after_set", err == nil && !stopped)

	must(full.SetSquareWave(1))
	control, err := full.GetControl()
	check("square_wave_1hz", err == nil && control&0x0E == 0x00)

	must(full.DisableAlarm())
	must(full.WriteRAM([]byte{0x12, 0x34, 0x56}))
	ram, err := full.ReadRAM()
	check("ram_roundtrip", err == nil && len(ram) == 3 && ram[0] == 0x12 && ram[1] == 0x34 && ram[2] == 0x56)

	must(full.SetAlarm(1, true))
	control, err = full.GetControl()
	check("alarm_control_bits", err == nil && control&0x69 == 0x49)
	time.Sleep(2200 * time.Millisecond)
	af, err := full.AlarmFlag()
	check("alarm_flag_set", err == nil && af)
	must(full.ClearAlarmFlag())
	must(full.DisableInterrupt(rtc.DS1371SourceAlarm))
	af, err = full.AlarmFlag()
	check("alarm_flag_cleared", err == nil && !af)

	done()
}
