// IST8310 3-axis AMR magnetometer (iSentek).
//
// 16-bit output at 3.3 LSB/µT (0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, on-chip
// set/reset, 1–200 Hz output data rate. I²C addresses 0x0C–0x0F (CAD0/CAD1; floating pins
// give 0x0E). The register map comes from open-source drivers (the public datasheet has none)
// and is unverified on hardware.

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
	ist8310RegWAI     uint32 = 0x00
	ist8310RegSTAT1   uint32 = 0x02
	ist8310RegDataXL  uint32 = 0x03
	ist8310RegCNTL1   uint32 = 0x0A
	ist8310RegCNTL2   uint32 = 0x0B
	ist8310RegAVGCNTL uint32 = 0x41
	ist8310RegPDCNTL  uint32 = 0x42

	ist8310WAIValue       byte = 0x10
	ist8310CNTL1Single    byte = 0x01
	ist8310CNTL2SRST      byte = 0x01
	ist8310AVGCNTLDefault byte = 0x24
	ist8310PDCNTLNormal   byte = 0xC0
	ist8310STAT1DRDY      byte = 0x01
	ist8310STAT1DOR       byte = 0x02

	ist8310LSBPerUT = 3.3
	ist8310Timeout  = 50 * time.Millisecond
	ist8310ResetDly = 50 * time.Millisecond
	ist8310Tick     = time.Millisecond
)

// IST8310Address is the default 7-bit I²C address (CAD0/CAD1 floating).
const IST8310Address uint8 = 0x0E

// Errors returned by the IST8310 drivers.
var (
	// ErrIST8310ID means WAI is not 0x10.
	ErrIST8310ID = errors.New("ist8310: WAI is not 0x10")
	// ErrIST8310Timeout means DRDY was not set within 50 ms.
	ErrIST8310Timeout = periph.NewTimeoutError("ist8310: measurement timeout")
	// ErrIST8310Arg means an argument was out of range.
	ErrIST8310Arg = errors.New("ist8310: invalid argument")
	// ErrIST8310NoPin means ResetPin was called without an RSTN pin.
	ErrIST8310NoPin = errors.New("ist8310: no RSTN pin")
)

// IST8310Minimal is the IST8310 driver, minimal interface: the magnetic field in µT with one
// call. Every read starts a single measurement; Init applies 16-sample averaging and the normal
// pulse duration.
type IST8310Minimal struct {
	conn connection.RegisterConnection
	mu   sync.Mutex

	// elapsed accumulates the time spent waiting (used by Calibrate); sleep is replaceable in tests.
	elapsed time.Duration
	sleep   func(time.Duration)
}

// NewIST8310Minimal creates the driver for a RegisterConnection (one register-address byte)
// bound to 0x0C–0x0F. It does no bus access; call Init.
func NewIST8310Minimal(conn connection.RegisterConnection) (*IST8310Minimal, error) {
	if conn == nil {
		return nil, ErrIST8310Arg
	}
	return &IST8310Minimal{conn: conn, sleep: time.Sleep}, nil
}

func (d *IST8310Minimal) wait(t time.Duration) {
	d.elapsed += t
	d.sleep(t)
}

func (d *IST8310Minimal) applyDefaults() error {
	if err := d.conn.WriteReg(ist8310RegAVGCNTL, []byte{ist8310AVGCNTLDefault}); err != nil {
		return err
	}
	return d.conn.WriteReg(ist8310RegPDCNTL, []byte{ist8310PDCNTLNormal})
}

// Init checks WAI (0x10) and applies AVGCNTL = 0x24 (16-sample averaging) and PDCNTL = 0xC0
// (normal pulse duration).
func (d *IST8310Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(ist8310RegWAI, 1)
	if err != nil {
		return err
	}
	if b[0] != ist8310WAIValue {
		return ErrIST8310ID
	}
	return d.applyDefaults()
}

func (d *IST8310Minimal) measureRaw() ([3]int16, error) {
	var raw [3]int16
	if err := d.conn.WriteReg(ist8310RegCNTL1, []byte{ist8310CNTL1Single}); err != nil {
		return raw, err
	}
	for waited := time.Duration(0); ; waited += ist8310Tick {
		b, err := d.conn.ReadReg(ist8310RegSTAT1, 1)
		if err != nil {
			return raw, err
		}
		if b[0]&ist8310STAT1DRDY != 0 {
			break
		}
		if waited >= ist8310Timeout {
			return raw, ErrIST8310Timeout
		}
		d.wait(ist8310Tick)
	}
	b, err := d.conn.ReadReg(ist8310RegDataXL, 6)
	if err != nil {
		return raw, err
	}
	for i := 0; i < 3; i++ {
		raw[i] = int16(uint16(b[2*i]) | uint16(b[2*i+1])<<8)
	}
	return raw, nil
}

func ist8310ToUT(raw [3]int16) (x, y, z float64) {
	return float64(raw[0]) / ist8310LSBPerUT, float64(raw[1]) / ist8310LSBPerUT, float64(raw[2]) / ist8310LSBPerUT
}

// ReadField measures the magnetic field (single measurement) and returns X, Y, Z in µT.
// It fails on a bus error or a timeout (50 ms).
func (d *IST8310Minimal) ReadField() (x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.measureRaw()
	if err != nil {
		return 0, 0, 0, err
	}
	x, y, z = ist8310ToUT(raw)
	return x, y, z, nil
}

