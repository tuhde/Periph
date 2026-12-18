// MAG3110 3-axis magnetometer (Freescale / NXP Xtrinsic).
//
// ±1000 µT full scale, 16-bit signed output at 0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate
// with 16–128× oversampling, user offset registers, an 8-bit die temperature and a data-ready
// output (INT1, active high). I²C address 0x0E (the FXMS3110CD variant uses 0x0F). Data bursts
// start at OUT_X_MSB (0x01), big-endian X, Y, Z.

package magnetometer

import (
	"errors"
	"github.com/tuhde/Periph/go/periph"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	mag3110RegDRStatus uint32 = 0x00
	mag3110RegOutXMSB  uint32 = 0x01
	mag3110RegWhoAmI   uint32 = 0x07
	mag3110RegOffXMSB  uint32 = 0x09
	mag3110RegDieTemp  uint32 = 0x0F
	mag3110RegCtrl1    uint32 = 0x10
	mag3110RegCtrl2    uint32 = 0x11

	mag3110WhoAmIValue byte = 0xC4
	mag3110Ctrl1AC     byte = 0x01
	mag3110Ctrl1TM     byte = 0x02
	mag3110Ctrl1FR     byte = 0x04
	mag3110Ctrl1Def    byte = 0x01 // 80 Hz, OSR 16, active
	mag3110Ctrl2Auto   byte = 0x80
	mag3110Ctrl2Raw    byte = 0x20
	mag3110Ctrl2MagRst byte = 0x10
	mag3110DRZYXDR     byte = 0x08

	mag3110UTPerCount  = 0.1
	mag3110Timeout     = 100 * time.Millisecond
	mag3110Tick        = time.Millisecond
	mag3110OffsetLimit = 10000
)

// MAG3110Address is the default 7-bit I²C address.
const MAG3110Address uint8 = 0x0E

// Errors returned by the MAG3110 drivers.
var (
	// ErrMAG3110ID means WHO_AM_I is not 0xC4.
	ErrMAG3110ID = errors.New("mag3110: WHO_AM_I is not 0xC4")
	// ErrMAG3110Timeout means ZYXDR (or Mag_RST clearing) did not happen in time.
	ErrMAG3110Timeout = periph.NewTimeoutError("mag3110: timeout")
	// ErrMAG3110Arg means an argument was out of range.
	ErrMAG3110Arg = errors.New("mag3110: invalid argument")
)

// MAG3110Minimal is the MAG3110 driver, minimal interface: the magnetic field in µT with one
// call. Init starts continuous measurements at 80 Hz with OSR 16 and automatic magnetic sensor
// resets; user offsets are applied (RAW = 0, offsets 0).
type MAG3110Minimal struct {
	conn    connection.RegisterConnection
	mu      sync.Mutex
	fast    bool
	rawMode bool
	timeout time.Duration
	// sleep is replaceable in tests.
	sleep func(time.Duration)
}

// NewMAG3110Minimal creates the driver for a RegisterConnection (one register-address byte)
// bound to 0x0E. It does no bus access; call Init.
func NewMAG3110Minimal(conn connection.RegisterConnection) (*MAG3110Minimal, error) {
	if conn == nil {
		return nil, ErrMAG3110Arg
	}
	return &MAG3110Minimal{conn: conn, sleep: time.Sleep, timeout: mag3110Timeout}, nil
}

func (d *MAG3110Minimal) read8(reg uint32) (byte, error) {
	b, err := d.conn.ReadReg(reg, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *MAG3110Minimal) write8(reg uint32, v byte) error {
	return d.conn.WriteReg(reg, []byte{v})
}

// Init checks WHO_AM_I (0xC4), writes CTRL_REG2 = 0x80 (automatic magnetic sensor resets) and,
// through STANDBY, CTRL_REG1 = 0x01 (80 Hz, OSR 16, active).
func (d *MAG3110Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	id, err := d.read8(mag3110RegWhoAmI)
	if err != nil {
		return err
	}
	if id != mag3110WhoAmIValue {
		return ErrMAG3110ID
	}
	if err := d.write8(mag3110RegCtrl2, mag3110Ctrl2Auto); err != nil {
		return err
	}
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return err
	}
	if err := d.write8(mag3110RegCtrl1, c&^mag3110Ctrl1AC); err != nil {
		return err
	}
	d.fast = false
	d.rawMode = false
	d.timeout = mag3110Timeout
	return d.write8(mag3110RegCtrl1, mag3110Ctrl1Def)
}

