//go:build linux && !tinygo

// SGP40 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the SGP40 check sequence. Prints
// PASS/FAIL per check and ends with the standard ===DONE: ... === line.
// Exits 0 on full pass, 1 on any failure.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gas"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_BUS:", err)
		os.Exit(2)
	}
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x59"), 0, 8)
	if err != nil {
		fmt.Fprintln(os.Stderr, "I2C_ADDR:", err)
		os.Exit(2)
	}

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil)
	if err != nil {
		fmt.Fprintln(os.Stderr, "connection:", err)
		os.Exit(2)
	}
	defer conn.Close()

	chip, _ := gas.NewSGP40Full(conn)

	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			fmt.Printf("PASS %s\n", label)
			passed++
		} else {
			fmt.Printf("FAIL %s\n", label)
			failed++
		}
	}

	check("init", chip.Init() == nil)
	serial, terr := chip.SerialNumber()
	check("serial_number", terr == nil && serial != 0 && serial < 1<<48)
	ok, terr := chip.SelfTest()
	check("self_test", terr == nil && ok)
	m, terr := chip.Read()
	check("read", terr == nil && m.VOCRaw > 0 && m.VOCRaw < 0xFFFF && m.VOCIndex == 0)
	time.Sleep(time.Second)
	raw, terr := chip.ReadRaw()
	check("read_raw", terr == nil && raw > 0 && raw < 0xFFFF)
	time.Sleep(time.Second)
	raw, terr = chip.ReadRawCompensated(45, 22.5)
	check("read_raw_compensated", terr == nil && raw > 0 && raw < 0xFFFF)
	time.Sleep(time.Second)
	idx, terr := chip.ReadVOCIndex()
	check("read_voc_index", terr == nil && idx >= 0 && idx <= 500)
	chip.SetCompensation(45, 22.5)
	time.Sleep(time.Second)
	m, terr = chip.Read()
	check("set_compensation", terr == nil && m.VOCRaw > 0)
	chip.ClearCompensation()
	chip.ResetAlgorithm()
	idx, terr = chip.ReadVOCIndex()
	check("reset_algorithm", terr == nil && idx == 0)
	time.Sleep(time.Second)
	word, terr := chip.ReadWord(0x3682)
	check("read_word", terr == nil && uint64(word) == serial>>32)
	check("write_command", chip.WriteCommand(0x260F, []byte{0x80, 0x00, 0x66, 0x66}) == nil)
	time.Sleep(50 * time.Millisecond)
	check("heater_off", chip.HeaterOff() == nil)
	time.Sleep(time.Second)
	raw, terr = chip.ReadRaw()
	check("after_heater_off", terr == nil && raw > 0 && raw < 0xFFFF)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)

	if failed > 0 {
		os.Exit(1)
	}
}

func envOr(k, def string) string {
	if v, ok := os.LookupEnv(k); ok {
		return v
	}
	return def
}
