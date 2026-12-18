// AK8975 3-axis magnetometer (Asahi Kasei Microdevices).
//
// Hall-sensor electronic compass: 13-bit output (0.3 µT/LSB typical, ±1229 µT) in a 16-bit
// two's-complement register, single-measurement mode (7.3 ms typical, 9 ms maximum), a
// self-test mode with an internal magnetic source and a fuse ROM with per-axis
// sensitivity-adjustment values. I²C addresses 0x0C–0x0F (CAD1/CAD0; CSB tied to VID).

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
	ak8975RegWIA   uint32 = 0x00
	ak8975RegInfo  uint32 = 0x01
	ak8975RegST1   uint32 = 0x02
	ak8975RegHXL   uint32 = 0x03
	ak8975RegCNTL  uint32 = 0x0A
	ak8975RegASTC  uint32 = 0x0C
	ak8975RegI2CDS uint32 = 0x0F
	ak8975RegASAX  uint32 = 0x10

	ak8975WIAValue      byte = 0x48
	ak8975ModeDown      byte = 0x00
	ak8975ModeSingle    byte = 0x01
	ak8975ModeSelfTest  byte = 0x08
	ak8975ModeFuse      byte = 0x0F
	ak8975ASTCSelf      byte = 0x40
	ak8975I2CDisableKey byte = 0x1B
	ak8975ST1DRDY       byte = 0x01
	ak8975ST2HOFL       byte = 0x08
	ak8975ST2DERR       byte = 0x04

	ak8975UTPerCount = 0.3
	ak8975Timeout    = 20 * time.Millisecond
	ak8975Tick       = time.Millisecond
)

// AK8975Address is the default 7-bit I²C address (CAD1 = CAD0 = 0).
const AK8975Address uint8 = 0x0C

// Errors returned by the AK8975 drivers.
var (
	// ErrAK8975ID means WIA is not 0x48.
	ErrAK8975ID = errors.New("ak8975: WIA is not 0x48")
	// ErrAK8975Timeout means DRDY was not set within 20 ms.
	ErrAK8975Timeout = periph.NewTimeoutError("ak8975: measurement timeout")
	// ErrAK8975Overflow means ST2.HOFL: magnetic sensor overflow.
	ErrAK8975Overflow = errors.New("ak8975: magnetic sensor overflow (HOFL)")
	// ErrAK8975Read means ST2.DERR: data read error.
	ErrAK8975Read = errors.New("ak8975: data read error (DERR)")
	// ErrAK8975Arg means an argument was out of range.
	ErrAK8975Arg = errors.New("ak8975: invalid argument")
)

// AK8975Minimal is the AK8975 driver, minimal interface: the magnetic field in µT with one
// call. Every read starts a single measurement (the chip returns to power-down by itself);
// the fuse-ROM sensitivity adjustment is applied.
type AK8975Minimal struct {
	conn connection.RegisterConnection
	mu   sync.Mutex
	asa  [3]byte

	// elapsed accumulates the time spent waiting (used by Calibrate); sleep is replaceable in tests.
	elapsed time.Duration
	sleep   func(time.Duration)
}

// NewAK8975Minimal creates the driver for a RegisterConnection (one register-address byte) bound to
// 0x0C–0x0F. It does no bus access; call Init.
func NewAK8975Minimal(conn connection.RegisterConnection) (*AK8975Minimal, error) {
	if conn == nil {
		return nil, ErrAK8975Arg
	}
	return &AK8975Minimal{conn: conn, asa: [3]byte{128, 128, 128}, sleep: time.Sleep}, nil
}

func (d *AK8975Minimal) wait(t time.Duration) {
	d.elapsed += t
	d.sleep(t)
}

// Init checks WIA (0x48) and reads ASAX/Y/Z through the fuse-ROM access mode, then returns the
// chip to power-down.
func (d *AK8975Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(ak8975RegWIA, 1)
	if err != nil {
		return err
	}
	if b[0] != ak8975WIAValue {
		return ErrAK8975ID
	}
	if err := d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeDown}); err != nil {
		return err
	}
	d.wait(time.Millisecond)
	if err := d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeFuse}); err != nil {
		return err
	}
	d.wait(time.Millisecond)
	asa, err := d.conn.ReadReg(ak8975RegASAX, 3)
	if err != nil {
		return err
	}
	copy(d.asa[:], asa)
	if err := d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeDown}); err != nil {
		return err
	}
	d.wait(time.Millisecond)
	return nil
}

func (d *AK8975Minimal) waitDRDY() error {
	for waited := time.Duration(0); ; waited += ak8975Tick {
		b, err := d.conn.ReadReg(ak8975RegST1, 1)
		if err != nil {
			return err
		}
		if b[0]&ak8975ST1DRDY != 0 {
			return nil
		}
		if waited >= ak8975Timeout {
			return ErrAK8975Timeout
		}
		d.wait(ak8975Tick)
	}
}

