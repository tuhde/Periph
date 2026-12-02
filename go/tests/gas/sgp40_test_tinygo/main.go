//go:build tinygo

// SGP40 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a SGP40 on I2C1 (GP4 = SDA,
// GP5 = SCL). Prints PASS/FAIL per check and ends with the
// standard ===DONE: ... === line.
package main

import (
	"fmt"
	"machine"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/gas"
	"github.com/tuhde/Periph/go/periph/connection"
)

func main() {
	i2c := machine.I2C1
	if err := i2c.Configure(machine.I2CConfig{
		SDA:       machine.GP4,
		SCL:       machine.GP5,
		Frequency: 100_000,
	}); err != nil {
		fmt.Printf("FAIL i2c_configure: %v\n", err)
		fmt.Println("===DONE: 0 passed, 1 failed===")
		return
	}
	conn := connection.NewI2CConnection(i2c, 0x59, nil, nil)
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
}
