package adcdac

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ADS1014I2CAddress is the default 7-bit I²C address (ADDR = GND). The ADDR
// strap selects any address in 0x48-0x4B.
const ADS1014I2CAddress uint8 = 0x48

// ADS1014 programmable-gain amplifier settings (PGA[2:0]).
const (
	ADS1014PGA6_144 uint8 = 0 // ±6.144 V
	ADS1014PGA4_096 uint8 = 1 // ±4.096 V
	ADS1014PGA2_048 uint8 = 2 // ±2.048 V (default)
	ADS1014PGA1_024 uint8 = 3 // ±1.024 V
	ADS1014PGA0_512 uint8 = 4 // ±0.512 V
	ADS1014PGA0_256 uint8 = 5 // ±0.256 V
)

// ADS1014 data-rate codes (DR[2:0]).
const (
	ADS1014DR128  uint8 = 0
	ADS1014DR250  uint8 = 1
	ADS1014DR490  uint8 = 2
	ADS1014DR920  uint8 = 3
	ADS1014DR1600 uint8 = 4 // default
	ADS1014DR2400 uint8 = 5
	ADS1014DR3300 uint8 = 6
)

// ADS1014 comparator mode, polarity and queue settings.
const (
	ADS1014CompTraditional uint8 = 0
	ADS1014CompWindow      uint8 = 1
	ADS1014ActiveLow       uint8 = 0
	ADS1014ActiveHigh      uint8 = 1
	ADS1014Queue1          uint8 = 0 // assert after 1 out-of-range conversion
	ADS1014Queue2          uint8 = 1 // after 2
	ADS1014Queue4          uint8 = 2 // after 4
)

// ADS1014 interrupt sources — only one can drive ALERT/RDY at a time.
const (
	ADS1014SourceConversionReady uint8 = 0x01
	ADS1014SourceComparator      uint8 = 0x02
)

// ErrADS1014InvalidArgument is returned for an argument outside its
// documented range, or for comparator thresholds with high ≤ low. No bus
// transaction is made.
var ErrADS1014InvalidArgument = errors.New("ADS1014: invalid argument")

// ADS1014Minimal is the minimal ADS1014 interface: single-shot reads of
// AIN0 − AIN1.
//
// ADS1014 12-bit I²C ΔΣ ADC with PGA and programmable comparator (Texas
// Instruments). Registers are 16-bit, big-endian, addressed through a
// persistent Address Pointer. Defaults: ±2.048 V range (1 mV/LSB), 1600 SPS,
// single-shot, comparator disabled. The whole Config word is written for
// every conversion.
//
// Implementation shared with the ADS111x family (ads111x.go, 12-bit variant).
type ADS1014Minimal struct {
	*ads111xBase
}

// NewADS1014Minimal creates an ADS1014Minimal. The chip has no ID register,
// so no bus transaction is made.
func NewADS1014Minimal(conn connection.RegisterConnection) (*ADS1014Minimal, error) {
	return &ADS1014Minimal{newADS101xBase(conn, ErrADS1014InvalidArgument)}, nil
}

// ReadRaw runs one single-shot conversion of AIN0 − AIN1 and returns the
// 12-bit two's-complement code (-2048…2047). It writes the whole Config word
// with OS = 1, polls OS until the chip is idle again, then reads CONVERSION.
func (d *ADS1014Minimal) ReadRaw() (int16, error) {
	return d.convert(0)
}

// ReadVoltage runs one single-shot conversion and returns AIN0 − AIN1 in
// volts (raw × full-scale / 2048).
func (d *ADS1014Minimal) ReadVoltage() (float32, error) {
	raw, err := d.ReadRaw()
	return float32(raw) * d.lsb(), err
}

// ADS1014Full extends ADS1014Minimal with PGA gain, data rate, continuous
// conversion, the programmable comparator and the Level-2 ALERT/RDY
// interrupt API.
type ADS1014Full struct {
	*ADS1014Minimal
}

// NewADS1014Full creates an ADS1014Full; no bus transaction is made.
func NewADS1014Full(conn connection.RegisterConnection) (*ADS1014Full, error) {
	m, err := NewADS1014Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &ADS1014Full{m}, nil
}

// SetGain selects the full-scale range used by all following reads
// (ADS1014PGA*). Thresholds must be rewritten after a gain change. Values
// above 5 (which alias ±0.256 V) return ErrADS1014InvalidArgument.
func (d *ADS1014Full) SetGain(pga uint8) error {
	return d.setGain(pga)
}

// GetGain returns the configured PGA code (0-5).
func (d *ADS1014Full) GetGain() uint8 {
	return d.pga
}

// FullScale returns ±FSR in volts for the current gain: 6.144, 4.096, 2.048,
// 1.024, 0.512 or 0.256.
func (d *ADS1014Full) FullScale() float32 {
	return d.fullScale()
}

// LSB returns the size of one conversion code in volts: FullScale() / 2048.
func (d *ADS1014Full) LSB() float32 {
	return d.lsb()
}

// SetDataRate selects the conversion data rate (ADS1014DR*). A value above 6
// (7 aliases 3300 SPS) returns ErrADS1014InvalidArgument.
func (d *ADS1014Full) SetDataRate(dr uint8) error {
	return d.setDataRate(dr)
}

// GetDataRate returns the configured DR code (0-6).
func (d *ADS1014Full) GetDataRate() uint8 {
	return d.dr
}

// DataRateSPS returns the samples per second of the current setting.
func (d *ADS1014Full) DataRateSPS() uint16 {
	return d.rates[d.dr]
}

