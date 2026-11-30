//go:build tinygo

// SCD41 hardware test — TinyGo / Raspberry Pi Pico W.
//
// Flashed to a Pico W connected to a SCD41 on I2C1 (GP4 = SDA,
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
	conn := connection.NewI2CConnection(i2c, 0x62, nil, nil)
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
}
