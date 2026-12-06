//go:build linux && !tinygo

// 47XXX complete example — Linux host.
//
// Exercises every method of EERAM47XXXFull.
package main

import (
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/memory"
	"github.com/tuhde/Periph/go/periph/connection"
)

func chk(err error) {
	if err != nil {
		panic(err)
	}
}

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		panic(err)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x50"), 0, 8)
	if err != nil {
		panic(err)
	}

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create SRAM connection, (bus=1, addr=0x50, regBytes=2) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer conn.Close()
	control, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr)-0x38, 1, nil, nil) // Create control connection, (bus=1, addr=0x18, regBytes=1) → (*I2CConnection, error)
	if err != nil {
		panic(err)
	}
	defer control.Close()

	chip, err := memory.NewEERAM47XXXFull(conn, 512, control) // Create 47XXX driver, (connection, size, controlConnection) → (*EERAM47XXXFull, error)
	chk(err)

	fmt.Println("Size:", chip.Size(), "bytes") // Get array size, () → int

	chk(chip.SetMaxChunk(16))                 // Set max bytes per bus transaction, (n=30) → error
	fmt.Println("MaxChunk:", chip.MaxChunk()) // Get max bytes per bus transaction, () → int

	chk(chip.WriteUserByte(0x0010, 0xA5)) // Write a single byte, (address 0–size-1, value 0–255) → error
	// no write cycle, no polling
	b, err := chip.ReadUserByte(0x0010) // Read a single byte, (address 0–size-1) → (byte, error)
	chk(err)
	fmt.Printf("Byte: 0x%02X\n", b)

	block := make([]byte, 40)
	for i := range block {
		block[i] = byte(i)
	}
	chk(chip.Write(0x0100, block)) // Sequential write, (address, data) → error
	// split into MaxChunk-byte transactions
	got, err := chip.Read(0x0100, 40) // Sequential read, (address, length) → ([]byte, error)
	chk(err)
	fmt.Printf("Block: %x\n", got)

	chk(chip.Fill(0x0100, 40, 0xFF)) // Fill a range, (address, length, value) → error
	got, err = chip.Read(0x0100, 8)
	chk(err)
	fmt.Printf("After fill: %x\n", got)

	status, err := chip.ReadStatus() // Read the STATUS register, () → (byte, error)
	chk(err)
	fmt.Printf("STATUS: 0x%02X\n", status)
	am, err := chip.ArrayModified() // Array modified since last Store/Recall, () → (bool, error)
	chk(err)
	ase, err := chip.AutoStoreEnabled() // Auto-Store enabled, () → (bool, error)
	chk(err)
	fmt.Println("AM:", am, "ASE:", ase)
	chk(chip.SetAutoStore(true)) // Enable/disable Auto-Store, (enable bool) → error
	// non-volatile; waits TWC (1 ms)
	ev, err := chip.Event() // Hardware Store seen on HS, () → (bool, error)
	chk(err)
	fmt.Println("EVENT:", ev)
	chk(chip.ClearEvent())         // Clear the EVENT flag, () → error
	bp, err := chip.BlockProtect() // Get block-protect bits, () → (int, error)
	chk(err)
	fmt.Println("BP:", bp)
	chk(chip.SetBlockProtect(0)) // Set block-protect bits, (bp 0–7) → error
	// 1 = upper 1/64 … 7 = whole array

	chk(chip.Store()) // Software Store SRAM → EEPROM, () → error
	// waits TSTORE (8 ms / 25 ms)
	chk(chip.Recall()) // Software Recall EEPROM → SRAM, () → error
	// waits TRECALL (2 ms / 5 ms)
	got, err = chip.Read(0x0100, 8)
	chk(err)
	fmt.Printf("Recalled: %x\n", got)
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
