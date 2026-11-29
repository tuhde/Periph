// TSL2591 — very-high-sensitivity light-to-digital converter (ams OSRAM).
//
// Channel 0 responds to visible and infrared light, channel 1 to infrared;
// the two 16-bit integrating ADC counts are combined with the ams DN40
// formula into lux (dynamic range about 600 000 000 : 1). Gain is selectable
// in four steps (low 1×, medium ≈ 25×, high ≈ 428×, maximum ≈ 9876×) and the
// integration time in six steps (100–600 ms). A persistence-filtered and a
// no-persist threshold window on channel 0 drive the open-drain INT pin. The
// I²C address is fixed at 0x29.
//
// Every register access starts with the command byte 0xA0 | register; both
// channels are read in one 4-byte block read (0xB4) so the pair belongs to
// one integration. Special functions (set / clear interrupt) are single
// command bytes.

package light

import (
	"errors"
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	tsl2591Cmd       uint8 = 0xA0
	tsl2591RegEnable uint8 = 0x00
	tsl2591RegConfig uint8 = 0x01
	tsl2591RegID     uint8 = 0x12
	tsl2591RegStatus uint8 = 0x13
	tsl2591RegC0L    uint8 = 0x14
	tsl2591EnPON     uint8 = 0x01
	tsl2591EnAEN     uint8 = 0x02
	tsl2591StAValid  uint8 = 0x01
	tsl2591PollMs          = 5
)

// TSL2591I2CAddress is the fixed 7-bit I²C address.
const TSL2591I2CAddress uint8 = 0x29

// TSL2591DeviceID is the value of the ID register.
const TSL2591DeviceID uint8 = 0x50

// Gain settings (CONFIG.AGAIN).
const (
	TSL2591GainLow    uint8 = 0x00 // 1×
	TSL2591GainMedium uint8 = 0x10 // ≈ 25×
	TSL2591GainHigh   uint8 = 0x20 // ≈ 428×
	TSL2591GainMax    uint8 = 0x30 // ≈ 9876×
)

// Integration time settings (CONFIG.ATIME).
const (
	TSL2591ATime100ms uint8 = 0 // full scale 36863
	TSL2591ATime200ms uint8 = 1
	TSL2591ATime300ms uint8 = 2
	TSL2591ATime400ms uint8 = 3
	TSL2591ATime500ms uint8 = 4
	TSL2591ATime600ms uint8 = 5
)

var (
	// Nominal gain factors of the ams formula, indexed by AGAIN (gain >> 4).
	tsl2591GainFactor = [4]float64{1, 25, 428, 9876}
	tsl2591LuxDF      = 408.0 // glass attenuation × device factor of the ams DN40 formula
	tsl2591WaitScale  = 1.0   // multiplier for every wait; unit tests set it to 0
)

// ErrTSL2591ID is returned when the ID register does not read 0x50.
var ErrTSL2591ID = errors.New("tsl2591: unexpected device ID")

// ErrTSL2591Timeout is returned when STATUS.AVALID does not come up within one integration time.
var ErrTSL2591Timeout = errors.New("tsl2591: timeout waiting for AVALID")

// ErrTSL2591Argument is returned for an out-of-range argument.
var ErrTSL2591Argument = errors.New("tsl2591: argument out of range")

// TSL2591SaturatedError is returned when a channel count is at or above the
// full-scale count of the integration time.
type TSL2591SaturatedError struct {
	Ch0, Ch1 uint16
}

func (e *TSL2591SaturatedError) Error() string {
	return fmt.Sprintf("tsl2591: channel saturated (ch0=%d, ch1=%d)", e.Ch0, e.Ch1)
}