// StartContinuous starts continuous conversion (MODE = 0) at the current
// data rate.
func (d *ADS1014Full) StartContinuous() error {
	return d.startContinuous(0)
}

// ReadContinuousRaw reads the most recent completed result without touching
// Config (valid at least 1/DR after StartContinuous).
func (d *ADS1014Full) ReadContinuousRaw() (int16, error) {
	return d.readContinuousRaw()
}

// ReadContinuous reads the most recent completed result in volts: raw × LSB().
func (d *ADS1014Full) ReadContinuous() (float32, error) {
	raw, err := d.readContinuousRaw()
	return float32(raw) * d.lsb(), err
}

// StopContinuous stops continuous conversion (MODE = 1, single-shot /
// power-down).
func (d *ADS1014Full) StopContinuous() error {
	return d.stopContinuous()
}

// IsConverting reports whether a single-shot conversion is running (OS = 0;
// only meaningful in single-shot mode).
func (d *ADS1014Full) IsConverting() (bool, error) {
	return d.isConverting()
}

// ReadConfig reads the raw 16-bit CONFIG register.
func (d *ADS1014Full) ReadConfig() (uint16, error) {
	return d.readReg(ads111xRegConfig)
}

// Reset writes the reset values back (CONFIG 0x8583, LO_THRESH 0x8000,
// HI_THRESH 0x7FFF) and clears the cached settings. It is not an I²C
// general-call reset.
func (d *ADS1014Full) Reset() error {
	return d.reset(true)
}

// ConfigureComparator configures the comparator and enables it as the
// ALERT/RDY source. mode is ADS1014CompTraditional or ADS1014CompWindow;
// polarity ADS1014ActiveLow or ADS1014ActiveHigh; latch holds the alert until
// CONVERSION is read; queue is ADS1014Queue1, Queue2 or Queue4. An
// out-of-range argument returns ErrADS1014InvalidArgument.
func (d *ADS1014Full) ConfigureComparator(mode, polarity uint8, latch bool, queue uint8) error {
	return d.configureComparator(mode, polarity, latch, queue)
}

// DisableComparator disables the comparator (COMP_QUE = 11); ALERT/RDY goes
// high-impedance.
func (d *ADS1014Full) DisableComparator() error {
	return d.disableComparator()
}

// SetLowThresholdRaw writes the comparator low threshold (LO_THRESH =
// raw << 4); raw is a 12-bit two's-complement code, -2048…2047.
func (d *ADS1014Full) SetLowThresholdRaw(raw int16) error {
	return d.setLowThresholdRaw(raw)
}

// SetHighThresholdRaw writes the comparator high threshold (HI_THRESH =
// raw << 4); raw is a 12-bit two's-complement code, -2048…2047.
func (d *ADS1014Full) SetHighThresholdRaw(raw int16) error {
	return d.setHighThresholdRaw(raw)
}

// SetThresholds writes both thresholds from volts, converted with LSB() and
// clamped to the code range. high ≤ low returns ErrADS1014InvalidArgument.
func (d *ADS1014Full) SetThresholds(low, high float32) error {
	return d.setThresholds(low, high)
}

// GetThresholdsRaw reads both thresholds back as sign-extended 12-bit codes.
func (d *ADS1014Full) GetThresholdsRaw() (low, high int16, err error) {
	return d.getThresholdsRaw()
}

// ClearAlert releases a latched comparator output by reading CONVERSION.
func (d *ADS1014Full) ClearAlert() error {
	return d.clearAlert()
}

// EnableInterrupt routes one source to ALERT/RDY; the other is disabled.
// ADS1014SourceConversionReady writes HI_THRESH = 0x8000 and LO_THRESH =
// 0x0000 and sets COMP_QUE = 00. ADS1014SourceComparator restores the
// thresholds last set through the driver and the configured queue; it
// returns ErrADS1014InvalidArgument when those have high ≤ low.
func (d *ADS1014Full) EnableInterrupt(source uint8) error {
	return d.enableInterrupt(source)
}

// DisableInterrupt releases ALERT/RDY (COMP_QUE = 11). The two sources share
// the pin, so it is released whichever source is named.
func (d *ADS1014Full) DisableInterrupt(source uint8) error {
	return d.disableComparator()
}

// PollInterrupt reports whether the enabled source is asserted. The chip has
// no interrupt-status register: with an IntPin on the connection the
// ALERT/RDY level is sampled against COMP_POL (and a latched comparator
// alert is cleared by reading CONVERSION); without a pin,
// ADS1014SourceConversionReady falls back to CONFIG.OS (single-shot only)
// and ADS1014SourceComparator returns 0. It returns the enabled
// ADS1014Source* constant if asserted, else 0.
func (d *ADS1014Full) PollInterrupt() (uint8, error) {
	return d.pollInterrupt()
}

// OnInterrupt subscribes callback to ALERT/RDY events; it receives the
// PollInterrupt value. With the connection's IntPin wired it fires on every
// asserting edge — falling for ADS1014ActiveLow, rising for ADS1014ActiveHigh
// (call EnableInterrupt first). Otherwise a polling goroutine calls back
// whenever the status changes.
func (d *ADS1014Full) OnInterrupt(callback func(status uint8)) error {
	return d.onInterrupt(callback)
}

// OffInterrupt unsubscribes and stops delivery.
func (d *ADS1014Full) OffInterrupt() error {
	return d.offInterrupt()
}
