//go:build linux && !tinygo

// MLX90614 complete example — Linux host.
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
	wakePin, err := connection.NewGpioOutputPin(4) // Create wake pin, (line=4) → (*GpioOutputPin, error)
	// GPIO 4 is wired to SDA through 1 kΩ
	must(err)
	defer wakePin.Close()
	must(wakePin.Set(true))

	s := temperature.NewMLX90614Full(conn, uint8(addr), wakePin) // Create MLX90614 Full driver, (conn, address=0x5A, wakePin) → *MLX90614Full
	// no bus access; wakePin may be nil

	t, err := s.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
	// TOBJ1, 0.02 K per LSB, PEC verified
	must(err)
	report("object", t)
	t, err = s.ReadAmbientTemperature() // Read ambient temperature, () → (float32 °C, error)
	// TA, die temperature
	must(err)
	report("ambient", t)
	if t, err = s.ReadObject2Temperature(); err == nil { // Read object 2 temperature, () → (float32 °C, error)
		// dual-zone parts only, ErrMLX90614SingleZone otherwise
		report("object2", t)
	}
	raw, err := s.ReadRawIR(1) // Read raw IR, (channel 1–2) → (int32, error)
	// sign-magnitude decoded
	must(err)
	show("rawIR1", uint64(uint32(raw)))
	w, err := s.ReadRAM(0x06) // Read RAM word, (address 0x00–0x1F) → (uint16, error)
	// here TA
	must(err)
	show("ram06", uint64(w))
	w, err = s.ReadEEPROM(0x05) // Read EEPROM word, (address 0x00–0x1F) → (uint16, error)
	// here CONFIG1
	must(err)
	show("eeprom05", uint64(w))

	eps, err := s.GetEmissivity() // Read emissivity, () → (float32, error)
	// EEPROM 0x04 / 65535
	must(err)
	must(s.SetEmissivity(eps)) // Write emissivity, (epsilon 0.1–1.0) → error
	// erase + write + verify, effective after power cycle
	cfg, err := s.GetConfig() // Read CONFIG1, () → (uint16, error)
	must(err)
	show("config", uint64(cfg))
	fir := uint16(1024)
	if code := (cfg >> 8) & 7; code >= 4 {
		fir = 128 << (code - 4)
	}
	must(s.SetFilters(fir, uint8(cfg&7))) // Set filters, (fir 128–1024, iir 0–7) → error
	// CONFIG1 bits 10:8 and 2:0 only
	must(s.SetGain(uint8(cfg>>11) & 7)) // Set gain, (code 0–7) → error
	// CONFIG1 bits 13:11 only
	a, err := s.GetAddress() // Read slave address, () → (uint8, error)
	// EEPROM 0x0E bits 6:0
	must(err)
	must(s.SetAddress(a)) // Write slave address, (address 0x01–0x7F) → error
	// effective after power cycle
	lo, hi, err := s.GetRange() // Read PWM range, () → (float32 °C, float32 °C, error)
	must(err)
	report("rangeMin", lo)
	report("rangeMax", hi)
	must(s.SetRange(lo, hi)) // Write PWM range, (toMinC, toMaxC) → error
	// TOMIN/TOMAX = 100 × (T + 273.15)
	w, err = s.ReadEEPROM(0x04)
	must(err)
	must(s.WriteEEPROM(0x04, w)) // Write EEPROM word, (address, value) → error
	// refuses 0x0F, 0x19 and the ID cells

	f, err := s.ReadFlags() // Read flags, () → (uint16, error)
	// EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
	must(err)
	show("flags", uint64(f))
	id, err := s.ReadID() // Read device ID, () → (uint64, error)
	// 64 bits from EEPROM 0x1C–0x1F
	must(err)
	show("id", id)

	must(s.Sleep()) // Enter sleep, () → error
	// command 0xFF + PEC, about 2.5 µA
	sleep(1000)
	must(s.Wake()) // Wake, () → error
	// SDA low 40 ms via wakePin, then 250 ms until valid
	t, err = s.ReadObjectTemperature() // Read object temperature, () → (float32 °C, error)
	must(err)
	report("object", t)
}
