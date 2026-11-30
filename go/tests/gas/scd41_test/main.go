//go:build linux && !tinygo

// SCD41 hardware test — Linux host.
//
// Reads from /dev/i2c-N and runs the SCD41 check sequence. Prints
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
	addr, err := strconv.ParseUint(envOr("I2C_ADDR", "0x62"), 0, 8)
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

	chip, _ := gas.NewSCD41Full(conn)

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
	for i := 0; i < 60; i++ {
		if r, e := chip.DataReady(); e != nil || r {
			break
		}
		time.Sleep(100 * time.Millisecond)
	}
	_, terr = chip.ReadMeasurement()
	check("read_measurement", terr == nil)
	offset, _ := chip.GetTemperatureOffset()
	off, terr := 0.0, chip.SetTemperatureOffset(5.4)
	if terr == nil {
		off, terr = chip.GetTemperatureOffset()
	}
	check("temperature_offset", terr == nil && off > 5.39 && off < 5.41)
	_ = chip.SetTemperatureOffset(offset)
	altitude, _ := chip.GetAltitude()
	alt, terr := uint16(0), chip.SetAltitude(321)
	if terr == nil {
		alt, terr = chip.GetAltitude()
	}
	check("altitude", terr == nil && alt == 321)
	_ = chip.SetAltitude(altitude)
	readOK := func() bool { _, e := chip.Read(); return e == nil }
	check("ambient_pressure_read", chip.SetAmbientPressure(101300) == nil && readOK())
	asc, _ := chip.GetAutoCalibration()
	asc2, terr := false, chip.SetAutoCalibration(!asc)
	if terr == nil {
		asc2, terr = chip.GetAutoCalibration()
	}
	check("auto_calibration", terr == nil && asc2 == !asc)
	_ = chip.SetAutoCalibration(asc)
	_, terr = chip.ReadWord(0xE4B8)
	check("read_word", terr == nil)
	check("write_word", chip.WriteWord(0xE000, 1013) == nil && readOK())
	check("low_power_read", chip.StopPeriodic() == nil && chip.StartLowPowerPeriodic() == nil && readOK())
	_ = chip.StopPeriodic()
	_, _ = chip.MeasureSingleShot() // discard the first single shot after idle
	shot, serr := chip.MeasureSingleShot()
	check("single_shot", serr == nil && shot.CO2Ppm >= 0 && shot.CO2Ppm <= 40000 && shot.TemperatureC >= -20 && shot.TemperatureC <= 60)
	shotT, shotRH, serr := chip.MeasureSingleShotRHTOnly()
	check("single_shot_rht_only", serr == nil && shotT >= -20 && shotT <= 60 && shotRH >= 0 && shotRH <= 100)
	check("start_periodic", chip.StartPeriodic() == nil)
	ok, terr := chip.SelfTest()
	check("self_test", terr == nil && ok)
	check("reinit_read", chip.Reinit() == nil && readOK())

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
