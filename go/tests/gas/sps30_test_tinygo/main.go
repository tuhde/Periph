//go:build tinygo

// SPS30 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a SPS30 on I2C1 (GP4 = SDA,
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
	conn := connection.NewI2CConnection(i2c, 0x69, nil, nil)
	chip, _ := gas.NewSPS30Full(conn)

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
	article, terr := chip.ArticleCode()
	check("article_code", terr == nil && len(article) > 0)
	serial, terr := chip.SerialNumber()
	check("serial_number", terr == nil && len(serial) > 0)
	_, terr = chip.GetCleaningInterval()
	check("get_cleaning_interval", terr == nil)
	r, terr := chip.Read()
	check("read", terr == nil && r.PM1_0 >= 0 && r.PM10 <= 1000)
	check("read_order", terr == nil && r.PM1_0 <= r.PM2_5 && r.PM2_5 <= r.PM4_0 && r.PM4_0 <= r.PM10)
	a, terr := chip.ReadAll()
	check("read_all", terr == nil && a.TypicalSizeUM >= 0 && a.TypicalSizeUM <= 10)
	n, terr := chip.ReadNumberConcentration()
	check("read_number_concentration", terr == nil && n.NC0_5 >= 0 && n.NC0_5 <= n.NC1_0 && n.NC1_0 <= n.NC10 && n.NC10 <= 3000)
	ready, terr := chip.DataReady()
	check("data_ready_after_read", terr == nil && !ready)
	time.Sleep(1500 * time.Millisecond)
	ready, terr = chip.DataReady()
	check("data_ready", terr == nil && ready)
	w, terr := chip.ReadWord(0x0202)
	check("read_word", terr == nil && len(w) == 2)
	check("stop", chip.Stop() == nil)
	time.Sleep(1500 * time.Millisecond)
	ready, terr = chip.DataReady()
	check("stopped", terr == nil && !ready)
	check("write_command", chip.WriteCommand(0x0010, []byte{0x03, 0x00}) == nil)
	_, terr = chip.Read()
	check("read_after_write_command", terr == nil)
	check("reset", chip.Reset() == nil)
	check("start", chip.Start() == nil)
	_, terr = chip.Read()
	check("read_after_reset", terr == nil)
	check("stop_end", chip.Stop() == nil)

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
