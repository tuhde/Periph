//go:build tinygo

// SGP40 complete example — TinyGo / Raspberry Pi Pico W.
//
// Calls every SGP40Full method once.
package main

import (
	"fmt"
	"machine"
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
	i2c := machine.I2C1
	chk(i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}))

	conn := connection.NewI2CConnection(i2c, 0x59, nil, nil) // Create I2C connection, (i2c, addr=0x59) → (*I2CConnection)

	chip, err := gas.NewSGP40Full(conn) // Create SGP40 driver, (connection) → (*SGP40Full, error)
	chk(err)
	// The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
	chk(chip.Init()) // Read serial number, () → error
	// No measurement is started; the hotplate starts with the first read.

	serial, err := chip.SerialNumber() // Serial number, () → (uint64, error)
	// Command 0x3682, three CRC-checked words.
	fmt.Printf("serial %012x %v\n", serial, err)
	passed, err := chip.SelfTest() // Self-test, () → (bool, error)
	// Command 0x280E, 320 ms; true if the result byte is 0xD4.
	fmt.Println("self-test passed:", passed, err)
	fmt.Println(chip.Read()) // Measure VOC signal, () → (SGP40Measurement {VOCRaw, VOCIndex}, error)
	// Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
	fmt.Println(chip.ReadRaw()) // Raw signal, () → (uint16 ticks, error)
	// One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
	fmt.Println(chip.ReadRawCompensated(45, 22.5)) // Raw signal with live compensation, (humidityRH, temperatureC) → (uint16 ticks, error)
	// Humidity and temperature are converted to ticks with CRC.
	fmt.Println(chip.ReadVOCIndex()) // VOC Index, () → (int, error)
	// One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
	fmt.Println(chip.ReadVOCIndexCompensated(45, 22.5)) // VOC Index with live compensation, (humidityRH, temperatureC) → (int, error)
	chip.SetCompensation(45, 22.5)                      // Store compensation, (humidityRH, temperatureC) → void
	// Used by later Read / ReadRaw / ReadVOCIndex calls.
	chip.ClearCompensation() // Default compensation, () → void
	chip.ResetAlgorithm()    // Reset the algorithm, () → void
	// Drops the learned baseline; the 45 s blackout restarts.
	chk(chip.HeaterOff()) // Heater off, () → error
	// Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
	fmt.Println(chip.ReadWord(0x3682)) // Raw read, (command) → (uint16, error)
	// Writes the command, waits 30 ms, reads one CRC-checked word.
	chk(chip.WriteCommand(0x260F, []byte{0x80, 0x00, 0x66, 0x66})) // Raw write, (command, data) → error
	// The driver appends a CRC to every parameter word.
	// chk(chip.SoftReset(generalCall)) // General-call soft reset, (generalCall) → error
	// generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
}
