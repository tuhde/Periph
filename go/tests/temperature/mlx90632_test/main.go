//go:build linux && !tinygo

// MLX90632 hardware test — Linux host.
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x3A"), 0, 8)
	must(err)

	conn, err := connection.NewI2CConnectionWithWidth(bus, uint8(addr), 2, nil, nil) // Create I2C connection, (bus=1, addr=0x3A, regBytes=2) → (*I2CConnection, error)
	must(err)
	defer conn.Close()

	m, err := temperature.NewMLX90632Minimal(conn)
	must(err)
	s, err := temperature.NewMLX90632Full(conn)
	must(err)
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

	obj, amb, err := m.Read()
	check("minimal_read", err == nil && amb > -20 && amb < 85 && obj > -40 && obj < 200)
	status, err := s.ReadRegister(0x3FFF)
	check("brown_out_set", err == nil && status&0x0100 != 0)
	check("eeprom_idle", status&0x0200 == 0)
	code, err := s.ProductCode()
	check("product_code", err == nil && code != 0 && code != 0xFFFF)
	id, err := s.ChipID()
	check("chip_id", err == nil && (id[0]|id[1]|id[2]) != 0)
	o, err := s.ReadObject()
	check("read_object", err == nil && o > -40 && o < 200)
	a, err := s.ReadAmbient()
	check("read_ambient", err == nil && a > -20 && a < 85)
	raw, err := s.ReadRaw()
	check("read_raw", err == nil && len(raw) == 6)
	pos, err := s.CyclePosition()
	check("cycle_position", err == nil && (pos == 1 || pos == 2))
	must(s.ClearNewData())
	nd, _ := s.NewData()
	check("new_data_cleared", !nd)
	sleep(2500)
	nd, _ = s.NewData()
	check("new_data_set", nd)

	check("emissivity_set", s.SetEmissivity(0.95) == nil && s.GetEmissivity() > 0.949 && s.GetEmissivity() < 0.951)
	must(s.SetEmissivity(1.0))
	check("emissivity_range", s.SetEmissivity(0) == temperature.ErrMLX90632Argument)

	must(s.SetMode(temperature.MLX90632ModeStep))
	c, _ := s.ReadRegister(0x3001)
	check("mode_step", c&0x0006 == 0x0004)
	o, a, err = s.MeasureOnce()
	check("measure_once", err == nil && o > -40 && o < 200 && a > -20 && a < 85)
	must(s.SetMode(temperature.MLX90632ModeContinuous))
	c, _ = s.ReadRegister(0x3001)
	check("mode_continuous", c&0x0006 == 0x0006)

	rate, err := s.GetRefreshRate()
	check("refresh_rate", err == nil && rate >= 0.5 && rate <= 64)
	check("refresh_rate_guard", s.SetRefreshRate(2, false) == temperature.ErrMLX90632EEPROMGuard)
	check("write_register_eeprom", s.WriteRegister(0x24D5, 0) == temperature.ErrMLX90632Protected)
	check("write_register", s.WriteRegister(0x3001, c) == nil)

	must(s.SoftReset())
	status, _ = s.ReadRegister(0x3FFF)
	check("soft_reset", status&0x0100 != 0)
	a, err = s.ReadAmbient()
	check("after_reset", err == nil && a > -20 && a < 85)

	println("===DONE:", passed, "passed,", failed, "failed===")
}
