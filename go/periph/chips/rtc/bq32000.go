package rtc

import (
	"errors"
	"fmt"

	"github.com/tuhde/Periph/go/periph/connection"
)

// BQ32000 register addresses.
const (
	bq32000RegSeconds   uint8 = 0x00
	bq32000RegMinutes   uint8 = 0x01
	bq32000RegCentHours uint8 = 0x02
	bq32000RegCalCfg1   uint8 = 0x07
	bq32000RegTCH2      uint8 = 0x08
	bq32000RegCFG2      uint8 = 0x09
	bq32000RegSFKey1    uint8 = 0x20
	bq32000RegSFKey2    uint8 = 0x21
	bq32000RegSFR       uint8 = 0x22
)

// BQ32000 bit fields and key values.
const (
	bq32000SFKey1 uint8 = 0x5E
	bq32000SFKey2 uint8 = 0xC7

	bq32000SecondsStop uint8 = 0x80
	bq32000MinutesOF   uint8 = 0x80
	bq32000HoursCentEn uint8 = 0x80
	bq32000HoursCent   uint8 = 0x40

	bq32000Cfg1Out uint8 = 0x80
	bq32000Cfg1FT  uint8 = 0x40
	bq32000Cfg1S   uint8 = 0x20
	bq32000Cfg1Cal uint8 = 0x1F

	bq32000TCH2Switch   uint8 = 0x20
	bq32000CFG2TCFE     uint8 = 0x40
	bq32000CFG2Mask     uint8 = 0x4F // TCFE | TCHE[3:0]
	bq32000TCHEActive   uint8 = 0x05
	bq32000TCHEInactive uint8 = 0x0A

	bq32000SFRFTF uint8 = 0x01
)

// ppm per CAL step: S = 0 slows the RTC (+), S = 1 speeds it up (-).
const (
	bq32000PpmPerStepSlow = 1e6 / 491520.0
	bq32000PpmPerStepFast = 1e6 / 245760.0
)

// BQ32000Address is the fixed 7-bit I²C address.
const BQ32000Address uint8 = 0x68

// Accepted SetCalibration range in ppm (reachable -126.1..+63.1 plus rounding margin).
const (
	BQ32000CalibrationMinPpm = -126.5
	BQ32000CalibrationMaxPpm = 63.5
)

// ErrBQ32000Argument is returned for an out-of-range argument (year, weekday, ppm, frequency
// or register address); nothing is written.
var ErrBQ32000Argument = errors.New("BQ32000: argument out of range")

// BQ32000CalibrationOutput selects the calibration test signal on IRQ.
type BQ32000CalibrationOutput uint8

// BQ32000CalibrationOutput values.
const (
	BQ32000CalibrationOff   BQ32000CalibrationOutput = iota // IRQ returns to the OUT level
	BQ32000Calibration512Hz                                 // 512 Hz, excludes the ppm adjustment
	BQ32000Calibration1Hz                                   // 1 Hz, includes the ppm adjustment (SFR.FTF = 1)
)

// BQ32000CalibrationToPpm converts a CAL_CFG1 value (only S and CAL are used) into the
// calibration adjustment in ppm; positive slows the RTC, negative speeds it up.
func BQ32000CalibrationToPpm(calCfg1 uint8) float64 {
	cal := float64(calCfg1 & bq32000Cfg1Cal)
	if calCfg1&bq32000Cfg1S != 0 {
		return -cal * bq32000PpmPerStepFast
	}
	return cal * bq32000PpmPerStepSlow
}

// BQ32000PpmToCalibration returns the S and CAL bits (S<<5 | CAL) for the nearest achievable
// adjustment, or ErrBQ32000Argument outside -126.5..+63.5 ppm.
func BQ32000PpmToCalibration(ppm float64) (uint8, error) {
	if !(ppm >= BQ32000CalibrationMinPpm && ppm <= BQ32000CalibrationMaxPpm) {
		return 0, ErrBQ32000Argument
	}
	if ppm >= 0 {
		cal := int(ppm/bq32000PpmPerStepSlow + 0.5)
		if cal > 31 {
			cal = 31
		}
		return uint8(cal), nil
	}
	cal := int(-ppm/bq32000PpmPerStepFast + 0.5)
	if cal > 31 {
		cal = 31
	}
	if cal == 0 {
		return 0, nil
	}
	return bq32000Cfg1S | uint8(cal), nil
}

// BQ32000Minimal is the TI BQ32000 real-time clock with trickle charger and backup switchover —
// minimal interface.
//
// Reads and sets the calendar clock (BCD, 24-hour only) with no configuration beyond the
// connection, which must already be bound to address 0x68 (shared with the DS3231, PCF8523 and
// others — there is no identity register). The constructor reads the seven clock registers once
// and writes nothing. weekday is 0=Sunday..6=Saturday (the chip stores 1..7). Registers
// 0x00-0x09 cannot be accessed while the chip runs from VBACK; such reads return the bus error.
type BQ32000Minimal struct {
	conn connection.RegisterConnection
}