func (d *MAG3110Minimal) waitReady() error {
	for waited := time.Duration(0); ; waited += mag3110Tick {
		s, err := d.read8(mag3110RegDRStatus)
		if err != nil {
			return err
		}
		if s&mag3110DRZYXDR != 0 {
			return nil
		}
		if waited >= d.timeout {
			return ErrMAG3110Timeout
		}
		d.sleep(mag3110Tick)
	}
}

// readData burst-reads the data registers from OUT_X_MSB (clears ZYXDR).
func (d *MAG3110Minimal) readData() ([3]int16, error) {
	var raw [3]int16
	if d.fast {
		b, err := d.conn.ReadReg(mag3110RegOutXMSB, 3)
		if err != nil {
			return raw, err
		}
		for i := 0; i < 3; i++ {
			raw[i] = int16(int8(b[i])) * 256
		}
		return raw, nil
	}
	b, err := d.conn.ReadReg(mag3110RegOutXMSB, 6)
	if err != nil {
		return raw, err
	}
	for i := 0; i < 3; i++ {
		raw[i] = int16(uint16(b[2*i])<<8 | uint16(b[2*i+1]))
	}
	return raw, nil
}

func (d *MAG3110Minimal) readRawLocked() ([3]int16, error) {
	if err := d.waitReady(); err != nil {
		return [3]int16{}, err
	}
	return d.readData()
}

func mag3110ToUT(raw [3]int16) (x, y, z float64) {
	return float64(raw[0]) * mag3110UTPerCount, float64(raw[1]) * mag3110UTPerCount, float64(raw[2]) * mag3110UTPerCount
}

// ReadRaw waits for new data (ZYXDR, timeout 100 ms at 80 Hz) and returns the signed counts.
func (d *MAG3110Minimal) ReadRaw() (x, y, z int16, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.readRawLocked()
	if err != nil {
		return 0, 0, 0, err
	}
	return raw[0], raw[1], raw[2], nil
}

// ReadField waits for new data (ZYXDR, timeout 100 ms at 80 Hz) and returns X, Y, Z in µT.
func (d *MAG3110Minimal) ReadField() (x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.readRawLocked()
	if err != nil {
		return 0, 0, 0, err
	}
	x, y, z = mag3110ToUT(raw)
	return x, y, z, nil
}

// MAG3110Full is the MAG3110 driver, full interface: data rate, standby/active, triggered
// measurement, fast read, raw mode, user offsets, die temperature, sensor reset, heading and
// the INT1 data-ready interrupt. It extends MAG3110Minimal.
type MAG3110Full struct {
	*MAG3110Minimal
	callback    func(x, y, z float64)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewMAG3110Full creates the full driver. It does no bus access; call Init. An IntPin on the
// connection (INT1) is used by OnInterrupt.
func NewMAG3110Full(conn connection.RegisterConnection) (*MAG3110Full, error) {
	m, err := NewMAG3110Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &MAG3110Full{MAG3110Minimal: m}, nil
}

// writeCtrl1 writes CTRL_REG1 through STANDBY; AC comes from v.
func (d *MAG3110Full) writeCtrl1(v byte) error {
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return err
	}
	if c&mag3110Ctrl1AC != 0 {
		if err := d.write8(mag3110RegCtrl1, c&^mag3110Ctrl1AC); err != nil {
			return err
		}
	}
	return d.write8(mag3110RegCtrl1, v)
}

func (d *MAG3110Full) writeCtrl2(extra byte) error {
	v := mag3110Ctrl2Auto | extra
	if d.rawMode {
		v |= mag3110Ctrl2Raw
	}
	return d.write8(mag3110RegCtrl2, v)
}

// SetRate selects the DR code whose ODR (80 / 2^(DR+OS) Hz) is nearest to odrHz for the given
// oversampling ratio (16, 32, 64 or 128). The chip passes through STANDBY and its mode is
// restored. Invalid arguments fail with ErrMAG3110Arg.
func (d *MAG3110Full) SetRate(odrHz float64, oversampling int) error {
	var os byte
	switch oversampling {
	case 16:
		os = 0
	case 32:
		os = 1
	case 64:
		os = 2
	case 128:
		os = 3
	default:
		return ErrMAG3110Arg
	}
	if !(odrHz > 0) {
		return ErrMAG3110Arg
	}
	odr := func(dr byte) float64 { return 80.0 / float64(uint(1)<<(dr+os)) }
	best := byte(0)
	for dr := byte(1); dr < 8; dr++ {
		if math.Abs(odr(dr)-odrHz) < math.Abs(odr(best)-odrHz) {
			best = dr
		}
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return err
	}
	if err := d.writeCtrl1(best<<5 | os<<3 | c&(mag3110Ctrl1FR|mag3110Ctrl1AC)); err != nil {
		return err
	}
	d.timeout = time.Duration(2 * float64(time.Second) / odr(best))
	if d.timeout < mag3110Timeout {
		d.timeout = mag3110Timeout
	}
	return nil
}

