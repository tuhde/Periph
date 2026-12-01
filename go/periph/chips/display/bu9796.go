// BU9796 (BU97960MUV) — low duty LCD segment driver (ROHM).
//
// 1/8 duty (SEG0–SEG14 × COM0–COM7, up to 120 segments, 1/4 bias) or 1/4
// duty (up to 76 segments, 1/3 bias) with a 15-byte display RAM, a 32-step
// electrical volume register (EVR) for the contrast and a selectable frame
// frequency. Fixed I²C address 0x3E.
//
// Every command byte carries a C bit (bit 7): 1 = another command follows,
// 0 = display data follows. The driver keeps a 15-byte shadow of the display
// RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).

package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	// BU9796Address is the fixed 7-bit I²C address.
	BU9796Address uint8 = 0x3E
	// BU9796Segments is the number of segment columns (display RAM bytes).
	BU9796Segments = 15
	// BU9796Commons is the number of common lines in 1/8 duty.
	BU9796Commons = 8
)

// BU9796AllPixels selects the all-pixel mode (APCTL).
type BU9796AllPixels uint8

const (
	// BU9796PixelsNormal shows the display RAM.
	BU9796PixelsNormal BU9796AllPixels = 0
	// BU9796PixelsOn forces all pixels on (APON).
	BU9796PixelsOn BU9796AllPixels = 2
	// BU9796PixelsOff forces all pixels off (APOFF).
	BU9796PixelsOff BU9796AllPixels = 1
)

// Command bytes with C = 1 (another command follows).
const (
	bu9796ICSet          uint8 = 0xF0
	bu9796ICSetReset     uint8 = 0xF2
	bu9796ICSetFrameInv  uint8 = 0x04
	bu9796ICSetDisplayOn uint8 = 0x01
	bu9796DisCtl         uint8 = 0xE2
	bu9796EVRSet         uint8 = 0xC0
	bu9796ModeSet        uint8 = 0xFC
	bu9796APCtl          uint8 = 0xF8
	bu9796ADSetRead      uint8 = 0x80
)

// Frame frequency (Hz) → DISCTL P3 P2 code and FRSEL.
var bu9796FrameRates = map[int][2]uint8{
	80: {0, 0}, 71: {1, 0}, 64: {2, 0}, 50: {3, 0},
	233: {0, 1}, 197: {1, 1}, 160: {2, 1}, 122: {3, 1},
}

var bu9796WaitScale = 1.0 // multiplier for every wait; unit tests set it to 0

// ErrBU9796Argument is returned for an out-of-range argument.
var ErrBU9796Argument = errors.New("bu9796: argument out of range")

