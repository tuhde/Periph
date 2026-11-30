//go:build tinygo

// VEML6070 complete example — TinyGo / Raspberry Pi Pico W.
//
// Calls every VEML6070Full method once.
package main

import (
	"fmt"
	"machine"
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
	i2c := machine.I2C1
	chk(i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}))

	conn := connection.NewI2CConnection(i2c, 0x38, nil, nil)    // Create I2C connection, (i2c, addr=0x38) → *I2CConnection
	connMSB := connection.NewI2CConnection(i2c, 0x39, nil, nil) // Create I2C connection, (i2c, addr=0x39) → *I2CConnection
	ara := connection.NewI2CConnection(i2c, 0x18, nil, nil)     // Create I2C connection, (i2c, addr=0x18) → *I2CConnection

	chip := light.NewVEML6070Full(conn, connMSB, ara) // Create VEML6070 driver, (conn, connMSB, ara) → *VEML6070Full
	// ara may be nil; only PollInterrupt needs it
	chk(chip.Init()) // Clear ACK, start at 1T, () → error
	// reads the ARA, then writes command 0x06

	refresh, err := chip.RefreshTime(300) // Refresh time, (rsetKohm) → (float32 s, error)
	chk(err)                              // RSET / 2.4 ms x IT factor
	fmt.Printf("refresh time %.3f s\n", refresh)
	time.Sleep(200 * time.Millisecond)
	steps, err := chip.ReadUva() // Read UVA, () → (uint16 steps, error)
	chk(err)                     // MSB from 0x39, then LSB from 0x38
	fmt.Printf("UVA %d steps\n", steps)
	irradiance, err := chip.ReadIrradiance(300) // Read irradiance, (rsetKohm) → (float32 W/m², error)
	chk(err)                                    // 0.05 W/m² per step at 100 ms refresh
	fmt.Printf("irradiance %.3f W/m2\n", irradiance)

	chk(chip.SetIntegrationTime(2))                                  // Set integration time, (factor 0.5|1|2|4) → error
	fmt.Printf("integration time %v T\n", chip.GetIntegrationTime()) // Get integration time, () → float32
	// from the shadow command (no read-back)
	fmt.Printf("command 0x%02X\n", chip.Command()) // Last command byte, () → byte
	// 0x0A at 2T

	chk(chip.Shutdown()) // Enter shutdown, () → error
	// 1 µA, SD = 1
	chk(chip.Wake()) // Leave shutdown, () → error
	// wait one refresh time before reading

	chk(chip.SetAck(true, 145)) // Configure ACK, (enabled, thresholdSteps 102|145) → error
	chk(chip.SetAck(false, 102))

	chk(chip.OnInterrupt(onAck)) // Subscribe, (callback) → error
	// ACK pin edge, or a polling goroutine reading the ARA
	chk(chip.EnableInterrupt(102))      // Enable ACK, (thresholdSteps) → error
	status, err := chip.PollInterrupt() // Read the ARA, () → (uint8, error)
	chk(err)                            // 1 if the sensor was alerting (releases ACK), 0 otherwise
	fmt.Printf("ARA %d\n", status)
	chk(chip.DisableInterrupt()) // Disable ACK, () → error
	chk(chip.OffInterrupt())     // Unsubscribe, () → error
}
