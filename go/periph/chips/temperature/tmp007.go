package temperature

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// TMP007 register pointers.
const (
	tmp007RegSensorVoltage uint8 = 0x00
	tmp007RegTdie          uint8 = 0x01
	tmp007RegConfig        uint8 = 0x02
	tmp007RegTobj          uint8 = 0x03
	tmp007RegStatus        uint8 = 0x04
	tmp007RegStatusMask    uint8 = 0x05
	tmp007RegTobjHigh      uint8 = 0x06
	tmp007RegTobjLow       uint8 = 0x07
	tmp007RegTdieHigh      uint8 = 0x08
	tmp007RegTdieLow       uint8 = 0x09
	tmp007RegDeviceID      uint8 = 0x1F
)

const (
	tmp007DeviceID   uint16 = 0x0078
	tmp007TempLsb           = 0.03125
	tmp007VoltageLsb        = 156.25e-9
	tmp007LimitLsb          = 0.5

	tmp007ConfigRst    uint16 = 0x8000
	tmp007ConfigMod    uint16 = 0x1000
	tmp007ConfigCrMask uint16 = 0x0E00
	tmp007ConfigCrShft uint16 = 9
	tmp007ConfigTc     uint16 = 0x0040
	tmp007ConfigComp   uint16 = 0x0020

	tmp007StatusCrtf   uint16 = 0x4000
	tmp007StatusAlrten uint16 = 0x8000
	tmp007SourceMask   uint16 = 0x7F00
)

// tmp007ConversionTimes holds the seconds per result for CR = 0..7.
var tmp007ConversionTimes = [8]float32{0.26, 0.51, 1.01, 2.01, 4.01, 1.0, 4.0, 4.0}

// tmp007Coeff describes one coefficient register: address, LSB, signedness,
// right shift and width in bits.
type tmp007Coeff struct {
	reg      uint8
	lsb      float32
	isSigned bool
	shift    uint
	bits     uint
}

var tmp007Coeffs = [9]tmp007Coeff{
	{0x0A, 4.5475e-18, false, 0, 16}, // S0
	{0x0B, 3.815e-06, true, 0, 16},   // A1
	{0x0C, 5.96e-08, true, 0, 16},    // A2
	{0x0D, 1.5625e-07, true, 0, 16},  // B0
	{0x0E, 6.1035e-10, true, 0, 16},  // B1
	{0x0F, 9.5367e-12, true, 0, 16},  // B2
	{0x10, 4.768e-02, true, 4, 12},   // C2
	{0x11, 5e-06, true, 0, 16},       // TC0
	{0x12, 3.125e-02, true, 0, 16},   // TC1
}

// TMP007I2CAddress is the default 7-bit I²C address (ADR1 = ADR0 = GND). Valid range 0x40-0x47.
const TMP007I2CAddress uint8 = 0x40

// Interrupt sources accepted by EnableInterrupt / DisableInterrupt: the bit
// positions in STATUS and STATUS_MASK.
const (
	// TMP007SourceConversionReady is the conversion-ready flag (CRTF).
	TMP007SourceConversionReady uint16 = 0x4000
	// TMP007SourceObjectHigh is the object-temperature-above-high-limit flag (OHF).
	TMP007SourceObjectHigh uint16 = 0x2000
	// TMP007SourceObjectLow is the object-temperature-below-low-limit flag (OLF, interrupt mode only).
	TMP007SourceObjectLow uint16 = 0x1000
	// TMP007SourceDieHigh is the die-temperature-above-high-limit flag (LHF).
	TMP007SourceDieHigh uint16 = 0x0800
	// TMP007SourceDieLow is the die-temperature-below-low-limit flag (LLF, interrupt mode only).
	TMP007SourceDieLow uint16 = 0x0400
	// TMP007SourceDataInvalid is the data-invalid flag (nDVF).
	TMP007SourceDataInvalid uint16 = 0x0200
	// TMP007SourceMemoryCorrupt is the memory-corrupt flag (MCRPT).
	TMP007SourceMemoryCorrupt uint16 = 0x0100
)

// Errors returned by the TMP007 driver.
var (
	ErrTMP007WrongDevice = errors.New("TMP007: unexpected device ID")
	ErrTMP007DataInvalid = errors.New("TMP007: object temperature invalid (nDV)")
	ErrTMP007Rate        = errors.New("TMP007: conversion rate must be 0..7")
	ErrTMP007Source      = errors.New("TMP007: source must be a combination of TMP007Source* constants")
	ErrTMP007Coefficient = errors.New("TMP007: coefficient index must be 0..8")
)

