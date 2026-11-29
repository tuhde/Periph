//go:build tinygo

// DS1307 minimal example — TinyGo (Raspberry Pi Pico W).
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
	machine.I2C0.Configure(machine.I2CConfig{Frequency: 100 * machine.KHz})        // DS1307: standard mode only
	conn := connection.NewI2CConnection(machine.I2C0, rtc.DS1307Address, nil, nil) // Create I2C connection, (i2c, addr=0x68) → *I2CConnection
	defer conn.Close()

	clock, err := rtc.NewDS1307Minimal(conn) // Create DS1307 driver, (conn) → (*DS1307Minimal, error)
	must(err)

	for i := 0; i < 10; i++ {
		year, month, day, _, hour, minute, second, err := clock.GetDatetime() // Read clock/calendar, () → (year, month, day, weekday, hour, minute, second int, error)
		must(err)
		fmt.Printf("%04d-%02d-%02d %02d:%02d:%02d\n", year, month, day, hour, minute, second)
		time.Sleep(1 * time.Second)
	}
}