// readData burst-reads 0x03–0x09 and returns the raw counts, failing on HOFL / DERR.
func (d *AK8975Minimal) readData() ([3]int16, error) {
	var raw [3]int16
	b, err := d.conn.ReadReg(ak8975RegHXL, 7)
	if err != nil {
		return raw, err
	}
	if b[6]&ak8975ST2HOFL != 0 {
		return raw, ErrAK8975Overflow
	}
	if b[6]&ak8975ST2DERR != 0 {
		return raw, ErrAK8975Read
	}
	for i := 0; i < 3; i++ {
		raw[i] = int16(uint16(b[2*i]) | uint16(b[2*i+1])<<8)
	}
	return raw, nil
}

func (d *AK8975Minimal) measureRaw(mode byte) ([3]int16, error) {
	if err := d.conn.WriteReg(ak8975RegCNTL, []byte{mode}); err != nil {
		return [3]int16{}, err
	}
	if err := d.waitDRDY(); err != nil {
		return [3]int16{}, err
	}
	return d.readData()
}

func (d *AK8975Minimal) adjust(raw int16, axis int) float64 {
	return float64(raw) * ((float64(d.asa[axis])-128)*0.5/128 + 1)
}

func (d *AK8975Minimal) field(raw [3]int16) (x, y, z float64) {
	return d.adjust(raw[0], 0) * ak8975UTPerCount, d.adjust(raw[1], 1) * ak8975UTPerCount, d.adjust(raw[2], 2) * ak8975UTPerCount
}

// ReadField measures the magnetic field (single measurement) and returns X, Y, Z in µT,
// sensitivity-adjusted. It fails on a bus error, a timeout (20 ms), HOFL or DERR.
func (d *AK8975Minimal) ReadField() (x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.measureRaw(ak8975ModeSingle)
	if err != nil {
		return 0, 0, 0, err
	}
	x, y, z = d.field(raw)
	return x, y, z, nil
}

// AK8975Full is the AK8975 driver, full interface: raw data, status, self-test, hard-iron offset,
// heading and the DRDY interrupt. It extends AK8975Minimal.
type AK8975Full struct {
	*AK8975Minimal
	offset      [3]float64
	callback    func(x, y, z float64)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewAK8975Full creates the full driver. It does no bus access; call Init. An IntPin on the
// connection (DRDY) is used by OnInterrupt.
func NewAK8975Full(conn connection.RegisterConnection) (*AK8975Full, error) {
	m, err := NewAK8975Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &AK8975Full{AK8975Minimal: m}, nil
}

// ReadField measures the field with the software offset subtracted (µT).
func (d *AK8975Full) ReadField() (x, y, z float64, err error) {
	x, y, z, err = d.AK8975Minimal.ReadField()
	if err != nil {
		return 0, 0, 0, err
	}
	d.mu.Lock()
	off := d.offset
	d.mu.Unlock()
	return x - off[0], y - off[1], z - off[2], nil
}

// ReadRaw measures and returns the raw signed counts (−4096…+4095), without the sensitivity adjustment.
func (d *AK8975Full) ReadRaw() (x, y, z int16, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.measureRaw(ak8975ModeSingle)
	if err != nil {
		return 0, 0, 0, err
	}
	return raw[0], raw[1], raw[2], nil
}

// ReadStatus decodes ST1 and ST2 (reading ST2 clears DRDY).
func (d *AK8975Full) ReadStatus() (drdy, hofl, derr bool, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	st1, err := d.conn.ReadReg(ak8975RegST1, 1)
	if err != nil {
		return false, false, false, err
	}
	st2, err := d.conn.ReadReg(0x09, 1)
	if err != nil {
		return false, false, false, err
	}
	return st1[0]&ak8975ST1DRDY != 0, st2[0]&ak8975ST2HOFL != 0, st2[0]&ak8975ST2DERR != 0, nil
}

// ReadSensitivity returns the fuse-ROM sensitivity-adjustment values read by Init.
func (d *AK8975Full) ReadSensitivity() (asax, asay, asaz uint8) {
	return d.asa[0], d.asa[1], d.asa[2]
}

// Heading computes the compass heading in degrees (0–360) from a fresh measurement (board flat),
// adding declinationDeg.
func (d *AK8975Full) Heading(declinationDeg float64) (float64, error) {
	x, y, _, err := d.ReadField()
	if err != nil {
		return 0, err
	}
	return math.Mod(math.Atan2(y, x)*180/math.Pi+declinationDeg+360, 360), nil
}

// SelfTest runs the self-test with the internal magnetic source. It returns the verdict and the
// sensitivity-adjusted counts; the test passes when −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and
// −1000 ≤ Z ≤ −300.
func (d *AK8975Full) SelfTest() (passed bool, x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err = d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeDown}); err != nil {
		return
	}
	d.wait(time.Millisecond)
	if err = d.conn.WriteReg(ak8975RegASTC, []byte{ak8975ASTCSelf}); err != nil {
		return
	}
	raw, merr := d.measureRaw(ak8975ModeSelfTest)
	if cerr := d.conn.WriteReg(ak8975RegASTC, []byte{0x00}); merr == nil && cerr != nil {
		merr = cerr
	}
	if merr != nil {
		return false, 0, 0, 0, merr
	}
	x, y, z = d.adjust(raw[0], 0), d.adjust(raw[1], 1), d.adjust(raw[2], 2)
	passed = x >= -100 && x <= 100 && y >= -100 && y <= 100 && z >= -1000 && z <= -300
	return passed, x, y, z, nil
}