// NewBQ32000Minimal creates a BQ32000Minimal and confirms the device answers by reading the
// clock registers (no writes).
func NewBQ32000Minimal(conn connection.RegisterConnection) (*BQ32000Minimal, error) {
	d := &BQ32000Minimal{conn: conn}
	if _, err := conn.ReadReg(uint32(bq32000RegSeconds), 7); err != nil {
		return nil, fmt.Errorf("BQ32000: device not responding: %w", err)
	}
	return d, nil
}

func (d *BQ32000Minimal) readReg(reg uint8) (uint8, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *BQ32000Minimal) writeReg(reg, val uint8) error {
	return d.conn.WriteReg(uint32(reg), []byte{val})
}

func (d *BQ32000Minimal) update(reg, clearMask, setBits uint8) error {
	v, err := d.readReg(reg)
	if err != nil {
		return err
	}
	return d.writeReg(reg, (v&^clearMask)|setBits)
}

// GetDatetime reads the calendar clock (one 7-byte burst from 0x00). The registers are returned
// as read (century bit ignored); check OscillatorFailed (Full) to know whether the time is
// valid. year is 2000-2099, hour 0-23, weekday 0=Sunday..6=Saturday.
func (d *BQ32000Minimal) GetDatetime() (year, month, day, weekday, hour, minute, second int, err error) {
	raw, err := d.conn.ReadReg(uint32(bq32000RegSeconds), 7)
	if err != nil {
		return
	}
	second = bcdToInt(raw[0] & 0x7F)
	minute = bcdToInt(raw[1] & 0x7F)
	hour = bcdToInt(raw[2] & 0x3F)
	weekday = (int(raw[3]&0x07) + 6) % 7
	day = bcdToInt(raw[4] & 0x3F)
	month = bcdToInt(raw[5] & 0x1F)
	year = 2000 + bcdToInt(raw[6])
	return
}

// SetDatetime writes the calendar clock in one 7-byte transaction starting at 0x00, with
// STOP = 0, OF = 0 (clears the oscillator-fail flag) and CENT_EN = CENT = 0. weekday 0-6 is
// stored as 1-7. Returns ErrBQ32000Argument (writing nothing) for a year outside 2000-2099 or a
// weekday outside 0-6.
func (d *BQ32000Minimal) SetDatetime(year, month, day, weekday, hour, minute, second int) error {
	if year < 2000 || year > 2099 || weekday < 0 || weekday > 6 {
		return ErrBQ32000Argument
	}
	return d.conn.WriteReg(uint32(bq32000RegSeconds), []byte{
		intToBCD(second) & 0x7F,
		intToBCD(minute) & 0x7F,
		intToBCD(hour) & 0x3F,
		uint8(weekday + 1),
		intToBCD(day) & 0x3F,
		intToBCD(month) & 0x1F,
		intToBCD(year - 2000),
	})
}

// BQ32000Full extends BQ32000Minimal with the oscillator-fail flag, oscillator stop/start, the
// century bits, ppm calibration, the IRQ level and calibration test signal, the trickle charger
// and raw register access.
//
// IRQ is an open-drain output, not an interrupt: the chip has no alarms or timers. Its pull-up
// must go to VCC.
type BQ32000Full struct {
	*BQ32000Minimal
}

// NewBQ32000Full creates a BQ32000Full; see NewBQ32000Minimal.
func NewBQ32000Full(conn connection.RegisterConnection) (*BQ32000Full, error) {
	m, err := NewBQ32000Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &BQ32000Full{BQ32000Minimal: m}, nil
}

// OscillatorFailed reads the oscillator-fail flag (MINUTES.OF): true after the first power-up or
// an oscillator interruption — the time is invalid until SetDatetime or ClearOscillatorFail.
func (d *BQ32000Full) OscillatorFailed() (bool, error) {
	v, err := d.readReg(bq32000RegMinutes)
	return v&bq32000MinutesOF != 0, err
}

// ClearOscillatorFail clears OF (read-modify-write of MINUTES, keeping the minutes value).
func (d *BQ32000Full) ClearOscillatorFail() error {
	return d.update(bq32000RegMinutes, bq32000MinutesOF, 0)
}

// StopOscillator stops the oscillator (SECONDS.STOP = 1); the clock no longer advances.
func (d *BQ32000Full) StopOscillator() error {
	return d.update(bq32000RegSeconds, 0, bq32000SecondsStop)
}

// StartOscillator starts the oscillator (SECONDS.STOP = 0). After the very first power
// application call StopOscillator then StartOscillator once to make sure it runs.
func (d *BQ32000Full) StartOscillator() error {
	return d.update(bq32000RegSeconds, bq32000SecondsStop, 0)
}

// SetCentury writes the century bits of CENT_HOURS, keeping the hours. enable turns century
// tracking on (CENT toggles on 99 -> 00); century is the bit value 0 or 1 (user-defined meaning).
func (d *BQ32000Full) SetCentury(enable bool, century int) error {
	var bits uint8
	if enable {
		bits |= bq32000HoursCentEn
	}
	if century != 0 {
		bits |= bq32000HoursCent
	}
	return d.update(bq32000RegCentHours, bq32000HoursCentEn|bq32000HoursCent, bits)
}