// Two nominal frames: covers one frame at the slowest oscillator spread.
func bu9796FrameWait(hz int) {
	ms := (2000 + hz - 1) / hz
	if d := time.Duration(float64(ms) * bu9796WaitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

// BU9796Minimal is the minimal BU9796 interface: segments in a 15-byte
// shadow RAM written to the chip in the default 1/8-duty mode.
type BU9796Minimal struct {
	conn           connection.Connection
	shadow         [BU9796Segments]byte
	display        bool
	frameInversion bool
	duty8          bool
	hz             int
}

// NewBU9796Minimal creates the driver; there is no bus access until Init.
func NewBU9796Minimal(conn connection.Connection) *BU9796Minimal {
	return &BU9796Minimal{conn: conn, display: true, frameInversion: true, duty8: true, hz: 80}
}

func (d *BU9796Minimal) icset() byte {
	v := bu9796ICSet
	if d.frameInversion {
		v |= bu9796ICSetFrameInv
	}
	if d.display {
		v |= bu9796ICSetDisplayOn
	}
	return v
}

func (d *BU9796Minimal) resetState() {
	d.display = false
	d.frameInversion = true
	d.duty8 = true
	d.hz = 80
}

func (d *BU9796Minimal) writeData(address, n int) error {
	buf := make([]byte, 0, 1+n)
	buf = append(buf, byte(address)) // ADSET with C = 0: display data follows
	buf = append(buf, d.shadow[address:address+n]...)
	return d.conn.Write(buf)
}

// Init runs the start sequence: software reset, DISCTL 80 Hz, EVR 0,
// MODESET 1/8 duty, ADSET 0 + 15 zero bytes in one transaction, then display
// on and a two-frame wait (25 ms).
func (d *BU9796Minimal) Init() error {
	d.shadow = [BU9796Segments]byte{}
	d.resetState()
	d.display = true
	seq := append([]byte{bu9796ICSetReset, bu9796DisCtl, bu9796EVRSet, bu9796ModeSet, 0x00}, make([]byte, BU9796Segments)...)
	if err := d.conn.Write(seq); err != nil {
		return err
	}
	if err := d.conn.Write([]byte{d.icset()}); err != nil {
		return err
	}
	bu9796FrameWait(d.hz)
	return nil
}

// Clear zeroes all 15 RAM bytes (all segments off) and the shadow RAM.
func (d *BU9796Minimal) Clear() error {
	d.shadow = [BU9796Segments]byte{}
	return d.writeData(0, BU9796Segments)
}

// WriteRaw writes display data starting at a DDRAM address (0–14; ADSET +
// data) and copies it into the shadow RAM. In 1/8 duty each byte is one
// segment column (bit n = COMn); address + len(data) must not exceed 15.
func (d *BU9796Minimal) WriteRaw(address int, data []byte) error {
	if address < 0 || address >= BU9796Segments || address+len(data) > BU9796Segments {
		return ErrBU9796Argument
	}
	copy(d.shadow[address:], data)
	return d.writeData(address, len(data))
}

// SetSegment sets (on = true) or clears one segment (seg 0–14, com 0–7) in
// the shadow RAM and writes its column.
func (d *BU9796Minimal) SetSegment(seg, com int, on bool) error {
	if seg < 0 || seg >= BU9796Segments || com < 0 || com >= BU9796Commons {
		return ErrBU9796Argument
	}
	if on {
		d.shadow[seg] |= 1 << uint(com)
	} else {
		d.shadow[seg] &^= 1 << uint(com)
	}
	return d.writeData(seg, 1)
}

// Update writes the whole 15-byte shadow RAM in one transaction.
func (d *BU9796Minimal) Update() error {
	return d.writeData(0, BU9796Segments)
}

// BU9796Full extends BU9796Minimal with display on/off, contrast (EVR),
// duty/bias, frame frequency, inversion mode, all-pixel control, software
// reset, register read-back and shadow-RAM pixel read.
type BU9796Full struct {
	*BU9796Minimal
}

// NewBU9796Full creates the driver; there is no bus access until Init.
func NewBU9796Full(conn connection.Connection) *BU9796Full {
	return &BU9796Full{NewBU9796Minimal(conn)}
}

func (d *BU9796Full) command(cmds ...byte) error {
	return d.conn.Write(cmds)
}

func (d *BU9796Full) modeset() byte {
	v := bu9796ModeSet | bu9796FrameRates[d.hz][1]<<1
	if !d.duty8 {
		v |= 1
	}
	return v
}

// DisplayOn switches the display on (ICSET P0, keeps the waveform bit) and
// waits two frames so a following DisplayOff is never sent within one frame.
func (d *BU9796Full) DisplayOn() error {
	d.display = true
	if err := d.command(d.icset()); err != nil {
		return err
	}
	bu9796FrameWait(d.hz)
	return nil
}

// DisplayOff switches the display off (ICSET P0 = 0, keeps the waveform bit).
func (d *BU9796Full) DisplayOff() error {
	d.display = false
	return d.command(d.icset())
}

// SetContrast sets the electrical volume register (EVRSET, 0–31; 0 drives
// V0 = VLCD, 31 about 0.49 × VLCD).
func (d *BU9796Full) SetContrast(evr int) error {
	if evr < 0 || evr > 31 {
		return ErrBU9796Argument
	}
	return d.command(bu9796EVRSet | byte(evr))
}

// SetDuty selects duty and bias (MODESET P0): true = 1/8 duty and 1/4 bias,
// false = 1/4 duty and 1/3 bias.
func (d *BU9796Full) SetDuty(duty8 bool) error {
	d.duty8 = duty8
	return d.command(d.modeset())
}

// SetFrameRate sets the frame frequency (DISCTL P3 P2 + MODESET FRSEL): 80,
// 71, 64 or 50 Hz (normal mode) or 233, 197, 160 or 122 Hz (200 Hz mode).
func (d *BU9796Full) SetFrameRate(hz int) error {
	r, ok := bu9796FrameRates[hz]
	if !ok {
		return ErrBU9796Argument
	}
	d.hz = hz
	return d.command(bu9796DisCtl|r[0]<<2, d.modeset())
}

// SetInversion selects the LCD drive waveform (ICSET P2, keeps the display
// bit): true = line inversion, false = frame inversion (reset).
func (d *BU9796Full) SetInversion(line bool) error {
	d.frameInversion = !line
	return d.command(d.icset())
}

// AllPixels forces all pixels on or off, or returns to RAM display (APCTL).
func (d *BU9796Full) AllPixels(mode BU9796AllPixels) error {
	if mode != BU9796PixelsNormal && mode != BU9796PixelsOn && mode != BU9796PixelsOff {
		return ErrBU9796Argument
	}
	return d.command(bu9796APCtl | byte(mode))
}

// SoftwareReset sends ICSET P1 (0xF2): display off, EVR 0, 80 Hz, frame
// inversion, 1/8 duty. The DDRAM and the shadow RAM keep their contents;
// call Update and DisplayOn afterwards.
func (d *BU9796Full) SoftwareReset() error {
	if err := d.command(bu9796ICSetReset); err != nil {
		return err
	}
	d.resetState()
	return nil
}

// ReadRegister reads REG1 (which = 1: FRSEL, duty, reset condition, EVR) or
// REG2 (which = 2: frame frequency, waveform, display, APON, APOFF) in read
// mode: ADSET 0x8F / 0x90, then a separate one-byte read.
func (d *BU9796Full) ReadRegister(which int) (uint8, error) {
	var sel byte
	switch which {
	case 1:
		sel = 0x0F
	case 2:
		sel = 0x10
	default:
		return 0, ErrBU9796Argument
	}
	if err := d.command(bu9796ADSetRead | sel); err != nil {
		return 0, err
	}
	b, err := d.conn.Read(1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// GetPixel returns one segment (seg 0–14, com 0–7) from the shadow RAM
// without bus access.
func (d *BU9796Full) GetPixel(seg, com int) (bool, error) {
	if seg < 0 || seg >= BU9796Segments || com < 0 || com >= BU9796Commons {
		return false, ErrBU9796Argument
	}
	return d.shadow[seg]&(1<<uint(com)) != 0, nil
}
