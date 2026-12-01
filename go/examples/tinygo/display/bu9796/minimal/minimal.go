//go:build tinygo

// BU9796 minimal example — TinyGo (Raspberry Pi Pico W).
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz})
	conn := connection.NewI2CConnection(machine.I2C0, display.BU9796Address, nil, nil) // Create I2C connection, (i2c, addr=0x3E) → *I2CConnection
	defer conn.Close()

	lcd := display.NewBU9796Minimal(conn) // Create BU9796 driver, (conn) → *BU9796Minimal
	must(lcd.Init())                      // Run start sequence, () → error

	for seg := 0; seg < display.BU9796Segments; seg++ {
		must(lcd.SetSegment(seg, 0, true)) // Set one segment, (seg 0–14, com 0–7, on bool) → error
		fmt.Printf("segment %d on\n", seg)
		time.Sleep(200 * time.Millisecond)
	}
	must(lcd.Clear()) // Clear all segments, () → error
}