// TMP007Coefficients are the calibration coefficients of the on-chip math engine.
type TMP007Coefficients struct {
	S0, A1, A2, B0, B1, B2, C2, TC0, TC1 float32
}

// Indexes of the calibration coefficients for SetCoefficient.
const (
	TMP007CoeffS0 = iota
	TMP007CoeffA1
	TMP007CoeffA2
	TMP007CoeffB0
	TMP007CoeffB1
	TMP007CoeffB2
	TMP007CoeffC2
	TMP007CoeffTC0
	TMP007CoeffTC1
)

func tmp007Signed(value uint16, bits uint) int16 {
	return int16(connection.ToSigned(uint32(value), bits))
}

// tmp007EncodeLimit converts °C to a limit word: rounded to 0.5 °C, clamped to
// -256…+255.5 °C, 10 bits in bits 15:6.
func tmp007EncodeLimit(celsius float32) uint16 {
	if celsius < -256 {
		celsius = -256
	}
	if celsius > 255.5 {
		celsius = 255.5
	}
	steps := celsius / tmp007LimitLsb
	var counts int32
	if steps >= 0 {
		counts = int32(steps + 0.5)
	} else {
		counts = -int32(-steps + 0.5)
	}
	return uint16((counts & 0x3FF) << 6)
}

// TMP007Minimal is the minimal TMP007 interface: object and die temperature.
//
// TMP007 contactless infrared thermopile temperature sensor (Texas
// Instruments): the chip computes the object temperature from the thermopile
// voltage, its die temperature and factory calibration coefficients. Object
// and die temperature are 14-bit values with 0.03125 °C/LSB. All registers are
// 16-bit big-endian words behind a 1-byte pointer.
type TMP007Minimal struct {
	conn  connection.RegisterConnection
	ready bool
}

// NewTMP007Minimal creates a TMP007Minimal and checks the device ID (0x0078);
// the power-on configuration (conversion on, 4 averages, transient correction
// on) is kept.
func NewTMP007Minimal(conn connection.RegisterConnection) (*TMP007Minimal, error) {
	d := &TMP007Minimal{conn: conn}
	id, err := d.readWord(tmp007RegDeviceID)
	if err != nil {
		return nil, err
	}
	if id != tmp007DeviceID {
		return nil, ErrTMP007WrongDevice
	}
	return d, nil
}

func (d *TMP007Minimal) readWord(reg uint8) (uint16, error) {
	b, err := d.conn.ReadReg(uint32(reg), 2)
	if err != nil {
		return 0, err
	}
	return uint16(b[0])<<8 | uint16(b[1]), nil
}

func (d *TMP007Minimal) writeWord(reg uint8, value uint16) error {
	return d.conn.WriteReg(uint32(reg), []byte{byte(value >> 8), byte(value)})
}