// GetRate reads the output data rate (Hz) and oversampling ratio from CTRL_REG1.
func (d *MAG3110Full) GetRate() (odrHz float64, oversampling int, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return 0, 0, err
	}
	dr := uint(c >> 5)
	os := uint(c>>3) & 0x03
	return 80.0 / float64(uint(1)<<(dr+os)), 16 << os, nil
}

// Standby enters STANDBY (AC ← 0).
func (d *MAG3110Full) Standby() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.standbyLocked()
}

func (d *MAG3110Full) standbyLocked() error {
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return err
	}
	return d.write8(mag3110RegCtrl1, c&^(mag3110Ctrl1AC|mag3110Ctrl1TM))
}

// Active enters ACTIVE: continuous measurements at the programmed ODR (AC ← 1).
func (d *MAG3110Full) Active() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return err
	}
	return d.write8(mag3110RegCtrl1, c&^mag3110Ctrl1TM|mag3110Ctrl1AC)
}

// Trigger runs one measurement from STANDBY (TM ← 1), waits for ZYXDR and returns the field in
// µT; the chip stays in STANDBY.
func (d *MAG3110Full) Trigger() (x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err = d.standbyLocked(); err != nil {
		return 0, 0, 0, err
	}
	if _, err = d.readData(); err != nil { // clear a stale ZYXDR
		return 0, 0, 0, err
	}
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return 0, 0, 0, err
	}
	if err = d.write8(mag3110RegCtrl1, c&^mag3110Ctrl1AC|mag3110Ctrl1TM); err != nil {
		return 0, 0, 0, err
	}
	raw, err := d.readRawLocked()
	if err != nil {
		return 0, 0, 0, err
	}
	x, y, z = mag3110ToUT(raw)
	return x, y, z, nil
}

// SetFastRead enables or disables Fast Read (FR): only the 8-bit MSB registers are read, so the
// resolution is 256 counts (25.6 µT). The chip passes through STANDBY and its mode is restored.
func (d *MAG3110Full) SetFastRead(on bool) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	c, err := d.read8(mag3110RegCtrl1)
	if err != nil {
		return err
	}
	c &^= mag3110Ctrl1TM | mag3110Ctrl1FR
	if on {
		c |= mag3110Ctrl1FR
	}
	if err := d.writeCtrl1(c); err != nil {
		return err
	}
	d.fast = on
	return nil
}

// SetRawMode selects raw data (true: no user offset; the factory calibration stays applied) or
// offset-corrected data (RAW bit).
func (d *MAG3110Full) SetRawMode(raw bool) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.rawMode = raw
	return d.writeCtrl2(0)
}

func (d *MAG3110Full) setOffsetsLocked(off [3]int) error {
	buf := make([]byte, 6)
	for i, v := range off {
		if v < -mag3110OffsetLimit || v > mag3110OffsetLimit {
			return ErrMAG3110Arg
		}
		w := uint16(int16(v) << 1)
		buf[2*i] = byte(w >> 8)
		buf[2*i+1] = byte(w)
	}
	return d.conn.WriteReg(mag3110RegOffXMSB, buf)
}

// SetOffsets writes the user offset registers in counts (±10000; applied when RAW = 0).
func (d *MAG3110Full) SetOffsets(x, y, z int) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.setOffsetsLocked([3]int{x, y, z})
}

// GetOffsets reads the user offset registers (counts).
func (d *MAG3110Full) GetOffsets() (x, y, z int, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(mag3110RegOffXMSB, 6)
	if err != nil {
		return 0, 0, 0, err
	}
	var o [3]int
	for i := 0; i < 3; i++ {
		o[i] = int(int16(uint16(b[2*i])<<8|uint16(b[2*i+1])) >> 1)
	}
	return o[0], o[1], o[2], nil
}

