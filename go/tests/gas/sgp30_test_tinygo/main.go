//go:build tinygo

// SGP30 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a SGP30 on I2C1 (GP4 = SDA,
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
	conn := connection.NewI2CConnection(i2c, 0x58, nil, nil)
	chip, _ := gas.NewSGP30Full(conn)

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
	serial, terr := chip.SerialID()
	check("serial_id", terr == nil && serial != 0 && serial < 1<<48)
	features, terr := chip.FeatureSet()
	check("feature_set", terr == nil && features&0xF000 == 0)
	ok, terr := chip.SelfTest()
	check("self_test", terr == nil && ok)
	check("init_air_quality", chip.InitAirQuality() == nil)
	m, terr := chip.Read()
	check("read_init_phase", terr == nil && m.CO2eqPpm == 400 && m.TVOCPpb == 0)
	time.Sleep(time.Second)
	co2eq, terr := chip.ReadCO2eq()
	check("read_co2eq", terr == nil && co2eq >= 400 && co2eq <= 60000)
	time.Sleep(time.Second)
	tvoc, terr := chip.ReadTVOC()
	check("read_tvoc", terr == nil && tvoc <= 60000)
	h2, ethanol, terr := chip.ReadRaw()
	check("read_raw", terr == nil && h2 > 0 && h2 < 0xFFFF && ethanol > 0 && ethanol < 0xFFFF)
	co2eqBase, tvocBase, terr := chip.GetBaseline()
	check("get_baseline", terr == nil)
	readOK := func() bool { _, e := chip.Read(); return e == nil }
	check("set_baseline", chip.SetBaseline(co2eqBase, tvocBase) == nil && readOK())
	check("set_humidity", chip.SetHumidity(11.57) == nil)
	ah, terr := chip.SetHumidityFromRH(50, 25)
	check("set_humidity_from_rh", terr == nil && ah > 11 && ah < 12)
	word, terr := chip.ReadWord(0x202F)
	check("read_word", terr == nil && word == features)
	check("write_command", chip.WriteCommand(0x2061, []byte{0x0B, 0x92}) == nil && readOK())

	fmt.Printf("===DONE: %d passed, %d failed===\n", passed, failed)
}
