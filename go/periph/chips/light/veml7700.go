// VEML7700 — high-accuracy ambient light sensor (Vishay Semiconductors).
//
// Measures illuminance with a 16-bit ALS channel (0 lx to about 140 000 lx,
// down to 0.0042 lx per count) plus a 16-bit WHITE channel. Gain ×1/8 … ×2,
// integration time 25–800 ms, power-saving modes, and a persistence-filtered
// high/low threshold window whose flags are polled from ALS_INT (there is no
// interrupt pin). The I²C address is fixed at 0x10.
//
// Every command code selects a 16-bit register transferred low byte first.
// The chip powers up shut down; the constructor clears ALS_SD.
//
// Conversion (linear, datasheet 84286):
//
//	resolution = 0.0042 · (800 / itMs) · (2 / gain)   // lx per count
//	lux        = raw · resolution
//
// The application note's non-linear correction above about 1000 lx is not
// applied.

package light

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// VEML7700I2CAddress is the fixed 7-bit I²C address.
const VEML7700I2CAddress uint8 = 0x10

// VEML7700DeviceID is the low byte of the ID register.
const VEML7700DeviceID uint8 = 0x81

// ALS_INT threshold flags returned by VEML7700Full.ReadInterruptFlags.
const (
	VEML7700FlagLow  uint16 = 0x8000 // low threshold exceeded
	VEML7700FlagHigh uint16 = 0x4000 // high threshold exceeded
)

// Count window that VEML7700Full.AutoRange aims for.
const (
	VEML7700AutoLow  uint16 = 1000
	VEML7700AutoHigh uint16 = 30000
)

const (
	veml7700RegALSConf0    uint8 = 0x00
	veml7700RegALSWH       uint8 = 0x01
	veml7700RegALSWL       uint8 = 0x02
	veml7700RegPowerSaving uint8 = 0x03
	veml7700RegALS         uint8 = 0x04
	veml7700RegWhite       uint8 = 0x05
	veml7700RegALSInt      uint8 = 0x06
	veml7700RegID          uint8 = 0x07

	// ALS_CONF_0 fields; bits 15:13, 10 and 3:2 are reserved and written as 0.
	veml7700GainShift        = 11
	veml7700GainMask  uint16 = 0x1800
	veml7700ITShift          = 6
	veml7700ITMask    uint16 = 0x03C0
	veml7700PersShift        = 4
	veml7700PersMask  uint16 = 0x0030
	veml7700IntEn     uint16 = 0x0002
	veml7700SD        uint16 = 0x0001
)

type veml7700Step struct {
	gain float32
	itMs uint16
}

var (
	// Gain by ALS_GAIN code.
	veml7700Gains = [4]float32{1, 2, 0.125, 0.25}
	// Integration time (ms) → ALS_IT code.
	veml7700ITCodes     = map[uint16]uint16{25: 0b1100, 50: 0b1000, 100: 0b0000, 200: 0b0001, 400: 0b0010, 800: 0b0011}
	veml7700Persistence = [4]uint8{1, 2, 4, 8}
	// Auto-range ladder, least to most sensitive.
	veml7700Ladder = [9]veml7700Step{
		{0.125, 25}, {0.25, 25}, {1, 25}, {2, 25}, {2, 50}, {2, 100}, {2, 200}, {2, 400}, {2, 800},
	}
	veml7700WaitScale = 1.0 // multiplier for every wait; unit tests set it to 0
)

// ErrVEML7700ID is returned when the low byte of the ID register is not 0x81.
var ErrVEML7700ID = errors.New("veml7700: unexpected device ID")

// ErrVEML7700Argument is returned for an out-of-range argument.
var ErrVEML7700Argument = errors.New("veml7700: argument out of range")

// VEML7700Resolution returns the resolution in lx per ALS count for a gain
// (0.125, 0.25, 1, 2) and an integration time in ms (25–800); 0.0042 at
// ×2 / 800 ms.
func VEML7700Resolution(gain float32, itMs uint16) float32 {
	return 0.0042 * (800 / float32(itMs)) * (2 / gain)
}

