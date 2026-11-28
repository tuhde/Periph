//go:build linux && !tinygo

// SCD30 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the SCD30 check sequence. Prints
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x61"), 0, 8)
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

	chip, _ := gas.NewSCD30Full(conn)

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
	_, _, terr := chip.FirmwareVersion()
	check("firmware_version", terr == nil)
	m, terr := chip.Read()
	check("read", terr == nil)
	check("read_co2", m.CO2Ppm >= 0 && m.CO2Ppm <= 40000)
	check("read_temperature", m.TemperatureC >= -20 && m.TemperatureC <= 60)
	check("read_humidity", m.HumidityRH >= 0 && m.HumidityRH <= 100)
	v, terr := chip.ReadCO2()
	check("read_co2_single", terr == nil && v >= 0 && v <= 40000)
	v, terr = chip.ReadTemperature()
	check("read_temperature_single", terr == nil && v >= -20 && v <= 60)
	v, terr = chip.ReadHumidity()
	check("read_humidity_single", terr == nil && v >= 0 && v <= 100)
	_, terr = chip.DataReady()
	check("data_ready", terr == nil)
	for i := 0; i < 40; i++ {
		if r, e := chip.DataReady(); e != nil || r {
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	_, terr = chip.ReadMeasurement()
	check("read_measurement", terr == nil)
	interval, _ := chip.GetInterval()
	iv, terr := uint16(0), chip.SetInterval(3)
	if terr == nil {
		iv, terr = chip.GetInterval()
	}
	check("interval", terr == nil && iv == 3)
	if interval >= 2 {
		_ = chip.SetInterval(interval)
	}
	asc, _ := chip.GetAutoCalibration()
	asc2, terr := false, chip.SetAutoCalibration(!asc)
	if terr == nil {
		asc2, terr = chip.GetAutoCalibration()
	}
	check("auto_calibration", terr == nil && asc2 == !asc)
	_ = chip.SetAutoCalibration(asc)
	frc, terr := chip.GetForcedCalibration()
	check("forced_calibration", terr == nil && frc >= 400 && frc <= 2000)
	offset, _ := chip.GetTemperatureOffset()
	off, terr := 0.0, chip.SetTemperatureOffset(1.23)
	if terr == nil {
		off, terr = chip.GetTemperatureOffset()
	}
	check("temperature_offset", terr == nil && off > 1.225 && off < 1.235)
	_ = chip.SetTemperatureOffset(offset)
	altitude, _ := chip.GetAltitude()
	alt, terr := uint16(0), chip.SetAltitude(321)
	if terr == nil {
		alt, terr = chip.GetAltitude()
	}
	check("altitude", terr == nil && alt == 321)
	_ = chip.SetAltitude(altitude)
	w, terr := chip.ReadWord(0x4600)
	iv, _ = chip.GetInterval()
	check("read_word", terr == nil && w == iv)
	if interval < 2 {
		interval = 2
	}
	terr = chip.WriteWord(0x4600, interval)
	iv, _ = chip.GetInterval()
	check("write_word", terr == nil && iv == interval)
	check("start_pressure_read", chip.Stop() == nil && chip.Start(101300) == nil && func() bool { _, e := chip.Read(); return e == nil }())
	check("start", chip.Start(0) == nil)
	check("soft_reset_read", chip.SoftReset() == nil && func() bool { _, e := chip.Read(); return e == nil }())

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
