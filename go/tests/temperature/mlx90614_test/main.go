//go:build linux && !tinygo

// MLX90614 hardware test — Linux host.
package main

import (
	"fmt"
	"os"
	"strconv"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/temperature"
	"github.com/tuhde/Periph/go/periph/connection"
)

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func must(err error) {
	if err != nil {
		panic(err)
	}
}

func report(label string, v float32) { fmt.Printf("%s %.2f\n", label, v) }

func show(label string, v uint64) { fmt.Printf("%s 0x%X\n", label, v) }

func sleep(ms int) { time.Sleep(time.Duration(ms) * time.Millisecond) }

func main() {
	bus, err := strconv.Atoi(envOr("I2C_BUS", "1"))
	must(err)
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x5A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnection(bus, uint8(addr), nil, nil) // Create I2C connection, (bus=1, addr=0x5A) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	m := temperature.NewMLX90614Minimal(conn, uint8(addr))
	s := temperature.NewMLX90614Full(conn, uint8(addr), nil)
	passed, failed := 0, 0
	check := func(label string, cond bool) {
		if cond {
			println("PASS", label)
			passed++
		} else {
			println("FAIL", label)
			failed++
		}
	}
	sleep(300)

	obj, err := m.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
	must(err)
	check("object_plausible", obj >= -70 && obj <= 380)
	amb, err := s.ReadAmbientTemperature()
	must(err)
	check("ambient_plausible", amb >= -40 && amb <= 125)
	w, err := s.ReadRAM(0x06)
	must(err)
	d := float32(w)*0.02 - 273.15 - amb
	check("ram_matches_ambient", d > -1 && d < 1)
	_, err = s.ReadRawIR(1)
	check("raw_ir_read", err == nil)
	f, err := s.ReadFlags()
	must(err)
	check("flags_init", f&temperature.MLX90614FlagInit != 0)
	check("flags_not_busy", f&temperature.MLX90614FlagEEBusy == 0)
	a, err := s.GetAddress()
	must(err)
	check("address_matches", a == uint8(addr))
	id, err := s.ReadID()
	must(err)
	check("id_nonzero", id != 0)
	cfg, err := s.GetConfig()
	must(err)
	e5, err := s.ReadEEPROM(0x05)
	must(err)
	check("config_matches_eeprom", cfg == e5)
	check("fir_code_valid", (cfg>>8)&7 >= 4)
	if cfg&0x40 != 0 {
		t2, err := s.ReadObject2Temperature()
		check("object2_plausible", err == nil && t2 >= -70 && t2 <= 380)
	} else {
		_, err := s.ReadObject2Temperature()
		check("object2_single_zone", err == temperature.ErrMLX90614SingleZone)
	}
	lo, hi, err := s.GetRange()
	must(err)
	check("range_ordered", lo <= hi)

	eps, err := s.GetEmissivity()
	must(err)
	check("emissivity_range", eps >= 0.1 && eps <= 1.0)
	word, err := s.ReadEEPROM(0x04)
	must(err)
	must(s.WriteEEPROM(0x04, word))
	w, err = s.ReadEEPROM(0x04)
	must(err)
	check("emissivity_roundtrip", w == word)

	check("write_eeprom_protected", s.WriteEEPROM(0x0F, 0) == temperature.ErrMLX90614Protected)
	check("write_eeprom_id", s.WriteEEPROM(0x1C, 0) == temperature.ErrMLX90614Protected)
	_, err = s.ReadRawIR(3)
	check("raw_ir_channel", err == temperature.ErrMLX90614Argument)
	check("wake_without_pin", s.Wake() == temperature.ErrMLX90614NoWakePin)

	println("===DONE:", passed, "passed,", failed, "failed===")
}