func veml7700Sleep(ms uint16, times int) {
	// One integration time plus a 10 % margin for the internal oscillator.
	wait := float64(times) * (float64(ms) + float64(ms/10))
	if d := time.Duration(wait * veml7700WaitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

// VEML7700Minimal is the minimal VEML7700 interface: the illuminance in lux
// with the Minimal defaults.
type VEML7700Minimal struct {
	conn connection.RegisterConnection
	gain float32
	itMs uint16
	conf uint16
}

// NewVEML7700Minimal checks the ID (low byte 0x81, ErrVEML7700ID otherwise),
// writes ALS_CONF_0 ← 0x0000 (gain ×1, 100 ms, persistence 1, flags off,
// powered on) and POWER_SAVING ← 0, then waits two integration times.
func NewVEML7700Minimal(conn connection.RegisterConnection) (*VEML7700Minimal, error) {
	d := &VEML7700Minimal{conn: conn, gain: 1, itMs: 100}
	id, err := d.readWord(veml7700RegID)
	if err != nil {
		return nil, err
	}
	if uint8(id) != VEML7700DeviceID {
		return nil, ErrVEML7700ID
	}
	if err := d.writeWord(veml7700RegALSConf0, d.conf); err != nil {
		return nil, err
	}
	if err := d.writeWord(veml7700RegPowerSaving, 0); err != nil {
		return nil, err
	}
	veml7700Sleep(d.itMs, 2)
	return d, nil
}

func (d *VEML7700Minimal) readWord(cmd uint8) (uint16, error) {
	buf, err := d.conn.ReadReg(uint32(cmd), 2)
	if err != nil {
		return 0, err
	}
	return uint16(buf[0]) | uint16(buf[1])<<8, nil
}

func (d *VEML7700Minimal) writeWord(cmd uint8, value uint16) error {
	return d.conn.WriteReg(uint32(cmd), []byte{byte(value), byte(value >> 8)})
}

// ReadLux reads the illuminance in lux (ALS count × resolution, linear;
// 0.0672 lx per count at the defaults, full scale about 4400 lx).
func (d *VEML7700Minimal) ReadLux() (float32, error) {
	raw, err := d.readWord(veml7700RegALS)
	if err != nil {
		return 0, err
	}
	return float32(raw) * VEML7700Resolution(d.gain, d.itMs), nil
}

// VEML7700Full extends VEML7700Minimal with the raw and WHITE channels, gain,
// integration time, persistence, the threshold window and its flags, power
// saving, shutdown/wake, the device ID and auto-ranging. Configuration writes
// go through a shadow of ALS_CONF_0 so unrelated fields are preserved.
type VEML7700Full struct {
	VEML7700Minimal
}

// NewVEML7700Full runs the Minimal initialization (see NewVEML7700Minimal).
func NewVEML7700Full(conn connection.RegisterConnection) (*VEML7700Full, error) {
	m, err := NewVEML7700Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &VEML7700Full{VEML7700Minimal: *m}, nil
}

func (d *VEML7700Full) updateConf(mask, value uint16) error {
	d.conf = (d.conf &^ mask) | (value & mask)
	return d.writeWord(veml7700RegALSConf0, d.conf)
}

func (d *VEML7700Full) apply(gain float32, itMs uint16) error {
	gainCode := -1
	for i, g := range veml7700Gains {
		if g == gain {
			gainCode = i
		}
	}
	itCode, ok := veml7700ITCodes[itMs]
	if gainCode < 0 || !ok {
		return ErrVEML7700Argument
	}
	if err := d.updateConf(veml7700GainMask|veml7700ITMask,
		uint16(gainCode)<<veml7700GainShift|itCode<<veml7700ITShift); err != nil {
		return err
	}
	d.gain, d.itMs = gain, itMs
	veml7700Sleep(itMs, 2)
	return nil
}

// ReadRaw reads the ALS count (0–65535).
func (d *VEML7700Full) ReadRaw() (uint16, error) { return d.readWord(veml7700RegALS) }

// ReadWhite reads the WHITE channel count (0–65535; no lux conversion is specified).
func (d *VEML7700Full) ReadWhite() (uint16, error) { return d.readWord(veml7700RegWhite) }

// Resolution returns the lx per ALS count for the current gain and integration time.
func (d *VEML7700Full) Resolution() float32 { return VEML7700Resolution(d.gain, d.itMs) }

// SetGain sets ALS_GAIN (0.125, 0.25, 1 or 2; ErrVEML7700Argument otherwise)
// and waits two integration times.
func (d *VEML7700Full) SetGain(gain float32) error { return d.apply(gain, d.itMs) }

// GetGain returns the current ALS gain (0.125, 0.25, 1 or 2).
func (d *VEML7700Full) GetGain() float32 { return d.gain }

// SetIntegrationTime sets ALS_IT (25, 50, 100, 200, 400 or 800 ms;
// ErrVEML7700Argument otherwise) and waits two integration times.
func (d *VEML7700Full) SetIntegrationTime(ms uint16) error { return d.apply(d.gain, ms) }

// GetIntegrationTime returns the current integration time in ms.
func (d *VEML7700Full) GetIntegrationTime() uint16 { return d.itMs }

// SetPersistence sets how many consecutive crossings (1, 2, 4 or 8;
// ErrVEML7700Argument otherwise) set a threshold flag (ALS_PERS).
func (d *VEML7700Full) SetPersistence(count uint8) error {
	for i, c := range veml7700Persistence {
		if c == count {
			return d.updateConf(veml7700PersMask, uint16(i)<<veml7700PersShift)
		}
	}
	return ErrVEML7700Argument
}

// SetThresholds sets the threshold window (ALS_WL / ALS_WH) in raw counts.
func (d *VEML7700Full) SetThresholds(low, high uint16) error {
	if err := d.writeWord(veml7700RegALSWL, low); err != nil {
		return err
	}
	return d.writeWord(veml7700RegALSWH, high)
}

// GetThresholds reads the threshold window in raw counts.
func (d *VEML7700Full) GetThresholds() (low, high uint16, err error) {
	if low, err = d.readWord(veml7700RegALSWL); err != nil {
		return 0, 0, err
	}
	if high, err = d.readWord(veml7700RegALSWH); err != nil {
		return 0, 0, err
	}
	return low, high, nil
}

// EnableThresholdFlags enables or disables the threshold flags (ALS_INT_EN).
func (d *VEML7700Full) EnableThresholdFlags(enable bool) error {
	value := uint16(0)
	if enable {
		value = veml7700IntEn
	}
	return d.updateConf(veml7700IntEn, value)
}

// ReadInterruptFlags reads ALS_INT: VEML7700FlagLow (0x8000) and/or
// VEML7700FlagHigh (0x4000).
func (d *VEML7700Full) ReadInterruptFlags() (uint16, error) {
	v, err := d.readWord(veml7700RegALSInt)
	return v & (VEML7700FlagLow | VEML7700FlagHigh), err
}

// SetPowerSaving configures power saving (POWER_SAVING): mode 1–4
// (ErrVEML7700Argument otherwise) lengthens the refresh time (600–4100 ms at
// 100 ms integration time).
func (d *VEML7700Full) SetPowerSaving(mode uint8, enable bool) error {
	if mode < 1 || mode > 4 {
		return ErrVEML7700Argument
	}
	value := uint16(mode-1) << 1
	if enable {
		value |= 1
	}
	return d.writeWord(veml7700RegPowerSaving, value)
}

// Shutdown shuts the sensor down (ALS_SD = 1, 0.5 µA); the last data stays readable.
func (d *VEML7700Full) Shutdown() error { return d.updateConf(veml7700SD, veml7700SD) }

// Wake powers the sensor on (ALS_SD = 0) and waits one integration time.
func (d *VEML7700Full) Wake() error {
	if err := d.updateConf(veml7700SD, 0); err != nil {
		return err
	}
	veml7700Sleep(d.itMs, 1)
	return nil
}

// ReadID reads the ID register (0xC481 for the 0x10 part).
func (d *VEML7700Full) ReadID() (uint16, error) { return d.readWord(veml7700RegID) }

// AutoRange picks a gain/integration time that keeps the count in 1000–30000
// and returns the illuminance in lux for the final setting. It reads at the
// current setting; if the count is outside the window it steps along the
// ladder ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms, ×2 @ 25 … 800 ms (waiting two
// integration times per step) until the count fits or the ladder ends.
func (d *VEML7700Full) AutoRange() (float32, error) {
	raw, err := d.ReadRaw()
	if err != nil {
		return 0, err
	}
	for range veml7700Ladder {
		sensitivity := d.gain * float32(d.itMs)
		var step *veml7700Step
		switch {
		case raw < VEML7700AutoLow:
			for i := range veml7700Ladder {
				if s := &veml7700Ladder[i]; s.gain*float32(s.itMs) > sensitivity {
					step = s
					break
				}
			}
		case raw > VEML7700AutoHigh:
			for i := len(veml7700Ladder) - 1; i >= 0; i-- {
				if s := &veml7700Ladder[i]; s.gain*float32(s.itMs) < sensitivity {
					step = s
					break
				}
			}
		}
		if step == nil {
			break
		}
		if err := d.apply(step.gain, step.itMs); err != nil {
			return 0, err
		}
		if raw, err = d.ReadRaw(); err != nil {
			return 0, err
		}
	}
	return float32(raw) * d.Resolution(), nil
}
