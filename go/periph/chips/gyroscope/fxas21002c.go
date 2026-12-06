package gyroscope

import (
	"fmt"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// FXAS21002C registers.
const (
	fxas21002cRegOutXMsb    uint8 = 0x01
	fxas21002cRegDrStatus   uint8 = 0x07
	fxas21002cRegFStatus    uint8 = 0x08
	fxas21002cRegFSetup     uint8 = 0x09
	fxas21002cRegIntSrcFlag uint8 = 0x0B
	fxas21002cRegWhoAmI     uint8 = 0x0C
	fxas21002cRegCtrlReg0   uint8 = 0x0D
	fxas21002cRegRtCfg      uint8 = 0x0E
	fxas21002cRegRtSrc      uint8 = 0x0F
	fxas21002cRegRtThs      uint8 = 0x10
	fxas21002cRegRtCount    uint8 = 0x11
	fxas21002cRegTemp       uint8 = 0x12
	fxas21002cRegCtrlReg1   uint8 = 0x13
	fxas21002cRegCtrlReg2   uint8 = 0x14
	fxas21002cRegCtrlReg3   uint8 = 0x15
)

const (
	fxas21002cWhoAmIValue   uint8 = 0xD7
	fxas21002cCtrlReg0Deflt uint8 = 0x03 // FS = 11 (±250 dps), BW = 00, HPF off
	fxas21002cCtrlReg1Deflt uint8 = 0x0C // DR = 011 (100 Hz), Standby
	fxas21002cModeMask      uint8 = 0x03
	fxas21002cActive        uint8 = 0x02
	fxas21002cReady         uint8 = 0x01
)

// FXAS21002C interrupt source masks (INT_SRC_FLAG bits), returned by
// PollInterrupt and accepted by EnableInterrupt / DisableInterrupt.
const (
	FXAS21002CSourceDataReady     uint8 = 0x01
	FXAS21002CSourceRateThreshold uint8 = 0x02
	FXAS21002CSourceFifo          uint8 = 0x04
)

// FXAS21002C power modes for SetMode.
const (
	FXAS21002CModeStandby uint8 = 0
	FXAS21002CModeReady   uint8 = 1
	FXAS21002CModeActive  uint8 = 2
)

// FXAS21002C FIFO modes for SetFifo.
const (
	FXAS21002CFifoOff      uint8 = 0
	FXAS21002CFifoCircular uint8 = 1
	FXAS21002CFifoStop     uint8 = 2
)

// Rate-threshold axis masks for SetRateThreshold.
const (
	FXAS21002CAxisX uint8 = 0x01
	FXAS21002CAxisY uint8 = 0x02
	FXAS21002CAxisZ uint8 = 0x04
)

const fxas21002cDpsToRad = math.Pi / 180.0

// FXAS21002CMinimal reads the angular rate of an FXAS21002C three-axis MEMS
// gyroscope.
//
// Defaults baked in at construction: ±250 dps (7.8125 mdps/LSB), 100 Hz ODR,
// LPF code 0 (32 Hz), HPF off, FIFO off, no interrupts, Active mode after the
// 70 ms start-up wait (1/ODR + 60 ms). I²C address 0x20 (SA0 = GND) or 0x21.
type FXAS21002CMinimal struct {
	conn      connection.RegisterConnection
	fullScale uint16
	double    bool
	odr       float32
}

// NewFXAS21002CMinimal creates an FXAS21002CMinimal, verifies WHO_AM_I and
// starts measuring with the defaults above. conn must be bound to 0x20/0x21
// (or an SPI register connection with read bit 0x80).
func NewFXAS21002CMinimal(conn connection.RegisterConnection) (*FXAS21002CMinimal, error) {
	c := &FXAS21002CMinimal{conn: conn}
	if err := c.Init(); err != nil {
		return nil, err
	}
	return c, nil
}

// Init runs the datasheet initialization sequence (also used to resume after
// a software reset). It returns an error if WHO_AM_I is not 0xD7.
func (c *FXAS21002CMinimal) Init() error {
	who, err := c.readReg(fxas21002cRegWhoAmI)
	if err != nil {
		return err
	}
	if who != fxas21002cWhoAmIValue {
		return fmt.Errorf("fxas21002c: unexpected WHO_AM_I 0x%02X (expected 0xD7)", who)
	}
	c.fullScale, c.double, c.odr = 250, false, 100
	// CTRL_REG0/1 may only change in Standby: write the defaults there, then go Active.
	for _, w := range [][2]uint8{
		{fxas21002cRegCtrlReg0, fxas21002cCtrlReg0Deflt},
		{fxas21002cRegCtrlReg1, fxas21002cCtrlReg1Deflt},
		{fxas21002cRegCtrlReg1, fxas21002cCtrlReg1Deflt | fxas21002cActive},
	} {
		if err := c.writeReg(w[0], w[1]); err != nil {
			return err
		}
	}
	time.Sleep(70 * time.Millisecond)
	return nil
}

// Gyro reads the angular rate in rad/s (one 6-byte burst read of
// OUT_X_MSB..OUT_Z_LSB, big-endian).
func (c *FXAS21002CMinimal) Gyro() (x, y, z float32, err error) {
	rx, ry, rz, err := c.readCounts()
	if err != nil {
		return 0, 0, 0, err
	}
	s := c.sensitivityMdps() * 1e-3 * fxas21002cDpsToRad
	return float32(rx) * s, float32(ry) * s, float32(rz) * s, nil
}

func (c *FXAS21002CMinimal) readReg(reg uint8) (uint8, error) {
	b, err := c.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (c *FXAS21002CMinimal) writeReg(reg, value uint8) error {
	return c.conn.WriteReg(uint32(reg), []byte{value})
}

// modify clears mask in the register and ORs in value.
func (c *FXAS21002CMinimal) modify(reg, mask, value uint8) error {
	cur, err := c.readReg(reg)
	if err != nil {
		return err
	}
	return c.writeReg(reg, (cur&^mask)|(value&mask))
}

// sensitivityMdps returns the mdps/LSB for the current full scale.
func (c *FXAS21002CMinimal) sensitivityMdps() float32 {
	var base float32
	switch c.fullScale {
	case 250:
		base = 7.8125
	case 500:
		base = 15.625
	case 1000:
		base = 31.25
	default:
		base = 62.5
	}
	if c.double {
		return base * 2
	}
	return base
}

// readCounts burst-reads the three raw big-endian counts.
func (c *FXAS21002CMinimal) readCounts() (int16, int16, int16, error) {
	d, err := c.conn.ReadReg(uint32(fxas21002cRegOutXMsb), 6)
	if err != nil {
		return 0, 0, 0, err
	}
	return int16(uint16(d[0])<<8 | uint16(d[1])),
		int16(uint16(d[2])<<8 | uint16(d[3])),
		int16(uint16(d[4])<<8 | uint16(d[5])), nil
}

// activeWait returns the Standby/Ready → Active transition time.
func (c *FXAS21002CMinimal) activeWait(fromReady bool) time.Duration {
	extra := 60.0
	if fromReady {
		extra = 5.0
	}
	return time.Duration((1000.0/float64(c.odr) + extra) * float64(time.Millisecond))
}

// FXAS21002CFull extends FXAS21002CMinimal with ODR / full-scale / filter
// configuration, power modes, temperature, self-test, FIFO, rate-threshold
// detection and interrupts. Registers the chip only accepts in Standby or
// Ready mode are changed by briefly dropping to Standby and restoring the
// previous mode.
type FXAS21002CFull struct {
	FXAS21002CMinimal

	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewFXAS21002CFull creates an FXAS21002CFull, verifies WHO_AM_I and starts
// measuring with the Minimal defaults.
func NewFXAS21002CFull(conn connection.RegisterConnection) (*FXAS21002CFull, error) {
	m, err := NewFXAS21002CMinimal(conn)
	if err != nil {
		return nil, err
	}
	return &FXAS21002CFull{FXAS21002CMinimal: *m}, nil
}

// enterStandby drops to Standby and returns the previous mode bits.
func (c *FXAS21002CFull) enterStandby() (uint8, error) {
	ctrl1, err := c.readReg(fxas21002cRegCtrlReg1)
	if err != nil {
		return 0, err
	}
	prev := ctrl1 & fxas21002cModeMask
	if prev != 0 {
		if err := c.writeReg(fxas21002cRegCtrlReg1, ctrl1&^fxas21002cModeMask); err != nil {
			return 0, err
		}
	}
	return prev, nil
}

// restore returns to the mode bits saved by enterStandby.
func (c *FXAS21002CFull) restore(prev uint8) error {
	if prev == 0 {
		return nil
	}
	ctrl1, err := c.readReg(fxas21002cRegCtrlReg1)
	if err != nil {
		return err
	}
	if err := c.writeReg(fxas21002cRegCtrlReg1, (ctrl1&^fxas21002cModeMask)|prev); err != nil {
		return err
	}
	if prev&fxas21002cActive != 0 {
		time.Sleep(c.activeWait(false))
	} else {
		time.Sleep(5 * time.Millisecond)
	}
	return nil
}

// inStandby runs fn with the chip in Standby and restores the mode afterwards.
func (c *FXAS21002CFull) inStandby(fn func() error) error {
	prev, err := c.enterStandby()
	if err != nil {
		return err
	}
	if err := fn(); err != nil {
		return err
	}
	return c.restore(prev)
}

// Configure sets ODR, full scale, low-pass bandwidth and range doubling. It
// goes to Standby, writes CTRL_REG0 / CTRL_REG3 / DR and returns to the
// previous mode. odr ∈ {12.5, 25, 50, 100, 200, 400, 800} Hz, fullScale ∈
// {250, 500, 1000, 2000} dps, bandwidth 0–2.
func (c *FXAS21002CFull) Configure(odr float32, fullScale uint16, bandwidth uint8, doubleRange bool) error {
	odrCodes := map[float32]uint8{800: 0, 400: 1, 200: 2, 100: 3, 50: 4, 25: 5, 12.5: 6}
	fsCodes := map[uint16]uint8{250: 3, 500: 2, 1000: 1, 2000: 0}
	dr, ok := odrCodes[odr]
	if !ok {
		return fmt.Errorf("fxas21002c: odr must be 12.5, 25, 50, 100, 200, 400 or 800 Hz, got %v", odr)
	}
	fs, ok := fsCodes[fullScale]
	if !ok {
		return fmt.Errorf("fxas21002c: full scale must be 250, 500, 1000 or 2000 dps, got %d", fullScale)
	}
	if bandwidth > 2 {
		return fmt.Errorf("fxas21002c: bandwidth must be 0..2, got %d", bandwidth)
	}
	var fsd uint8
	if doubleRange {
		fsd = 1
	}
	err := c.inStandby(func() error {
		if err := c.modify(fxas21002cRegCtrlReg0, 0xC3, bandwidth<<6|fs); err != nil {
			return err
		}
		if err := c.modify(fxas21002cRegCtrlReg3, 0x01, fsd); err != nil {
			return err
		}
		return c.modify(fxas21002cRegCtrlReg1, 0x1C, dr<<2)
	})
	if err != nil {
		return err
	}
	c.fullScale, c.double, c.odr = fullScale, doubleRange, odr
	return nil
}

// SetMode selects FXAS21002CModeStandby, FXAS21002CModeReady or
// FXAS21002CModeActive and waits the datasheet transition time when entering
// Active (1/ODR + 60 ms from Standby, 1/ODR + 5 ms from Ready).
func (c *FXAS21002CFull) SetMode(mode uint8) error {
	var bits uint8
	switch mode {
	case FXAS21002CModeStandby:
	case FXAS21002CModeReady:
		bits = fxas21002cReady
	case FXAS21002CModeActive:
		bits = fxas21002cActive
	default:
		return fmt.Errorf("fxas21002c: invalid mode %d", mode)
	}
	ctrl1, err := c.readReg(fxas21002cRegCtrlReg1)
	if err != nil {
		return err
	}
	was := ctrl1 & fxas21002cModeMask
	if err := c.writeReg(fxas21002cRegCtrlReg1, (ctrl1&^fxas21002cModeMask)|bits); err != nil {
		return err
	}
	if bits&fxas21002cActive != 0 {
		time.Sleep(c.activeWait(was&fxas21002cReady != 0 && was&fxas21002cActive == 0))
	} else if bits != 0 {
		time.Sleep(5 * time.Millisecond)
	}
	return nil
}

// Reset performs a software reset (CTRL_REG1.RST) and re-applies the Minimal
// defaults. The device does not acknowledge the RST write, so the bus error
// is ignored; the boot is awaited by polling WHO_AM_I. The chip is left in
// Standby; call SetMode(FXAS21002CModeActive) to resume measurement.
func (c *FXAS21002CFull) Reset() error {
	_ = c.writeReg(fxas21002cRegCtrlReg1, 0x40)
	for i := 0; i < 20; i++ {
		time.Sleep(5 * time.Millisecond)
		if v, err := c.readReg(fxas21002cRegWhoAmI); err == nil && v == fxas21002cWhoAmIValue {
			break
		}
	}
	c.fullScale, c.double, c.odr = 250, false, 100
	if err := c.writeReg(fxas21002cRegCtrlReg0, fxas21002cCtrlReg0Deflt); err != nil {
		return err
	}
	return c.writeReg(fxas21002cRegCtrlReg1, fxas21002cCtrlReg1Deflt)
}

// WhoAmI reads the device ID register (0xD7).
func (c *FXAS21002CFull) WhoAmI() (uint8, error) { return c.readReg(fxas21002cRegWhoAmI) }

// GyroRaw reads the raw signed 16-bit counts.
func (c *FXAS21002CFull) GyroRaw() (x, y, z int16, err error) { return c.readCounts() }

// GyroDps reads the angular rate in degrees per second.
func (c *FXAS21002CFull) GyroDps() (x, y, z float32, err error) {
	rx, ry, rz, err := c.readCounts()
	if err != nil {
		return 0, 0, 0, err
	}
	s := c.sensitivityMdps() * 1e-3
	return float32(rx) * s, float32(ry) * s, float32(rz) * s, nil
}

// Temperature reads the die temperature in °C (TEMP, 1 °C/LSB, valid only in
// Active mode).
func (c *FXAS21002CFull) Temperature() (int8, error) {
	v, err := c.readReg(fxas21002cRegTemp)
	return int8(v), err
}

// DataReady reports DR_STATUS[ZYXDR] (a new sample on all axes).
func (c *FXAS21002CFull) DataReady() (bool, error) {
	v, err := c.readReg(fxas21002cRegDrStatus)
	return v&0x08 != 0, err
}

// ReadStatus reads DR_STATUS (data-ready and overwrite flags).
func (c *FXAS21002CFull) ReadStatus() (uint8, error) { return c.readReg(fxas21002cRegDrStatus) }

// SelfTest runs the built-in self-test. It measures at ±2000 dps with ST = 0
// and ST = 1 and returns the per-axis difference in counts; the datasheet
// expects an absolute delta of 7000–25000 counts and the device must be
// stationary. The previous configuration and mode are restored.
func (c *FXAS21002CFull) SelfTest() (dx, dy, dz int, err error) {
	prev, err := c.enterStandby()
	if err != nil {
		return 0, 0, 0, err
	}
	reg0, err := c.readReg(fxas21002cRegCtrlReg0)
	if err != nil {
		return 0, 0, 0, err
	}
	reg3, err := c.readReg(fxas21002cRegCtrlReg3)
	if err != nil {
		return 0, 0, 0, err
	}
	c1, err := c.readReg(fxas21002cRegCtrlReg1)
	if err != nil {
		return 0, 0, 0, err
	}
	base := c1 &^ fxas21002cModeMask &^ 0x20
	if err := c.writeReg(fxas21002cRegCtrlReg0, reg0&0xFC); err != nil {
		return 0, 0, 0, err
	}
	if err := c.writeReg(fxas21002cRegCtrlReg3, reg3&0xFE); err != nil {
		return 0, 0, 0, err
	}
	var samples [2][3]int16
	for i, st := range []uint8{0x00, 0x20} {
		for _, v := range []uint8{base | st, base | st | fxas21002cActive} {
			if err := c.writeReg(fxas21002cRegCtrlReg1, v); err != nil {
				return 0, 0, 0, err
			}
		}
		time.Sleep(c.activeWait(false))
		samples[i][0], samples[i][1], samples[i][2], err = c.readCounts()
		if err != nil {
			return 0, 0, 0, err
		}
		if err := c.writeReg(fxas21002cRegCtrlReg1, base|st); err != nil {
			return 0, 0, 0, err
		}
	}
	for _, w := range [][2]uint8{
		{fxas21002cRegCtrlReg1, base}, {fxas21002cRegCtrlReg0, reg0}, {fxas21002cRegCtrlReg3, reg3},
	} {
		if err := c.writeReg(w[0], w[1]); err != nil {
			return 0, 0, 0, err
		}
	}
	if err := c.restore(prev); err != nil {
		return 0, 0, 0, err
	}
	return int(samples[1][0]) - int(samples[0][0]),
		int(samples[1][1]) - int(samples[0][1]),
		int(samples[1][2]) - int(samples[0][2]), nil
}

// SetHighPass enables or disables the high-pass filter and selects its
// cutoff code (SEL, 0–3; 0 = highest cutoff).
func (c *FXAS21002CFull) SetHighPass(enable bool, cutoff uint8) error {
	if cutoff > 3 {
		return fmt.Errorf("fxas21002c: cutoff must be 0..3, got %d", cutoff)
	}
	var en uint8
	if enable {
		en = 0x04
	}
	return c.inStandby(func() error { return c.modify(fxas21002cRegCtrlReg0, 0x1C, cutoff<<3|en) })
}

// SetFifo configures the 32-sample FIFO: mode is FXAS21002CFifoOff,
// FXAS21002CFifoCircular or FXAS21002CFifoStop, watermark 0–32 (0 = no
// watermark flag).
func (c *FXAS21002CFull) SetFifo(mode, watermark uint8) error {
	if mode > FXAS21002CFifoStop {
		return fmt.Errorf("fxas21002c: invalid FIFO mode %d", mode)
	}
	if watermark > 32 {
		return fmt.Errorf("fxas21002c: watermark must be 0..32, got %d", watermark)
	}
	return c.inStandby(func() error {
		// Stop mode may only be left via the disabled state.
		if err := c.writeReg(fxas21002cRegFSetup, 0x00); err != nil {
			return err
		}
		if mode == FXAS21002CFifoOff {
			return nil
		}
		return c.writeReg(fxas21002cRegFSetup, mode<<6|(watermark&0x3F))
	})
}

// FifoCount returns the number of samples in the FIFO (F_STATUS[F_CNT], 0–32).
func (c *FXAS21002CFull) FifoCount() (uint8, error) {
	v, err := c.readReg(fxas21002cRegFStatus)
	return v & 0x3F, err
}

// ReadFifo drains the FIFO, one 6-byte burst per sample, and returns the
// samples in rad/s, oldest first.
func (c *FXAS21002CFull) ReadFifo() ([][3]float32, error) {
	n, err := c.FifoCount()
	if err != nil {
		return nil, err
	}
	out := make([][3]float32, 0, n)
	for i := uint8(0); i < n; i++ {
		x, y, z, err := c.Gyro()
		if err != nil {
			return nil, err
		}
		out = append(out, [3]float32{x, y, z})
	}
	return out, nil
}

// SetWrapToOne chooses where the register auto-increment wraps after
// OUT_Z_LSB: true → OUT_X_MSB (0x01), false → STATUS (0x00).
func (c *FXAS21002CFull) SetWrapToOne(enable bool) error {
	var v uint8
	if enable {
		v = 0x08
	}
	return c.inStandby(func() error { return c.modify(fxas21002cRegCtrlReg3, 0x08, v) })
}

// SetRateThreshold configures rate-threshold detection. THS = round(threshold /
// (256 × sensitivity)) − 1, clamped 0–127. axes is an OR of FXAS21002CAxisX/Y/Z;
// count is the debounce count in ODR periods; latch holds events until
// ReadRateThreshold; clearOnBelow resets the debounce counter when the rate
// falls below the threshold instead of decrementing it.
func (c *FXAS21002CFull) SetRateThreshold(thresholdDps float32, axes, count uint8, latch, clearOnBelow bool) error {
	if axes&^0x07 != 0 {
		return fmt.Errorf("fxas21002c: invalid axes mask 0x%02X", axes)
	}
	sens := float64(c.sensitivityMdps()) * 1e-3
	ths := int(math.Round(math.Abs(float64(thresholdDps))/(256*sens))) - 1
	if ths < 0 {
		ths = 0
	}
	if ths > 127 {
		ths = 127
	}
	cfg := axes
	if latch {
		cfg |= 0x08
	}
	thsReg := uint8(ths)
	if clearOnBelow {
		thsReg |= 0x80
	}
	return c.inStandby(func() error {
		for _, w := range [][2]uint8{
			{fxas21002cRegRtCfg, cfg}, {fxas21002cRegRtThs, thsReg}, {fxas21002cRegRtCount, count},
		} {
			if err := c.writeReg(w[0], w[1]); err != nil {
				return err
			}
		}
		return nil
	})
}

// ReadRateThreshold reads RT_SRC; this clears latched events.
func (c *FXAS21002CFull) ReadRateThreshold() (uint8, error) { return c.readReg(fxas21002cRegRtSrc) }

// SetInterruptPin configures the INT1/INT2 polarity and driver (IPOL, PP_OD).
func (c *FXAS21002CFull) SetInterruptPin(activeHigh, openDrain bool) error {
	var v uint8
	if activeHigh {
		v |= 0x02
	}
	if openDrain {
		v |= 0x01
	}
	return c.modify(fxas21002cRegCtrlReg2, 0x03, v)
}

// fxas21002cSourceBits returns the CTRL_REG2 enable and INT1-route bits.
func fxas21002cSourceBits(source uint8) (en, cfg uint8, err error) {
	switch source {
	case FXAS21002CSourceDataReady:
		return 0x04, 0x08, nil
	case FXAS21002CSourceRateThreshold:
		return 0x10, 0x20, nil
	case FXAS21002CSourceFifo:
		return 0x40, 0x80, nil
	}
	return 0, 0, fmt.Errorf("fxas21002c: source must be a single FXAS21002CSource* constant, got 0x%02X", source)
}

// EnableInterrupt enables one interrupt source and routes it to INT1
// (pin = 1) or INT2 (pin = 2).
func (c *FXAS21002CFull) EnableInterrupt(source, pin uint8) error {
	en, cfg, err := fxas21002cSourceBits(source)
	if err != nil {
		return err
	}
	if pin != 1 && pin != 2 {
		return fmt.Errorf("fxas21002c: pin must be 1 or 2, got %d", pin)
	}
	v := en
	if pin == 1 {
		v |= cfg
	}
	return c.modify(fxas21002cRegCtrlReg2, en|cfg, v)
}

// DisableInterrupt disables one interrupt source.
func (c *FXAS21002CFull) DisableInterrupt(source uint8) error {
	en, _, err := fxas21002cSourceBits(source)
	if err != nil {
		return err
	}
	return c.modify(fxas21002cRegCtrlReg2, en, 0)
}

// PollInterrupt reads INT_SRC_FLAG and returns a mask of the
// FXAS21002CSource* constants. Data-ready clears by reading the output
// registers; a latched rate threshold by ReadRateThreshold.
func (c *FXAS21002CFull) PollInterrupt() (uint8, error) {
	v, err := c.readReg(fxas21002cRegIntSrcFlag)
	return v & 0x07, err
}

// OnInterrupt subscribes callback to the chip's INT1 (pin = 1) or INT2
// (pin = 2) line. The callback receives the PollInterrupt mask and is only
// called for a non-zero status. The delivery uses the connection's IntPin when
// one is wired (falling edge for active-low, rising for active-high) and falls
// back to a 5 ms polling goroutine otherwise.
func (c *FXAS21002CFull) OnInterrupt(callback func(uint8), pin uint8) error {
	if pin != 1 && pin != 2 {
		return fmt.Errorf("fxas21002c: pin must be 1 or 2, got %d", pin)
	}
	c.mu.Lock()
	if c.unsubscribe != nil {
		c.unsubscribe()
		c.unsubscribe = nil
	}
	if c.pollPin != nil {
		_ = c.pollPin.Close()
		c.pollPin = nil
	}
	c.callback = callback
	c.mu.Unlock()

	ctrl2, err := c.readReg(fxas21002cRegCtrlReg2)
	if err != nil {
		return err
	}
	trigger := connection.Falling
	if ctrl2&0x02 != 0 {
		trigger = connection.Rising
	}
	in := c.conn.IntPin()
	if in == nil {
		poll := connection.NewDefaultPollingInputPin()
		c.mu.Lock()
		c.pollPin = poll
		c.mu.Unlock()
		in = poll
	}
	unsub := in.OnEdge(trigger, func() { c.handleEdge() })
	c.mu.Lock()
	c.unsubscribe = unsub
	c.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops the interrupt delivery.
func (c *FXAS21002CFull) OffInterrupt() error {
	c.mu.Lock()
	unsub := c.unsubscribe
	c.unsubscribe = nil
	c.callback = nil
	poll := c.pollPin
	c.pollPin = nil
	c.mu.Unlock()
	if unsub != nil {
		unsub()
	}
	if poll != nil {
		return poll.Close()
	}
	return nil
}

// handleEdge reads the interrupt sources and dispatches the callback.
func (c *FXAS21002CFull) handleEdge() {
	status, err := c.PollInterrupt()
	if err != nil || status == 0 {
		return
	}
	c.mu.Lock()
	callback := c.callback
	c.mu.Unlock()
	if callback != nil {
		callback(status)
	}
}
