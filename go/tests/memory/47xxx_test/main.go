//go:build linux && !tinygo

// 47XXX hardware test — Linux host.
//
// Drives every method in the EERAM47XXXFull API and reports PASS/FAIL per
// check. Prints the standard ===DONE: ... === summary line at the end.
// Exits 0 on full pass, 1 on any failure.
package main

import (
	"bytes"
	"fmt"
	"os"
	"strconv"

	"github.com/tuhde/Periph/go/periph/chips/memory"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr64, err := strconv.ParseUint(envOr("I2C_ADDR", "0x50"), 0, 8)
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_ADDR:", err)
		os.Exit(2)
	}
	ADDR := uint8(addr64)

	conn, err := connection.NewI2CConnectionWithWidth(bus, ADDR, 2, nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connection:", err)
		os.Exit(2)
	}
	defer conn.Close()
	control, err := connection.NewI2CConnectionWithWidth(bus, ADDR-0x38, 1, nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "control connection:", err)
		os.Exit(2)
	}
	defer control.Close()

	chip, err := memory.NewEERAM47XXXFull(conn, 512, control)
	if err != nil {
		fmt.Fprintln(os.Stderr, "new:", err)
		os.Exit(2)
	}

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Println("PASS", label)
			passed++
		} else {
			fmt.Println("FAIL", label)
			failed++
		}
	}
	report := func(label string, err error) {
		if err != nil {
			fmt.Printf("%s: %v\n", label, err)
		}
	}

	check("size", chip.Size() == 512)

	report("write_byte", chip.WriteUserByte(0x0010, 0x5A))
	b, err := chip.ReadUserByte(0x0010)
	report("read_byte", err)
	check("write_byte_read_byte_round_trip", b == 0x5A)

	data := make([]byte, 100)
	for i := range data {
		data[i] = byte(i)
	}
	report("write", chip.Write(0x0100, data))
	got, err := chip.Read(0x0100, len(data))
	report("read", err)
	check("chunked_write_read_round_trip", bytes.Equal(got, data))

	report("fill", chip.Fill(0x0100, 100, 0xC3))
	got, err = chip.Read(0x0100, 100)
	report("read fill", err)
	check("fill", bytes.Equal(got, bytes.Repeat([]byte{0xC3}, 100)))

	report("write end", chip.Write(0x01FE, []byte{0x12, 0x34}))
	got, err = chip.Read(0x01FE, 2)
	report("read end", err)
	check("last_bytes_round_trip", bytes.Equal(got, []byte{0x12, 0x34}))

	_, err = chip.Read(0x01FF, 2)
	check("wrap_rejected", err != nil)

	report("set_auto_store", chip.SetAutoStore(true))
	ase, err := chip.AutoStoreEnabled()
	report("auto_store_enabled", err)
	check("auto_store_enabled", ase)
	report("write for AM", chip.WriteUserByte(0x0020, 0x01))
	am, err := chip.ArrayModified()
	report("array_modified", err)
	check("array_modified_after_write", am)
	report("set_block_protect 0", chip.SetBlockProtect(0))
	bp, err := chip.BlockProtect()
	report("block_protect", err)
	check("block_protect_0", bp == 0)
	report("clear_event", chip.ClearEvent())
	ev, err := chip.Event()
	report("event", err)
	check("event_cleared", !ev)

	// Store, scramble, Recall: the stored value must return.
	report("write magic", chip.Write(0x0000, []byte{0xDE, 0xAD, 0xBE, 0xEF}))
	report("store", chip.Store())
	am, err = chip.ArrayModified()
	report("array_modified", err)
	check("array_modified_cleared_by_store", !am)
	report("scramble", chip.Write(0x0000, []byte{0xFF, 0xFF, 0xFF, 0xFF}))
	report("recall", chip.Recall())
	got, err = chip.Read(0x0000, 4)
	report("read recalled", err)
	check("recall_restores_stored_data", bytes.Equal(got, []byte{0xDE, 0xAD, 0xBE, 0xEF}))

	// Block protect: upper 1/64 (0x1F8-0x1FF) NACKs writes.
	report("write 0x1FF", chip.WriteUserByte(0x01FF, 0x11))
	report("set_block_protect 1", chip.SetBlockProtect(1))
	bp, err = chip.BlockProtect()
	report("block_protect", err)
	check("block_protect_1", bp == 1)
	check("protected_write_nacked", chip.WriteUserByte(0x01FF, 0x22) != nil)
	b, err = chip.ReadUserByte(0x01FF)
	report("read protected", err)
	check("protected_byte_unchanged", b == 0x11)
	report("set_block_protect 0", chip.SetBlockProtect(0))

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
	if failed != 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