// IST8310Full is the IST8310 driver, full interface: raw data, status flags, averaging,
// software and hardware reset, hard-iron offset and heading. It extends IST8310Minimal.
type IST8310Full struct {
	*IST8310Minimal
	rstPin connection.OutputPin
	offset [3]float64
}

// NewIST8310Full creates the full driver. rstPin (an OutputPin on RSTN, active low) may be nil;
// when given it is driven high. It does no bus access; call Init.
func NewIST8310Full(conn connection.RegisterConnection, rstPin connection.OutputPin) (*IST8310Full, error) {
	m, err := NewIST8310Minimal(conn)
	if err != nil {
		return nil, err
	}
	if rstPin != nil {
		if err := rstPin.Set(true); err != nil {
			return nil, err
		}
	}
	return &IST8310Full{IST8310Minimal: m, rstPin: rstPin}, nil
}

// ReadField measures the field with the software offset subtracted (µT).
func (d *IST8310Full) ReadField() (x, y, z float64, err error) {
	x, y, z, err = d.IST8310Minimal.ReadField()
	if err != nil {
		return 0, 0, 0, err
	}
	d.mu.Lock()
	off := d.offset
	d.mu.Unlock()
	return x - off[0], y - off[1], z - off[2], nil
}

// ReadRaw measures and returns the raw signed counts (3.3 LSB/µT).
func (d *IST8310Full) ReadRaw() (x, y, z int16, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	raw, err := d.measureRaw()
	if err != nil {
		return 0, 0, 0, err
	}
	return raw[0], raw[1], raw[2], nil
}

// Heading computes the compass heading in degrees (0–360) from a fresh measurement (sensor
// plane level), adding declinationDeg.
func (d *IST8310Full) Heading(declinationDeg float64) (float64, error) {
	x, y, _, err := d.ReadField()
	if err != nil {
		return 0, err
	}
	return math.Mod(math.Atan2(y, x)*180/math.Pi+declinationDeg+360, 360), nil
}

func (d *IST8310Full) stat1(mask byte) (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(ist8310RegSTAT1, 1)
	if err != nil {
		return false, err
	}
	return b[0]&mask != 0, nil
}

// DataReady reports whether a measurement is ready (STAT1 bit 0, DRDY).
func (d *IST8310Full) DataReady() (bool, error) { return d.stat1(ist8310STAT1DRDY) }

// DataOverrun reports whether data was overwritten before being read (STAT1 bit 1, DOR).
func (d *IST8310Full) DataOverrun() (bool, error) { return d.stat1(ist8310STAT1DOR) }

func ist8310AvgCode(samples int) (byte, bool) {
	switch samples {
	case 1:
		return 0, true
	case 2:
		return 1, true
	case 4:
		return 2, true
	case 8:
		return 3, true
	case 16:
		return 4, true
	}
	return 0, false
}

// SetAveraging sets the samples averaged per measurement (AVGCNTL) on X/Z and on Y: 1, 2, 4,
// 8 or 16. Other counts fail with ErrIST8310Arg.
func (d *IST8310Full) SetAveraging(xzSamples, ySamples int) error {
	xz, ok1 := ist8310AvgCode(xzSamples)
	y, ok2 := ist8310AvgCode(ySamples)
	if !ok1 || !ok2 {
		return ErrIST8310Arg
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.conn.WriteReg(ist8310RegAVGCNTL, []byte{y<<3 | xz})
}

// SoftReset writes SRST to CNTL2, waits 50 ms and re-applies the Minimal defaults.
func (d *IST8310Full) SoftReset() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.conn.WriteReg(ist8310RegCNTL2, []byte{ist8310CNTL2SRST}); err != nil {
		return err
	}
	d.wait(ist8310ResetDly)
	return d.applyDefaults()
}

// ResetPin pulses RSTN low, waits 50 ms and re-applies the Minimal defaults. It fails with
// ErrIST8310NoPin when no RSTN pin was given.
func (d *IST8310Full) ResetPin() error {
	if d.rstPin == nil {
		return ErrIST8310NoPin
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.rstPin.Set(false); err != nil {
		return err
	}
	d.wait(time.Millisecond)
	if err := d.rstPin.Set(true); err != nil {
		return err
	}
	d.wait(ist8310ResetDly)
	return d.applyDefaults()
}

// WhoAmI reads the device ID (WAI, 0x10).
func (d *IST8310Full) WhoAmI() (uint8, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.conn.ReadReg(ist8310RegWAI, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// SetOffset sets the software hard-iron offset (µT) subtracted by ReadField.
func (d *IST8310Full) SetOffset(x, y, z float64) {
	d.mu.Lock()
	d.offset = [3]float64{x, y, z}
	d.mu.Unlock()
}

// GetOffset returns the software hard-iron offset (µT).
func (d *IST8310Full) GetOffset() (x, y, z float64) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.offset[0], d.offset[1], d.offset[2]
}

// Calibrate runs the min/max hard-iron calibration for the given duration while the board is
// rotated, stores the midpoint per axis as the offset and returns it.
func (d *IST8310Full) Calibrate(seconds float64) (x, y, z float64, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.offset = [3]float64{}
	var lo, hi [3]float64
	any := false
	end := d.elapsed + time.Duration(seconds*float64(time.Second))
	for {
		if raw, merr := d.measureRaw(); merr == nil {
			fx, fy, fz := ist8310ToUT(raw)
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
		return 0, 0, 0, ErrIST8310Timeout
	}
	for i := 0; i < 3; i++ {
		d.offset[i] = (lo[i] + hi[i]) / 2
	}
	return d.offset[0], d.offset[1], d.offset[2], nil
}
