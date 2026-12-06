//go:build linux && !tinygo

// FXAS21002C hardware test — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/gyroscope"
	"github.com/tuhde/Periph/go/periph/connection"
)

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x20"), 0, 8)
	must(err)
	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x20) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	gyro, err := gyroscope.NewFXAS21002CFull(conn)
	if err != nil {
		panic(err)
	}

	fmt.Println("=== FXAS21002C Go Linux Test ===")
	passed, failed := 0, 0
	check := func(label string, ok bool) {
		if ok {
			fmt.Println("PASS", label)
			passed++
		} else {
			fmt.Println("FAIL", label)
			failed++
		}
	}

	x, y, z, err := gyro.Gyro()
	check("gyro() returns valid floats", err == nil && x == x && y == y && z == z)
	check("gyro() at rest below 1 rad/s", x > -1 && x < 1 && y > -1 && y < 1 && z > -1 && z < 1)
	who, err := gyro.WhoAmI()
	check("WhoAmI() == 0xD7", err == nil && who == 0xD7)
	check("Configure()", gyro.Configure(200, 500, 0, false) == nil)
	check("SetHighPass()", gyro.SetHighPass(true, 1) == nil)
	check("SetFifo(circular)", gyro.SetFifo(gyroscope.FXAS21002CFifoCircular, 10) == nil)
	_, err = gyro.FifoCount()
	check("FifoCount()", err == nil)
	_, err = gyro.ReadFifo()
	check("ReadFifo()", err == nil)
	check("SetFifo(off)", gyro.SetFifo(gyroscope.FXAS21002CFifoOff, 0) == nil)
	_, _, _, err = gyro.GyroRaw()
	check("GyroRaw()", err == nil)
	_, err = gyro.Temperature()
	check("Temperature()", err == nil)
	_, err = gyro.DataReady()
	check("DataReady()", err == nil)
	check("SetMode(standby)", gyro.SetMode(gyroscope.FXAS21002CModeStandby) == nil)
	check("SetMode(active)", gyro.SetMode(gyroscope.FXAS21002CModeActive) == nil)

	fmt.Printf("\n=== DONE: %d passed, %d failed ===\n", passed, failed)
	if failed != 0 {
		panic("tests failed")
	}
}
