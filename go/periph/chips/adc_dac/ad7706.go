// Package adcdac contains drivers for analog-to-digital and digital-to-analog
// converters (ADCs and DACs).
package adcdac

import (
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// The AD7706 and the AD7705 are protocol-identical except for the channel count. The register
// map and register-level helpers live in ad7705.go; the drivers below serve both chips, with the
// channel count and the error-message prefix as parameters (AD7705Minimal is an alias of
// AD7706Minimal, AD7705Full embeds the same full-interface methods).
const ch3 uint8 = 0x03

// channelConst maps a channel number (1..c.channels) to its Communication Register code.
func (c *AD7706Minimal) channelConst(channel uint8) (uint8, error) {
	switch {
	case channel == 1:
		return ch1, nil
	case channel == 2:
		return ch2, nil
	case channel == 3 && c.channels == 3:
		return ch3, nil
	}
	if c.channels == 3 {
		return 0, fmt.Errorf("%s: channel must be 1, 2, or 3", c.name)
	}
	return 0, fmt.Errorf("%s: channel must be 1 or 2", c.name)
}

// AD7706Minimal is the AD7706 3-channel, 16-bit sigma-delta ADC — minimal
// interface: reads calibrated voltage from Channel 1 (AIN1 relative to COMMON)
// with sensible defaults.
//
// Default configuration baked in at construction: gain 1, bipolar, unbuffered,
// 50 Hz output rate on a 2.4576/4.9152 MHz clock or 20 Hz on 1/2 MHz, with
// Channel 1 self-calibrated once. DRDY is polled over SPI by inspecting bit 7
// of the Communication Register, matching the datasheet's 3-wire microcontroller
// interface technique (no dedicated DRDY GPIO required).
type AD7706Minimal struct {
	conn      connection.Connection
	vref      float64
	mclkHz    uint32
	gain      uint8
	bipolar   bool
	buffered  bool
	gain2     uint8
	bipolar2  bool
	buffered2 bool
	gain3     uint8
	bipolar3  bool
	buffered3 bool
	resetPin  connection.OutputPin // nil if RESET is not wired
	channels  uint8                // 3 (AD7706) or 2 (AD7705)
	name      string               // error-message prefix
}

// NewAD7706Minimal creates and initialises the AD7706.
//
// vref is the reference voltage in V (REF IN(+) − REF IN(−)). mclkHz must be
// one of MCLK1MHz, MCLK2MHz, MCLK2_4576MHz, MCLK4_9152MHz. resetPin may be
// nil if RESET is not wired; when supplied, a hardware reset pulse is issued
// before configuration.
func NewAD7706Minimal(conn connection.Connection, vref float64, mclkHz uint32, resetPin connection.OutputPin) (*AD7706Minimal, error) {
	return newAD770xMinimal(conn, vref, mclkHz, resetPin, 3, "ad7706")
}

func newAD770xMinimal(conn connection.Connection, vref float64, mclkHz uint32, resetPin connection.OutputPin, channels uint8, name string) (*AD7706Minimal, error) {
	if mclkHz != MCLK1MHz && mclkHz != MCLK2MHz && mclkHz != MCLK2_4576MHz && mclkHz != MCLK4_9152MHz {
		return nil, fmt.Errorf("%s: mclkHz must be 1000000, 2000000, 2457600, or 4915200", name)
	}
	c := &AD7706Minimal{
		conn:      conn,
		vref:      vref,
		mclkHz:    mclkHz,
		gain:      1,
		bipolar:   true,
		buffered:  false,
		gain2:     1,
		bipolar2:  true,
		buffered2: false,
		gain3:     1,
		bipolar3:  true,
		buffered3: false,
		resetPin:  resetPin,
		channels:  channels,
		name:      name,
	}
	if err := c.Init(); err != nil {
		return nil, err
	}
	return c, nil
}

// hardwareReset pulses RESET low for >=200 ns then high again.
func (c *AD7706Minimal) hardwareReset() error {
	if err := c.resetPin.Set(false); err != nil {
		return err
	}
	time.Sleep(200 * time.Nanosecond)
	return c.resetPin.Set(true)
}

// Init re-runs the initialisation sequence (optional hardware reset, Clock
// Register, self-calibrate Channel 1).
func (c *AD7706Minimal) Init() error {
	if c.resetPin != nil {
		if err := c.hardwareReset(); err != nil {
			return err
		}
	}
	defaultRate := fsRates1MHz[0]
	if c.mclkHz >= MCLK2_4576MHz {
		defaultRate = fsRates2_4MHz[0]
	}
	if err := configureClock(c.conn, c.mclkHz, defaultRate, ch1); err != nil {
		return err
	}
	setup := modeSelfCal | gainBits[0] | bipolar | unbuffered | fsyncRun
	if err := writeRegChannel(c.conn, regSETUP, uint32(setup), ch1, 1); err != nil {
		return err
	}
	return waitDRDY(c.conn)
}

// ReadRaw blocks until DRDY, then reads and returns the raw 16-bit Data
// Register code on Channel 1.
func (c *AD7706Minimal) ReadRaw() (uint16, error) {
	if err := waitDRDY(c.conn); err != nil {
		return 0, err
	}
	v, err := readRegChannel(c.conn, regDATA, ch1, 2)
	if err != nil {
		return 0, err
	}
	return uint16(v), nil
}

// ReadVoltage blocks until DRDY, then returns the input voltage on Channel 1 in V.
func (c *AD7706Minimal) ReadVoltage() (float64, error) {
	code, err := c.ReadRaw()
	if err != nil {
		return 0, err
	}
	return codeToVoltage(code, c.gain, c.bipolar, c.vref), nil
}

// AD7706Full is the AD7706 full driver — adds per-channel configuration,
// calibration, and power control.
//
// Embeds AD7706Minimal via struct embedding so its methods are promoted onto
// AD7706Full automatically — no delegate methods to write by hand.
type AD7706Full struct {
	AD7706Minimal
	ad770xFull
}

// ad770xFull carries the full-interface methods shared by AD7706Full and AD7705Full; it points at
// the embedding struct's minimal driver.
type ad770xFull struct {
	*AD7706Minimal
}

// NewAD7706Full creates and initialises the AD7706. resetPin may be nil if
// RESET is not wired.
func NewAD7706Full(conn connection.Connection, vref float64, mclkHz uint32, resetPin connection.OutputPin) (*AD7706Full, error) {
	min, err := NewAD7706Minimal(conn, vref, mclkHz, resetPin)
	if err != nil {
		return nil, err
	}
	f := &AD7706Full{AD7706Minimal: *min}
	f.ad770xFull.AD7706Minimal = &f.AD7706Minimal
	return f, nil
}

// channelState returns the gain/bipolar/buffered state last set by
// Configure() for the given channel.
func (c *ad770xFull) channelState(channel uint8) (gain uint8, bipolarFlag bool, bufferedFlag bool) {
	switch channel {
	case 2:
		return c.gain2, c.bipolar2, c.buffered2
	case 3:
		return c.gain3, c.bipolar3, c.buffered3
	default:
		return c.gain, c.bipolar, c.buffered
	}
}

// Configure writes the Setup and Clock Registers for the given channel.
// Does not calibrate — call SelfCalibrate() (or one of the system-calibration
// methods) afterward.
func (c *ad770xFull) Configure(channel uint8, gain uint8, bipolarFlag bool, bufferedFlag bool, outputRateHz uint16) error {
	ch, err := c.channelConst(channel)
	if err != nil {
		return err
	}
	if _, ok := gainToIdx[gain]; !ok {
		return fmt.Errorf("%s: gain must be one of 1, 2, 4, 8, 16, 32, 64, 128", c.name)
	}
	rates := fsRates1MHz
	if c.mclkHz >= MCLK2_4576MHz {
		rates = fsRates2_4MHz
	}
	rateOK := false
	for _, r := range rates {
		if r == outputRateHz {
			rateOK = true
			break
		}
	}
	if !rateOK {
		return fmt.Errorf("%s: output_rate_hz must be one of %v Hz", c.name, rates)
	}

	if err := configureClock(c.conn, c.mclkHz, outputRateHz, ch); err != nil {
		return err
	}

	var bu uint8 = bipolar
	if !bipolarFlag {
		bu = unipolar
	}
	var bufBit uint8 = unbuffered
	if bufferedFlag {
		bufBit = buffered
	}
	gainIdx := gainToIdx[gain]
	setup := modeNormal | gainBits[gainIdx] | bu | bufBit | fsyncRun
	if err := writeRegChannel(c.conn, regSETUP, uint32(setup), ch, 1); err != nil {
		return err
	}
	switch channel {
	case 2:
		c.gain2 = gain
		c.bipolar2 = bipolarFlag
		c.buffered2 = bufferedFlag
	case 3:
		c.gain3 = gain
		c.bipolar3 = bipolarFlag
		c.buffered3 = bufferedFlag
	default:
		c.gain = gain
		c.bipolar = bipolarFlag
		c.buffered = bufferedFlag
	}
	return nil
}

// ReadRawChannel blocks until DRDY, then reads the raw 16-bit code for the channel.
func (c *ad770xFull) ReadRawChannel(channel uint8) (uint16, error) {
	ch, err := c.channelConst(channel)
	if err != nil {
		return 0, err
	}
	if err := waitDRDY(c.conn); err != nil {
		return 0, err
	}
	v, err := readRegChannel(c.conn, regDATA, ch, 2)
	if err != nil {
		return 0, err
	}
	return uint16(v), nil
}

// ReadVoltageChannel blocks until DRDY, then returns the input voltage on the channel in V.
func (c *ad770xFull) ReadVoltageChannel(channel uint8) (float64, error) {
	code, err := c.ReadRawChannel(channel)
	if err != nil {
		return 0, err
	}
	gain, bipolarFlag, _ := c.channelState(channel)
	return codeToVoltage(code, gain, bipolarFlag, c.vref), nil
}

// SelfCalibrate runs an internal self-calibration on the channel.
func (c *ad770xFull) SelfCalibrate(channel uint8) error {
	return c.runCalibration(channel, modeSelfCal)
}

// SystemCalibrateZero runs a zero-scale system calibration. The caller must
// present the zero-scale voltage at AIN before calling and hold it stable
// until this returns.
func (c *ad770xFull) SystemCalibrateZero(channel uint8) error {
	return c.runCalibration(channel, modeZeroSys)
}

// SystemCalibrateFull runs a full-scale system calibration. The caller must
// present the full-scale voltage at AIN before calling and hold it stable
// until this returns.
func (c *ad770xFull) SystemCalibrateFull(channel uint8) error {
	return c.runCalibration(channel, modeFullSys)
}

func (c *ad770xFull) runCalibration(channel uint8, mode uint8) error {
	ch, err := c.channelConst(channel)
	if err != nil {
		return err
	}
	gain, bipolarFlag, bufferedFlag := c.channelState(channel)
	var bu uint8 = bipolar
	if !bipolarFlag {
		bu = unipolar
	}
	var bufBit uint8 = unbuffered
	if bufferedFlag {
		bufBit = buffered
	}
	gainIdx := gainToIdx[gain]
	setup := mode | gainBits[gainIdx] | bu | bufBit | fsyncRun
	if err := writeRegChannel(c.conn, regSETUP, uint32(setup), ch, 1); err != nil {
		return err
	}
	return waitDRDY(c.conn)
}

// GetOffsetCalibration reads the 24-bit Zero-Scale Calibration Register for the channel.
func (c *ad770xFull) GetOffsetCalibration(channel uint8) (uint32, error) {
	ch, err := c.channelConst(channel)
	if err != nil {
		return 0, err
	}
	return readRegChannel(c.conn, regOFFSET, ch, 3)
}

// SetOffsetCalibration writes a 24-bit Zero-Scale Calibration Register for the channel.
func (c *ad770xFull) SetOffsetCalibration(value uint32, channel uint8) error {
	ch, err := c.channelConst(channel)
	if err != nil {
		return err
	}
	return writeRegChannel(c.conn, regOFFSET, value&0xFFFFFF, ch, 3)
}

// GetGainCalibration reads the 24-bit Full-Scale Calibration Register for the channel.
func (c *ad770xFull) GetGainCalibration(channel uint8) (uint32, error) {
	ch, err := c.channelConst(channel)
	if err != nil {
		return 0, err
	}
	return readRegChannel(c.conn, regGAIN, ch, 3)
}

// SetGainCalibration writes a 24-bit Full-Scale Calibration Register for the channel.
func (c *ad770xFull) SetGainCalibration(value uint32, channel uint8) error {
	ch, err := c.channelConst(channel)
	if err != nil {
		return err
	}
	return writeRegChannel(c.conn, regGAIN, value&0xFFFFFF, ch, 3)
}

// Standby enters standby/power-down (~10 µA). Registers are retained.
func (c *ad770xFull) Standby() error {
	comm := []byte{commByte(regCOMM, false, ch1) | stbySleep}
	return c.conn.Write(comm)
}

// Wakeup exits standby and blocks until a fresh conversion is available.
func (c *ad770xFull) Wakeup() error {
	comm := []byte{commByte(regCOMM, false, ch1) | stbyRun}
	if err := c.conn.Write(comm); err != nil {
		return err
	}
	return waitDRDY(c.conn)
}

// Reset pulses the hardware RESET line. Requires a resetPin to have been
// supplied at construction. All registers return to power-on defaults —
// re-run Configure and a calibration afterward.
func (c *ad770xFull) Reset() error {
	if c.resetPin == nil {
		return fmt.Errorf("%s: reset requires resetPin to have been supplied at construction", c.name)
	}
	return c.hardwareReset()
}
