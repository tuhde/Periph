//go:build linux && !tinygo

// SGP30 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the SGP30 check sequence. Prints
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x58"), 0, 8)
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