// waitReady waits for the first conversion after power-up, reset or a CONFIG
// write: STATUS[CRTF] flags it. It gives up after 4.5 s.
func (d *TMP007Minimal) waitReady() error {
	if d.ready {
		return nil
	}
	for i := 0; i < 450; i++ {
		s, err := d.readWord(tmp007RegStatus)
		if err != nil {
			return err
		}
		if s&tmp007StatusCrtf != 0 {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
	d.ready = true
	return nil
}

// ObjectTemperature returns the object temperature in °C (0.03125 °C
// resolution). The first call waits for the first conversion. It returns
// ErrTMP007DataInvalid when the chip flags the result invalid (nDV).
func (d *TMP007Minimal) ObjectTemperature() (float32, error) {
	if err := d.waitReady(); err != nil {
		return 0, err
	}
	word, err := d.readWord(tmp007RegTobj)
	if err != nil {
		return 0, err
	}
	if word&0x0001 != 0 {
		return 0, ErrTMP007DataInvalid
	}
	return float32(tmp007Signed(word, 16)>>2) * tmp007TempLsb, nil
}

// DieTemperature returns the die (sensor package) temperature in °C.
func (d *TMP007Minimal) DieTemperature() (float32, error) {
	if err := d.waitReady(); err != nil {
		return 0, err
	}
	word, err := d.readWord(tmp007RegTdie)
	if err != nil {
		return 0, err
	}
	return float32(tmp007Signed(word, 16)>>2) * tmp007TempLsb, nil
}

// TMP007Full is the full TMP007 interface: it extends TMP007Minimal with the
// conversion rate, transient correction, power-down and reset, raw counts,
// thermopile voltage, status flags, the four temperature limits, the alert
// mode, the (volatile) calibration coefficients and the ALERT interrupt API.
//
// Every configuration change is a read-modify-write on the chip's CONFIG or
// STATUS_MASK register. The nonvolatile memory store command is deliberately
// not supported.
type TMP007Full struct {
	TMP007Minimal

	mu          sync.Mutex
	callback    func(status uint16)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewTMP007Full creates a TMP007Full and checks the device ID (0x0078).
func NewTMP007Full(conn connection.RegisterConnection) (*TMP007Full, error) {
	m, err := NewTMP007Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &TMP007Full{TMP007Minimal: *m}, nil
}

func (d *TMP007Full) updateConfig(clear, set uint16) error {
	word, err := d.readWord(tmp007RegConfig)
	if err != nil {
		return err
	}
	if err := d.writeWord(tmp007RegConfig, (word&^(clear|tmp007ConfigRst))|set); err != nil {
		return err
	}
	d.ready = false // a CONFIG write restarts the conversion
	return nil
}

// SetConversionRate sets the conversion rate / averaging (CR, 0..7) and
// restarts the conversion: 0 = 1 average 0.26 s, 1 = 2 averages 0.51 s,
// 2 = 4 averages 1.01 s (default), 3 = 8 averages 2.01 s, 4 = 16 averages
// 4.01 s, 5 = 1 average per 1 s, 6 = 2 averages per 4 s, 7 = 4 averages per 4 s.
func (d *TMP007Full) SetConversionRate(rate uint8) error {
	if rate > 7 {
		return ErrTMP007Rate
	}
	return d.updateConfig(tmp007ConfigCrMask, uint16(rate)<<tmp007ConfigCrShft)
}

// ConversionTime returns the seconds per result for the configured conversion
// rate (reads CONFIG): 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0.
func (d *TMP007Full) ConversionTime() (float32, error) {
	word, err := d.readWord(tmp007RegConfig)
	if err != nil {
		return 0, err
	}
	return tmp007ConversionTimes[(word&tmp007ConfigCrMask)>>tmp007ConfigCrShft], nil
}

// SetTransientCorrection enables or disables the transient correction and output filter (TC).
func (d *TMP007Full) SetTransientCorrection(enable bool) error {
	if enable {
		return d.updateConfig(tmp007ConfigTc, tmp007ConfigTc)
	}
	return d.updateConfig(tmp007ConfigTc, 0)
}

// PowerDown enters power-down (MOD = 0); the registers keep their values.
func (d *TMP007Full) PowerDown() error { return d.updateConfig(tmp007ConfigMod, 0) }

// PowerUp resumes conversions (MOD = 1); the first result follows after one conversion time.
func (d *TMP007Full) PowerUp() error { return d.updateConfig(0, tmp007ConfigMod) }

// Reset performs a software reset (RST): it restores the power-on registers,
// waits 50 ms and re-checks the device ID.
func (d *TMP007Full) Reset() error {
	if err := d.writeWord(tmp007RegConfig, tmp007ConfigRst); err != nil {
		return err
	}
	time.Sleep(50 * time.Millisecond)
	d.ready = false
	id, err := d.readWord(tmp007RegDeviceID)
	if err != nil {
		return err
	}
	if id != tmp007DeviceID {
		return ErrTMP007WrongDevice
	}
	return nil
}

// SensorVoltage returns the thermopile voltage in V (156.25 nV/LSB, ±5.12 mV).
func (d *TMP007Full) SensorVoltage() (float32, error) {
	word, err := d.readWord(tmp007RegSensorVoltage)
	if err != nil {
		return 0, err
	}
	return float32(tmp007Signed(word, 16)) * tmp007VoltageLsb, nil
}

// ObjectTemperatureRaw returns the raw object temperature count (signed 14 bit, 0.03125 °C/LSB).
func (d *TMP007Full) ObjectTemperatureRaw() (int16, error) {
	word, err := d.readWord(tmp007RegTobj)
	if err != nil {
		return 0, err
	}
	return tmp007Signed(word, 16) >> 2, nil
}

// DieTemperatureRaw returns the raw die temperature count (signed 14 bit, 0.03125 °C/LSB).
func (d *TMP007Full) DieTemperatureRaw() (int16, error) {
	word, err := d.readWord(tmp007RegTdie)
	if err != nil {
		return 0, err
	}
	return tmp007Signed(word, 16) >> 2, nil
}

// DataReady reports a finished conversion (CRTF); reading STATUS clears it.
func (d *TMP007Full) DataReady() (bool, error) {
	word, err := d.readWord(tmp007RegStatus)
	return word&tmp007StatusCrtf != 0, err
}

// DataValid reports whether the object temperature is valid (TOBJ bit 0, nDV = 0).
func (d *TMP007Full) DataValid() (bool, error) {
	word, err := d.readWord(tmp007RegTobj)
	return word&0x0001 == 0, err
}

// ReadStatus returns the STATUS register (clears latched interrupt-mode flags).
func (d *TMP007Full) ReadStatus() (uint16, error) { return d.readWord(tmp007RegStatus) }

func (d *TMP007Full) getLimit(reg uint8) (float32, error) {
	word, err := d.readWord(reg)
	if err != nil {
		return 0, err
	}
	return float32(tmp007Signed(word, 16)>>6) * tmp007LimitLsb, nil
}

func (d *TMP007Full) setLimits(lowReg, highReg uint8, low, high float32) error {
	if err := d.writeWord(lowReg, tmp007EncodeLimit(low)); err != nil {
		return err
	}
	return d.writeWord(highReg, tmp007EncodeLimit(high))
}

func (d *TMP007Full) getLimits(lowReg, highReg uint8) (low, high float32, err error) {
	if low, err = d.getLimit(lowReg); err != nil {
		return 0, 0, err
	}
	if high, err = d.getLimit(highReg); err != nil {
		return 0, 0, err
	}
	return low, high, nil
}

// SetObjectLimits sets the object temperature limits in °C (rounded to 0.5 °C, clamped to -256…+255.5 °C).
func (d *TMP007Full) SetObjectLimits(low, high float32) error {
	return d.setLimits(tmp007RegTobjLow, tmp007RegTobjHigh, low, high)
}

// GetObjectLimits returns the object temperature limits in °C.
func (d *TMP007Full) GetObjectLimits() (low, high float32, err error) {
	return d.getLimits(tmp007RegTobjLow, tmp007RegTobjHigh)
}

// SetDieLimits sets the die temperature limits in °C (rounded to 0.5 °C, clamped to -256…+255.5 °C).
func (d *TMP007Full) SetDieLimits(low, high float32) error {
	return d.setLimits(tmp007RegTdieLow, tmp007RegTdieHigh, low, high)
}

// GetDieLimits returns the die temperature limits in °C.
func (d *TMP007Full) GetDieLimits() (low, high float32, err error) {
	return d.getLimits(tmp007RegTdieLow, tmp007RegTdieHigh)
}

// SetAlertMode selects the alert mode (INT/COMP): comparator = true for
// comparator mode, false for interrupt mode (latched flags).
func (d *TMP007Full) SetAlertMode(comparator bool) error {
	if comparator {
		return d.updateConfig(tmp007ConfigComp, tmp007ConfigComp)
	}
	return d.updateConfig(tmp007ConfigComp, 0)
}

// DeviceID returns the device ID register (0x0078).
func (d *TMP007Full) DeviceID() (uint16, error) { return d.readWord(tmp007RegDeviceID) }

// GetCoefficients returns the calibration coefficients.
func (d *TMP007Full) GetCoefficients() (TMP007Coefficients, error) {
	var v [9]float32
	for i, c := range tmp007Coeffs {
		word, err := d.readWord(c.reg)
		if err != nil {
			return TMP007Coefficients{}, err
		}
		word >>= c.shift
		counts := float32(word)
		if c.isSigned {
			counts = float32(tmp007Signed(word, c.bits))
		}
		v[i] = counts * c.lsb
	}
	return TMP007Coefficients{S0: v[0], A1: v[1], A2: v[2], B0: v[3], B1: v[4], B2: v[5], C2: v[6], TC0: v[7], TC1: v[8]}, nil
}

// SetCoefficient writes one calibration coefficient (index TMP007Coeff*) to
// its volatile register; the value is lost at reset. The nonvolatile store
// command is deliberately not supported.
func (d *TMP007Full) SetCoefficient(which int, value float32) error {
	if which < 0 || which >= len(tmp007Coeffs) {
		return ErrTMP007Coefficient
	}
	c := tmp007Coeffs[which]
	steps := value / c.lsb
	var counts int64
	if steps >= 0 {
		counts = int64(steps + 0.5)
	} else {
		counts = -int64(-steps + 0.5)
	}
	lo, hi := int64(0), (int64(1)<<c.bits)-1
	if c.isSigned {
		lo, hi = -(int64(1) << (c.bits - 1)), (int64(1)<<(c.bits-1))-1
	}
	if counts < lo {
		counts = lo
	}
	if counts > hi {
		counts = hi
	}
	word := uint16((uint32(counts) & ((1 << c.bits) - 1)) << c.shift)
	return d.writeWord(c.reg, word)
}

// SetCoefficients writes all nine calibration coefficients to the volatile registers.
func (d *TMP007Full) SetCoefficients(c TMP007Coefficients) error {
	values := [9]float32{c.S0, c.A1, c.A2, c.B0, c.B1, c.B2, c.C2, c.TC0, c.TC1}
	for i, v := range values {
		if err := d.SetCoefficient(i, v); err != nil {
			return err
		}
	}
	return nil
}

// EnableInterrupt enables interrupt sources (TMP007Source*, bit-or) in
// STATUS_MASK and the ALERT pin (ALRTEN).
func (d *TMP007Full) EnableInterrupt(source uint16) error {
	if source == 0 || source&^tmp007SourceMask != 0 {
		return ErrTMP007Source
	}
	mask, err := d.readWord(tmp007RegStatusMask)
	if err != nil {
		return err
	}
	return d.writeWord(tmp007RegStatusMask, mask|tmp007StatusAlrten|source)
}

// DisableInterrupt disables interrupt sources (TMP007Source*, bit-or) in STATUS_MASK.
func (d *TMP007Full) DisableInterrupt(source uint16) error {
	if source == 0 || source&^tmp007SourceMask != 0 {
		return ErrTMP007Source
	}
	mask, err := d.readWord(tmp007RegStatusMask)
	if err != nil {
		return err
	}
	return d.writeWord(tmp007RegStatusMask, mask&^source)
}

// PollInterrupt reads STATUS (clears latched interrupt-mode flags); test the
// result against the TMP007Source* masks.
func (d *TMP007Full) PollInterrupt() (uint16, error) { return d.readWord(tmp007RegStatus) }

// OnInterrupt subscribes callback to ALERT events; enable the wanted sources
// first with EnableInterrupt. Delivery uses the connection's IntPin on the
// falling edge (ALERT is active low) when one is wired; otherwise a polling
// input pin reads STATUS once per conversion time and reports an enabled flag.
// The callback receives the STATUS word.
func (d *TMP007Full) OnInterrupt(callback func(status uint16)) error {
	d.mu.Lock()
	if d.unsubscribe != nil {
		d.unsubscribe()
		d.unsubscribe = nil
	}
	if d.pollPin != nil {
		_ = d.pollPin.Close()
		d.pollPin = nil
	}
	d.callback = callback
	d.mu.Unlock()

	pin := d.conn.IntPin()
	if pin == nil {
		period, err := d.ConversionTime()
		if err != nil {
			return err
		}
		poll := connection.NewPollingInputPin(time.Duration(period * float32(time.Second)))
		d.mu.Lock()
		d.pollPin = poll
		d.mu.Unlock()
		pin = poll
	}
	unsub := pin.OnEdge(connection.Falling, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops delivery.
func (d *TMP007Full) OffInterrupt() error {
	d.mu.Lock()
	unsub := d.unsubscribe
	d.unsubscribe = nil
	d.callback = nil
	poll := d.pollPin
	d.pollPin = nil
	d.mu.Unlock()

	if unsub != nil {
		unsub()
	}
	if poll != nil {
		return poll.Close()
	}
	return nil
}

func (d *TMP007Full) handleEdge() {
	d.mu.Lock()
	cb := d.callback
	polling := d.pollPin != nil
	d.mu.Unlock()
	if cb == nil {
		return
	}
	status, err := d.PollInterrupt()
	if err != nil {
		return
	}
	if polling {
		mask, err := d.readWord(tmp007RegStatusMask)
		if err != nil || status&mask&tmp007SourceMask == 0 {
			return
		}
	}
	cb(status)
}