// CalibrateOffsets is the hard-iron helper: rotate the board through all orientations while it
// samples `samples` raw readings (RAW = 1); (max + min) / 2 per axis is stored in the offset
// registers, the previous RAW setting restored and the offsets returned.
func (d *MAG3110Full) CalibrateOffsets(samples int) (x, y, z int, err error) {
	if samples < 1 {
		return 0, 0, 0, ErrMAG3110Arg
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	wasRaw := d.rawMode
	d.rawMode = true
	if err = d.writeCtrl2(0); err != nil {
		return 0, 0, 0, err
	}
	lo := [3]int{32767, 32767, 32767}
	hi := [3]int{-32768, -32768, -32768}
	for n := 0; n < samples; n++ {
		raw, rerr := d.readRawLocked()
		if rerr != nil {
			err = rerr
			break
		}
		for i := 0; i < 3; i++ {
			v := int(raw[i])
			if v < lo[i] {
				lo[i] = v
			}
			if v > hi[i] {
				hi[i] = v
			}
		}
	}
	d.rawMode = wasRaw
	if werr := d.writeCtrl2(0); err == nil {
		err = werr
	}
	if err != nil {
		return 0, 0, 0, err
	}
	var off [3]int
	for i := 0; i < 3; i++ {
		v := (lo[i] + hi[i]) / 2
		if v > mag3110OffsetLimit {
			v = mag3110OffsetLimit
		} else if v < -mag3110OffsetLimit {
			v = -mag3110OffsetLimit
		}
		off[i] = v
	}
	if err = d.setOffsetsLocked(off); err != nil {
		return 0, 0, 0, err
	}
	return off[0], off[1], off[2], nil
}

// ReadTemperature reads the die temperature in °C (1 °C/LSB, offset not trimmed).
func (d *MAG3110Full) ReadTemperature() (float64, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.read8(mag3110RegDieTemp)
	if err != nil {
		return 0, err
	}
	return float64(int8(b)), nil
}

// ReadStatus reads DR_STATUS (ZYXOW … XDR flags).
func (d *MAG3110Full) ReadStatus() (uint8, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.read8(mag3110RegDRStatus)
}

// SensorReset starts a one-shot magnetic sensor reset (Mag_RST) and waits until it self-clears
// (timeout 100 ms).
func (d *MAG3110Full) SensorReset() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.writeCtrl2(mag3110Ctrl2MagRst); err != nil {
		return err
	}
	for waited := time.Duration(0); ; waited += mag3110Tick {
		c, err := d.read8(mag3110RegCtrl2)
		if err != nil {
			return err
		}
		if c&mag3110Ctrl2MagRst == 0 {
			return nil
		}
		if waited >= mag3110Timeout {
			return ErrMAG3110Timeout
		}
		d.sleep(mag3110Tick)
	}
}

// WhoAmI reads the device ID (WHO_AM_I, 0xC4).
func (d *MAG3110Full) WhoAmI() (uint8, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.read8(mag3110RegWhoAmI)
}

// Heading computes the compass heading in degrees (0–360) from atan2(y, x) of a fresh reading;
// the board must be level (no tilt compensation).
func (d *MAG3110Full) Heading() (float64, error) {
	x, y, _, err := d.ReadField()
	if err != nil {
		return 0, err
	}
	return math.Mod(math.Atan2(y, x)*180/math.Pi+360, 360), nil
}

// PollInterrupt reports whether ZYXDR is set (reads DR_STATUS only; does not clear INT1).
func (d *MAG3110Full) PollInterrupt() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	s, err := d.read8(mag3110RegDRStatus)
	if err != nil {
		return false, err
	}
	return s&mag3110DRZYXDR != 0, nil
}

// OnInterrupt subscribes callback to INT1 (data ready); it receives the field in µT for every
// new sample. With the connection's IntPin wired it fires on rising edges, otherwise a polling
// goroutine at the ODR period delivers.
func (d *MAG3110Full) OnInterrupt(callback func(x, y, z float64)) error {
	_ = d.OffInterrupt()
	odr, _, err := d.GetRate()
	if err != nil {
		return err
	}
	d.mu.Lock()
	d.callback = callback
	d.mu.Unlock()
	pin := connection.InputPin(nil)
	if p := d.conn.IntPin(); p != nil {
		pin = p
	} else {
		poll := connection.NewPollingInputPin(time.Duration(float64(time.Second) / odr))
		d.mu.Lock()
		d.pollPin = poll
		d.mu.Unlock()
		pin = poll
	}
	unsub := pin.OnEdge(connection.Rising, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	_, err = d.readData() // clear a pending INT1
	d.mu.Unlock()
	return err
}

// OffInterrupt unsubscribes and stops the polling goroutine.
func (d *MAG3110Full) OffInterrupt() error {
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

func (d *MAG3110Full) handleEdge() {
	d.mu.Lock()
	cb := d.callback
	if cb == nil {
		d.mu.Unlock()
		return
	}
	s, err := d.read8(mag3110RegDRStatus)
	if err != nil || s&mag3110DRZYXDR == 0 {
		d.mu.Unlock()
		return
	}
	raw, err := d.readData()
	d.mu.Unlock()
	if err != nil {
		return
	}
	cb(mag3110ToUT(raw))
}