// GetCentury reads the century bits: CENT_EN and the CENT bit (0 or 1).
func (d *BQ32000Full) GetCentury() (enabled bool, century int, err error) {
	v, err := d.readReg(bq32000RegCentHours)
	if err != nil {
		return
	}
	enabled = v&bq32000HoursCentEn != 0
	if v&bq32000HoursCent != 0 {
		century = 1
	}
	return
}

// SetCalibration sets the calibration to the nearest achievable adjustment; OUT and FT are
// kept. Positive values slow the RTC (S = 0, ~2.03 ppm per step, up to +63.1), negative values
// speed it up (S = 1, ~4.07 ppm per step, down to -126.1). Returns ErrBQ32000Argument (writing
// nothing) outside -126.5..+63.5 ppm.
func (d *BQ32000Full) SetCalibration(ppm float64) error {
	bits, err := BQ32000PpmToCalibration(ppm)
	if err != nil {
		return err
	}
	return d.update(bq32000RegCalCfg1, bq32000Cfg1S|bq32000Cfg1Cal, bits)
}

// GetCalibration reads the current calibration adjustment in ppm (positive slows the RTC).
func (d *BQ32000Full) GetCalibration() (float64, error) {
	v, err := d.readReg(bq32000RegCalCfg1)
	if err != nil {
		return 0, err
	}
	return BQ32000CalibrationToPpm(v), nil
}

// SetIRQ drives IRQ as a static level (FT = 0, OUT = level): true releases the open-drain
// output (high via the pull-up), false pulls it low.
func (d *BQ32000Full) SetIRQ(level bool) error {
	var out uint8
	if level {
		out = bq32000Cfg1Out
	}
	return d.update(bq32000RegCalCfg1, bq32000Cfg1FT|bq32000Cfg1Out, out)
}

// SetCalibrationOutput outputs the calibration test signal on IRQ, or turns it off. SFR.FTF is
// written through the special-function key sequence (0x5E to 0x20, 0xC7 to 0x21).
func (d *BQ32000Full) SetCalibrationOutput(output BQ32000CalibrationOutput) error {
	var ftf uint8
	switch output {
	case BQ32000CalibrationOff:
		return d.update(bq32000RegCalCfg1, bq32000Cfg1FT, 0)
	case BQ32000Calibration512Hz:
		ftf = 0
	case BQ32000Calibration1Hz:
		ftf = bq32000SFRFTF
	default:
		return ErrBQ32000Argument
	}
	if err := d.writeReg(bq32000RegSFKey1, bq32000SFKey1); err != nil {
		return err
	}
	if err := d.writeReg(bq32000RegSFKey2, bq32000SFKey2); err != nil {
		return err
	}
	if err := d.writeReg(bq32000RegSFR, ftf); err != nil {
		return err
	}
	return d.update(bq32000RegCalCfg1, 0, bq32000Cfg1FT)
}

// EnableTrickleCharge enables the trickle charger (TCHE = 0x5, TCH2 = 1, TCFE = fetBypass).
// Only for a supercap or a suitable rechargeable cell — never a primary coin cell. Reserved
// bits of TCH2 and CFG2 are preserved.
func (d *BQ32000Full) EnableTrickleCharge(fetBypass bool) error {
	bits := bq32000TCHEActive
	if fetBypass {
		bits |= bq32000CFG2TCFE
	}
	if err := d.update(bq32000RegCFG2, bq32000CFG2Mask, bits); err != nil {
		return err
	}
	return d.update(bq32000RegTCH2, 0, bq32000TCH2Switch)
}

// DisableTrickleCharge disables the trickle charger (TCHE = 0xA, TCH2 = 0, TCFE = 0).
func (d *BQ32000Full) DisableTrickleCharge() error {
	if err := d.update(bq32000RegCFG2, bq32000CFG2Mask, bq32000TCHEInactive); err != nil {
		return err
	}
	return d.update(bq32000RegTCH2, bq32000TCH2Switch, 0)
}

// ReadRegister reads one register 0x00-0x09; ErrBQ32000Argument for other addresses.
func (d *BQ32000Full) ReadRegister(reg uint8) (uint8, error) {
	if reg > bq32000RegCFG2 {
		return 0, ErrBQ32000Argument
	}
	return d.readReg(reg)
}

// WriteRegister writes one register 0x00-0x09. For TCH2 (0x08) only bit 5 and for CFG2 (0x09)
// only bits 6 and 3:0 are taken from value; the reserved bits keep their read values.
func (d *BQ32000Full) WriteRegister(reg, value uint8) error {
	switch {
	case reg == bq32000RegTCH2:
		return d.update(reg, bq32000TCH2Switch, value&bq32000TCH2Switch)
	case reg == bq32000RegCFG2:
		return d.update(reg, bq32000CFG2Mask, value&bq32000CFG2Mask)
	case reg < bq32000RegTCH2:
		return d.writeReg(reg, value)
	default:
		return ErrBQ32000Argument
	}
}