// PowerDown sets power-down mode (CNTL = 0x00).
func (d *AK8975Full) PowerDown() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeDown})
}

// WhoAmI reads the device ID (WIA, 0x48).
func (d *AK8975Full) WhoAmI() (uint8, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(ak8975RegWIA, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// Info reads the AKM device information register.
func (d *AK8975Full) Info() (uint8, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(ak8975RegInfo, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// SetOffset sets the software hard-iron offset (µT) subtracted by ReadField.
func (d *AK8975Full) SetOffset(x, y, z float64) {
	d.mu.Lock()
	d.offset = [3]float64{x, y, z}
	d.mu.Unlock()
}

// GetOffset returns the software hard-iron offset (µT).
func (d *AK8975Full) GetOffset() (x, y, z float64) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.offset[0], d.offset[1], d.offset[2]
}

// Calibrate runs the min/max hard-iron calibration for the given duration while the board is
// rotated, stores the midpoint per axis as the offset and returns it.
func (d *AK8975Full) Calibrate(seconds float64) (x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.offset = [3]float64{}
	var lo, hi [3]float64
	any := false
	end := d.elapsed + time.Duration(seconds*float64(time.Second))
	for {
		if raw, merr := d.measureRaw(ak8975ModeSingle); merr == nil {
			fx, fy, fz := d.field(raw)
			f := [3]float64{fx, fy, fz}
			for i := 0; i < 3; i++ {
				if !any || f[i] < lo[i] {
					lo[i] = f[i]
				}
				if !any || f[i] > hi[i] {
					hi[i] = f[i]
				}
			}
			any = true
		}
		if d.elapsed >= end {
			break
		}
		d.wait(10 * time.Millisecond)
	}
	if !any {
		return 0, 0, 0, ErrAK8975Timeout
	}
	for i := 0; i < 3; i++ {
		d.offset[i] = (lo[i] + hi[i]) / 2
	}
	return d.offset[0], d.offset[1], d.offset[2], nil
}

// DisableI2C writes 0x1B to I2CDIS. The I²C interface stays disabled until VDD/VID are cycled;
// it fails with ErrAK8975Arg unless confirm is true.
func (d *AK8975Full) DisableI2C(confirm bool) error {
	if !confirm {
		return ErrAK8975Arg
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.conn.WriteReg(ak8975RegI2CDS, []byte{ak8975I2CDisableKey})
}

// PollInterrupt reports whether DRDY is set (reads ST1; does not clear it).
func (d *AK8975Full) PollInterrupt() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.pollLocked()
}

func (d *AK8975Full) pollLocked() (bool, error) {
	b, err := d.conn.ReadReg(ak8975RegST1, 1)
	if err != nil {
		return false, err
	}
	return b[0]&ak8975ST1DRDY != 0, nil
}

// OnInterrupt subscribes callback to DRDY. It starts a single measurement now and another after
// every delivery; callback receives the offset-corrected field in µT. With the connection's
// IntPin wired it fires on rising edges, otherwise a 5 ms polling goroutine delivers.
func (d *AK8975Full) OnInterrupt(callback func(x, y, z float64)) error {
	_ = d.OffInterrupt()
	d.mu.Lock()
	d.callback = callback
	err := d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeSingle})
	d.mu.Unlock()
	if err != nil {
		return err
	}
	pin := connection.InputPin(nil)
	if p := d.conn.IntPin(); p != nil {
		pin = p
	} else {
		poll := connection.NewDefaultPollingInputPin()
		d.mu.Lock()
		d.pollPin = poll
		d.mu.Unlock()
		pin = poll
	}
	unsub := pin.OnEdge(connection.Rising, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes, stops delivery and enters power-down.
func (d *AK8975Full) OffInterrupt() error {
	d.mu.Lock()
	unsub := d.unsubscribe
	d.unsubscribe = nil
	had := d.callback != nil
	d.callback = nil
	poll := d.pollPin
	d.pollPin = nil
	d.mu.Unlock()
	if unsub != nil {
		unsub()
	}
	var err error
	if poll != nil {
		err = poll.Close()
	}
	if had {
		d.mu.Lock()
		werr := d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeDown})
		d.mu.Unlock()
		if err == nil {
			err = werr
		}
	}
	return err
}

func (d *AK8975Full) handleEdge() {
	d.mu.Lock()
	cb := d.callback
	if cb == nil {
		d.mu.Unlock()
		return
	}
	if ready, err := d.pollLocked(); err != nil || !ready {
		d.mu.Unlock()
		return
	}
	raw, err := d.readData()
	_ = d.conn.WriteReg(ak8975RegCNTL, []byte{ak8975ModeSingle})
	off := d.offset
	d.mu.Unlock()
	if err != nil {
		return
	}
	x, y, z := d.field(raw)
	cb(x-off[0], y-off[1], z-off[2])
}
