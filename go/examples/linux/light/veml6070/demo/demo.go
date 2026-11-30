//go:build linux && !tinygo

// VEML6070 demo example — Linux host.
//
// UVA monitor: refresh time, UVA and irradiance for 20 s, integration-time sweep,
// shutdown/wake and the ACK output with ARA polling and callbacks.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/light"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

func onAck(status uint8) {
	fmt.Printf("  ACK callback %d\n", status)
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	chk(err)

	conn, err := connection.NewI2CConnection(bus, 0x38, nil, nil) // Create I2C connection, (bus=1, addr=0x38) → (*I2CConnection, error)
	chk(err)
	defer conn.Close()
	connMSB, err := connection.NewI2CConnection(bus, 0x39, nil, nil) // Create I2C connection, (bus=1, addr=0x39) → (*I2CConnection, error)
	chk(err)
	defer connMSB.Close()
	ara, err := connection.NewI2CConnection(bus, 0x18, nil, nil) // Create I2C connection, (bus=1, addr=0x18) → (*I2CConnection, error)
	chk(err)
	defer ara.Close()

	const rsetKohm = 300 // resistor on the RSET pin of the board

	chip := light.NewVEML6070Full(conn, connMSB, ara) // Create VEML6070 driver, (conn, connMSB, ara) → *VEML6070Full
	chk(chip.Init())                                  // Clear ACK, start at 1T, () → error

	// --- UVA monitor -----------------------------------------------------
	// Refresh time for the configured RSET
	period, err := chip.RefreshTime(rsetKohm) // Refresh time, (rsetKohm) → (float32 s, error)
	chk(err)
	periodDur := time.Duration(period * float32(time.Second))
	fmt.Printf("refresh time %.1f ms at RSET %d kOhm\n", period*1000, rsetKohm)

	// UVA steps and irradiance every refresh period for 20 s
	for end := time.Now().Add(20 * time.Second); time.Now().Before(end); {
		time.Sleep(periodDur)
		steps, err := chip.ReadUva() // Read UVA, () → (uint16 steps, error)
		chk(err)
		fmt.Printf("%5d steps  %.3f W/m2\n", steps, float32(steps)*0.05*100/(period*1000))
	}
	time.Sleep(periodDur)
	irradiance, err := chip.ReadIrradiance(rsetKohm) // Read irradiance, (rsetKohm) → (float32 W/m², error)
	chk(err)
	fmt.Printf("irradiance %.3f W/m2\n", irradiance)

	// Step through the integration times: the count scales with the time
	for _, factor := range []float32{0.5, 1, 2, 4} {
		chk(chip.SetIntegrationTime(factor)) // Set integration time, (factor) → error
		r, _ := chip.RefreshTime(rsetKohm)
		time.Sleep(time.Duration(2 * r * float32(time.Second))) // discard the sample in progress
		steps, err := chip.ReadUva()
		chk(err)
		fmt.Printf("IT %vT (cmd 0x%02X): %d steps\n", chip.GetIntegrationTime(), chip.Command(), steps)
	}
	chk(chip.SetIntegrationTime(1))

	// Shutdown and wake
	chk(chip.Shutdown())                                  // Enter shutdown, () → error
	fmt.Printf("shut down, cmd 0x%02X\n", chip.Command()) // Last command byte, () → byte
	time.Sleep(time.Second)
	chk(chip.Wake()) // Leave shutdown, () → error
	time.Sleep(periodDur)
	steps, err := chip.ReadUva()
	chk(err)
	fmt.Printf("awake: %d steps\n", steps)

	// ACK output at 102 steps: hold a UV source near the sensor
	chk(chip.SetAck(true, 145))    // Configure ACK, (enabled, thresholdSteps) → error
	chk(chip.EnableInterrupt(102)) // Enable ACK, (thresholdSteps) → error
	for i := 0; i < 20; i++ {      // 10 s of explicit ARA reads
		time.Sleep(500 * time.Millisecond)
		steps, err := chip.ReadUva()
		chk(err)
		status, err := chip.PollInterrupt() // Read the ARA, () → (uint8, error)
		chk(err)
		fmt.Printf("%5d steps  ARA %d\n", steps, status)
	}
	chk(chip.OnInterrupt(onAck)) // Subscribe, (callback) → error
	time.Sleep(10 * time.Second) // 10 s of callbacks
	chk(chip.OffInterrupt())     // Unsubscribe, () → error
	chk(chip.DisableInterrupt()) // Disable ACK, () → error
	fmt.Println("done")
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
