//go:build tinygo

// PCF8573 minimal example — TinyGo (Raspberry Pi Pico W).
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/rtc"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz})         // the PCF8573 is a 100 kHz part
	conn := connection.NewI2CConnection(machine.I2C0, rtc.PCF8573Address, nil, nil) // Create I2C connection, (i2c, addr=0x68) → *I2CConnection
	defer conn.Close()

	clock := rtc.NewPCF8573Minimal(conn) // Create PCF8573 driver, (conn) → *PCF8573Minimal

	for i := 0; i < 10; i++ {
		t, err := clock.GetTime() // Read the clock, () → (PCF8573Time{Month, Day, Hour, Minute}, error)
		must(err)
		fmt.Printf("%02d-%02d %02d:%02d\n", t.Month, t.Day, t.Hour, t.Minute)
		time.Sleep(1 * time.Second)
	}
}
