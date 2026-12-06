//go:build tinygo

// 47XXX demo example — TinyGo / Raspberry Pi Pico W.
//
// Uses machine.I2C1 (GP4 = SDA, GP5 = SCL). Power-fail-safe boot counter, 100-record logger, Store/Recall and block protect (47L16/47C16, 2048 bytes).
package main

import (
	"encoding/binary"
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/memory"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 400_000,
	}); err != nil {
		panic(err)
	}

	conn := connection.NewI2CConnectionWithWidth(i2c, 0x50, 2, nil, nil)    // Create SRAM connection, (i2c, addr=0x50, regBytes=2) → (*I2CConnection)
	control := connection.NewI2CConnectionWithWidth(i2c, 0x18, 1, nil, nil) // Create control connection, (i2c, addr=0x18, regBytes=1) → (*I2CConnection)

	chip, err := memory.NewEERAM47XXXFull(conn, 2048, control) // Create 47XXX driver, (connection, size, controlConnection) → (*EERAM47XXXFull, error)
	chk(err)

	// --- Power-fail-safe boot counter ---
	// A 4-byte big-endian counter at 0x000. With Auto-Store enabled and a VCAP
	// capacitor fitted it survives every power cut.
	raw, err := chip.Read(0x0000, 4) // Sequential read, (address, length) → ([]byte, error)
	chk(err)
	counter := binary.BigEndian.Uint32(raw) + 1
	var cbuf [4]byte
	binary.BigEndian.PutUint32(cbuf[:], counter)
	chk(chip.Write(0x0000, cbuf[:])) // Sequential write, (address, data) → error
	fmt.Println("Boot count:", counter)

	// --- STATUS ---
	chk(chip.SetAutoStore(true))    // Enable/disable Auto-Store, (enable bool) → error
	am, err := chip.ArrayModified() // Array modified, () → (bool, error)
	chk(err)
	ase, err := chip.AutoStoreEnabled() // Auto-Store enabled, () → (bool, error)
	chk(err)
	bp, err := chip.BlockProtect() // Get block-protect bits, () → (int, error)
	chk(err)
	ev, err := chip.Event() // Hardware Store seen on HS, () → (bool, error)
	chk(err)
	fmt.Println("AM:", am, "ASE:", ase, "BP:", bp, "EVENT:", ev)

	// --- Logger: 100 records of 16 bytes, back-to-back with no delays ---
	// SRAM has no write cycle, so the records go in at full bus speed.
	const logBase, record, count = 0x0010, 16, 100
	t0 := time.Now()
	rec := make([]byte, record)
	for i := 0; i < count; i++ {
		binary.BigEndian.PutUint32(rec[0:4], uint32(i))
		binary.BigEndian.PutUint32(rec[4:8], counter)
		chk(chip.Write(logBase+i*record, rec)) // Sequential write, (address, data) → error
	}
	dt := time.Since(t0).Seconds()
	fmt.Printf("Logged %d bytes in %.3f s = %d B/s\n", count*record, dt, int(float64(count*record)/dt))

	// --- Store, scramble, Recall ---
	chk(chip.Write(0x0000, cbuf[:])) // Sequential write, (address, data) → error
	chk(chip.Store())                // Software Store SRAM → EEPROM, () → error
	chk(chip.Write(0x0000, []byte{0xFF, 0xFF, 0xFF, 0xFF}))
	chk(chip.Recall()) // Software Recall EEPROM → SRAM, () → error
	raw, err = chip.Read(0x0000, 4)
	chk(err)
	fmt.Println("Counter survived recall:", binary.BigEndian.Uint32(raw) == counter)

	// --- Block protect: upper 1/64 (0x7E0-0x7FF on a 2048-byte part) ---
	last := chip.Size() - 1
	chk(chip.WriteUserByte(last, 0x55)) // Write a single byte, (address, value) → error
	chk(chip.SetBlockProtect(1))        // Set block-protect bits, (bp 0–7) → error
	if err := chip.WriteUserByte(last, 0xAA); err != nil {
		fmt.Println("Protected write NACKed as expected")
	} else {
		fmt.Println("Protected write was accepted (unexpected)")
	}
	b, err := chip.ReadUserByte(last) // Read a single byte, (address) → (byte, error)
	chk(err)
	fmt.Println("Byte unchanged:", b == 0x55)
	chk(chip.SetBlockProtect(0))             // Set block-protect bits, (bp 0–7) → error
	chk(chip.ClearEvent())                   // Clear the EVENT flag, () → error
	chk(chip.Fill(logBase, count*record, 0)) // Fill a range, (address, length, value) → error
	fmt.Println("Done; array size:", chip.Size(), "bytes")
}
