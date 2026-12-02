//go:build linux && !tinygo

// SGP40 demo example — Linux host.
//
// VOC index monitor: identity and self-test, 90 s of 1 Hz measurements (the index is 0 during the
// 45 s blackout), live humidity/temperature compensation, a VOC event, heater off, algorithm
// reset, raw command access and the general-call soft reset (skipped on shared buses).
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gas"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

var _ = fmt.Sprint
var _ = time.Second

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	chk(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x59"), 0, 8)
	chk(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x59) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()

	chip, err := gas.NewSGP40Full(conn) // Create SGP40 driver, (connection) → (*SGP40Full, error)
	chk(err)
	chk(chip.Init()) // Read serial number, () → error

	// --- Identity and self-test ---
	serial, err := chip.SerialNumber() // Serial number, () → (uint64, error)
	fmt.Printf("serial %012x %v\n", serial, err)
	passed, err := chip.SelfTest() // Self-test (320 ms), () → (bool, error)
	fmt.Println("self-test passed:", passed, err)

	// run samples once per second; the Gas Index Algorithm assumes that cadence.
	run := func(seconds int, note string) {
		fmt.Printf("--- %s ---\n", note)
		start := time.Now()
		for second := 0; second < seconds; second++ {
			r, err := chip.Read() // Measure VOC signal, () → (SGP40Measurement {VOCRaw, VOCIndex}, error)
			if err != nil {
				fmt.Println("read failed:", err)
			} else if second%5 == 0 {
				fmt.Printf("%3d s  raw %5d  VOC index %3d\n", second, r.VOCRaw, r.VOCIndex)
			}
			time.Sleep(time.Until(start.Add(time.Duration(second+1) * time.Second)))
		}
	}

	// --- VOC index monitor ---
	// The VOC Index stays 0 during the 45 s blackout, then settles around 100 in clean indoor air.
	run(90, "default compensation (50 %RH, 25 C)")

	// --- Live compensation ---
	// Feed the values of a humidity sensor (fixed numbers here) for accurate results.
	chip.SetCompensation(40, 22)                 // Store compensation, (humidityRH, temperatureC) → void
	fmt.Println(chip.ReadRaw())                  // Raw signal, () → (uint16 ticks, error)
	fmt.Println(chip.ReadRawCompensated(60, 24)) // Raw signal with explicit values, (humidityRH, temperatureC) → (uint16 ticks, error)
	fmt.Println(chip.ReadVOCIndex())             // VOC Index, () → (int, error)

	// --- VOC event ---
	// Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops and the VOC Index rises above 100.
	run(30, "VOC event: bring a marker pen near the sensor")

	// --- Back to defaults, heater off and on ---
	chip.ClearCompensation() // Default compensation, () → void
	chk(chip.HeaterOff())    // Heater off, () → error
	time.Sleep(2 * time.Second)
	fmt.Println("after heater off, the next read restarts the hotplate:")
	fmt.Println(chip.Read()) // Measure VOC signal, () → (SGP40Measurement, error)

	// --- Algorithm reset ---
	chip.ResetAlgorithm() // Reset the algorithm, () → void
	run(50, "after ResetAlgorithm: the blackout restarts (index 0 for 45 s)")

	// --- Raw command access ---
	fmt.Println(chip.ReadWord(0x3682))  // Raw read, (command) → (uint16, error)
	chk(chip.WriteCommand(0x3615, nil)) // Raw write, (command, data) → error
	fmt.Println("heater switched off via WriteCommand")

	// --- Soft reset ---
	// The general-call reset reaches every device on the bus that supports the general call, so it is
	// skipped unless the SGP40 has its own bus:
	// chk(chip.SoftReset(generalCall)) // General-call soft reset, (generalCall) → error
	fmt.Println("soft reset skipped (shared bus)")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