func tsl2591Sleep(ms int) {
	if d := time.Duration(float64(ms) * tsl2591WaitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

func tsl2591ValidGain(gain uint8) bool {
	return gain&0x0F == 0 && gain <= TSL2591GainMax
}

// TSL2591SaturationCount returns the full-scale ADC count of an integration
// time: 36863 for 100 ms, 65535 for 200 ms and longer.
func TSL2591SaturationCount(atime uint8) uint16 {
	if atime == TSL2591ATime100ms {
		return 36863
	}
	return 65535
}

// TSL2591CalculateLux converts raw counts into lux with the ams DN40 formula:
// cpl = atime_ms × again / 408, lux = (ch0 − ch1)(1 − ch1/ch0) / cpl with the
// nominal gain factors 1 / 25 / 428 / 9876. It returns 0 for ch0 = 0 and
// ErrTSL2591Argument for an invalid gain or atime.
func TSL2591CalculateLux(ch0, ch1 uint16, gain, atime uint8) (float32, error) {
	if !tsl2591ValidGain(gain) || atime > TSL2591ATime600ms {
		return 0, ErrTSL2591Argument
	}
	if ch0 == 0 {
		return 0, nil
	}
	c0, c1 := float64(ch0), float64(ch1)
	cpl := (float64(atime+1) * 100 * tsl2591GainFactor[gain>>4]) / tsl2591LuxDF
	return float32((c0 - c1) * (1 - c1/c0) / cpl), nil
}

// TSL2591Minimal is the TSL2591 ambient light sensor — minimal interface.
// It verifies the device ID, enables continuous ALS conversion at medium gain
// (≈ 25×) and 100 ms integration and reads the illuminance in lux.
type TSL2591Minimal struct {
	conn   connection.RegisterConnection
	gain   uint8
	atime  uint8
	enable uint8
}

// NewTSL2591Minimal runs the initialization sequence: check ID = 0x50
// (ErrTSL2591ID otherwise), CONFIG ← 0x10 (medium gain, 100 ms), ENABLE ← 0x03
// (PON | AEN) and wait for STATUS.AVALID (ErrTSL2591Timeout).
func NewTSL2591Minimal(conn connection.RegisterConnection) (*TSL2591Minimal, error) {
	d := &TSL2591Minimal{conn: conn}
	id, err := d.readByte(tsl2591RegID)
	if err != nil {
		return nil, err
	}
	if id != TSL2591DeviceID {
		return nil, ErrTSL2591ID
	}
	if err := d.applyDefaults(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *TSL2591Minimal) readByte(reg uint8) (uint8, error) {
	buf, err := d.conn.ReadReg(uint32(tsl2591Cmd|reg), 1)
	if err != nil {
		return 0, err
	}
	return buf[0], nil
}

func (d *TSL2591Minimal) writeByte(reg, value uint8) error {
	return d.conn.WriteReg(uint32(tsl2591Cmd|reg), []byte{value})
}

func (d *TSL2591Minimal) applyDefaults() error {
	d.gain, d.atime, d.enable = TSL2591GainMedium, TSL2591ATime100ms, tsl2591EnPON|tsl2591EnAEN
	if err := d.writeByte(tsl2591RegConfig, d.gain|d.atime); err != nil {
		return err
	}
	if err := d.writeByte(tsl2591RegEnable, d.enable); err != nil {
		return err
	}
	return d.waitValid()
}

func (d *TSL2591Minimal) waitValid() error {
	timeoutMs := (int(d.atime)+1)*110 + 10
	for i := 0; i < timeoutMs/tsl2591PollMs+1; i++ {
		v, err := d.readByte(tsl2591RegStatus)
		if err != nil {
			return err
		}
		if v&tsl2591StAValid != 0 {
			return nil
		}
		tsl2591Sleep(tsl2591PollMs)
	}
	return ErrTSL2591Timeout
}

func (d *TSL2591Minimal) readChannels() (ch0, ch1 uint16, err error) {
	if err := d.waitValid(); err != nil {
		return 0, 0, err
	}
	buf, err := d.conn.ReadReg(uint32(tsl2591Cmd|tsl2591RegC0L), 4)
	if err != nil {
		return 0, 0, err
	}
	return uint16(buf[0]) | uint16(buf[1])<<8, uint16(buf[2]) | uint16(buf[3])<<8, nil
}

func (d *TSL2591Minimal) luxFrom(ch0, ch1 uint16) (float32, error) {
	limit := TSL2591SaturationCount(d.atime)
	if ch0 >= limit || ch1 >= limit {
		return 0, &TSL2591SaturatedError{Ch0: ch0, Ch1: ch1}
	}
	return TSL2591CalculateLux(ch0, ch1, d.gain, d.atime)
}

// Read returns the illuminance in lux: it waits for AVALID, block-reads both
// channels and applies the ams formula; 0 when channel 0 reads 0. A channel at
// or above 36863 (100 ms) / 65535 (200 ms and longer) gives a
// *TSL2591SaturatedError.
func (d *TSL2591Minimal) Read() (float32, error) {
	ch0, ch1, err := d.readChannels()
	if err != nil {
		return 0, err
	}
	return d.luxFrom(ch0, ch1)
}
