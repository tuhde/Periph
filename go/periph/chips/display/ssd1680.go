package display

import (
	"errors"
	"fmt"
	"math/bits"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1680 colours.
const (
	SSD1680Black uint8 = 0
	SSD1680White uint8 = 1
	SSD1680Red   uint8 = 2
)

// SSD1680 update modes.
const (
	SSD1680ModeColor uint8 = 0
	SSD1680ModeBW    uint8 = 1
)

// SSD1680 maximum panel size.
const (
	SSD1680MaxWidth  = 176
	SSD1680MaxHeight = 296
)

const (
	ssd1680CmdDriverOutput  uint8 = 0x01
	ssd1680CmdGateVoltage   uint8 = 0x03
	ssd1680CmdSourceVoltage uint8 = 0x04
	ssd1680CmdSoftStart     uint8 = 0x0C
	ssd1680CmdDeepSleep     uint8 = 0x10
	ssd1680CmdDataEntry     uint8 = 0x11
	ssd1680CmdSWReset       uint8 = 0x12
	ssd1680CmdTempSensor    uint8 = 0x18
	ssd1680CmdWriteTemp     uint8 = 0x1A
	ssd1680CmdActivate      uint8 = 0x20
	ssd1680CmdUpdateCtrl1   uint8 = 0x21
	ssd1680CmdUpdateCtrl2   uint8 = 0x22
	ssd1680CmdRAMBW         uint8 = 0x24
	ssd1680CmdRAMRed        uint8 = 0x26
	ssd1680CmdVcom          uint8 = 0x2C
	ssd1680CmdLUT           uint8 = 0x32
	ssd1680CmdBorder        uint8 = 0x3C
	ssd1680CmdEndOption     uint8 = 0x3F
	ssd1680CmdRAMX          uint8 = 0x44
	ssd1680CmdRAMY          uint8 = 0x45
	ssd1680CmdCounterX      uint8 = 0x4E
	ssd1680CmdCounterY      uint8 = 0x4F
)

// SSD1680 errors.
var (
	// ErrSSD1680BusyTimeout is returned when BUSY does not go low within the timeout.
	ErrSSD1680BusyTimeout = errors.New("ssd1680: BUSY did not go low within the timeout")
	// ErrSSD1680InvalidWindow is returned by ShowRegion for an empty or off-panel window.
	ErrSSD1680InvalidWindow = errors.New("ssd1680: window is empty or outside the panel")
	// ErrSSD1680InvalidVoltage is returned by SetSourceVoltage when VSH1 < VSH2.
	ErrSSD1680InvalidVoltage = errors.New("ssd1680: vsh1 must not be lower than vsh2")
	// ErrSSD1680InvalidLUT is returned by WriteLUT for a table that is not 153 or 159 bytes.
	ErrSSD1680InvalidLUT = errors.New("ssd1680: lut must be 153 or 159 bytes")
)

// SSD1680Minimal drives an SSD1680 black/white/red e-paper controller (up to
// 176 x 296 pixels).
//
// The driver keeps the picture in framebuffers and sends it on Show(), which
// writes both RAM planes and runs a full update (0x22 + 0x20) with the OTP
// waveform. Show blocks until BUSY is low again (several seconds, about 15 s
// for three-colour panels).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY (see specs/transport_display.md). RES# and BUSY must be wired; BUSY is
// active high. Give the connection a reset pulse of at least 10 ms with
// SetResetTiming. Every command is sent with SendCommandHoldCS.
type SSD1680Minimal struct {
	conn     connection.DisplayConn
	width    int
	height   int
	rowBytes int
	size     int
	timeout  time.Duration
	bw       []byte
	red      []byte // nil until the first red pixel
	mode     uint8
	userLUT  bool
	flipH    bool
	flipV    bool
	gateScan uint8
	asleep   bool
}

// NewSSD1680Minimal runs the initialisation sequence and leaves the panel
// picture unchanged until Show().
//
// width is a multiple of 8 in 8..176, height in 1..296 (264 for the 2.7inch
// e-Paper (B) V2); busyTimeout limits every BUSY wait (<= 0 waits forever,
// 30 s is a good default).
func NewSSD1680Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1680Minimal, error) {
	if width < 8 || width > SSD1680MaxWidth || width%8 != 0 {
		return nil, fmt.Errorf("ssd1680: width %d must be a multiple of 8 in 8..%d", width, SSD1680MaxWidth)
	}
	if height < 1 || height > SSD1680MaxHeight {
		return nil, fmt.Errorf("ssd1680: height %d must be in 1..%d", height, SSD1680MaxHeight)
	}
	d := &SSD1680Minimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: width / 8,
		size:     width / 8 * height,
		timeout:  busyTimeout,
	}
	d.bw = make([]byte, d.size)
	for i := range d.bw {
		d.bw[i] = 0xFF
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the panel width in pixels.
func (d *SSD1680Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *SSD1680Minimal) Height() int { return d.height }

// Clear fills the framebuffers with one colour (SSD1680White, SSD1680Black or
// SSD1680Red). The panel is unchanged until Show().
func (d *SSD1680Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == SSD1680White {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if color == SSD1680Red {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		for i := range d.red {
			d.red[i] = 0xFF
		}
	} else if d.red != nil {
		for i := range d.red {
			d.red[i] = 0
		}
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
// The red plane is allocated on the first SSD1680Red pixel.
func (d *SSD1680Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == SSD1680White {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if color == SSD1680Red {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		d.red[index] |= mask
	} else if d.red != nil {
		d.red[index] &^= mask
	}
}

// Show writes both planes to the controller RAM and runs a full display
// update. A sleeping controller is woken (hardware reset + initialisation)
// first. It returns ErrSSD1680BusyTimeout when a BUSY wait times out.
func (d *SSD1680Minimal) Show() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.writeWindow(0, d.rowBytes-1, 0, d.height-1); err != nil {
		return err
	}
	return d.update()
}

// Sleep enters deep sleep mode 1 (RAM retained). Only a hardware reset restores
// communication; Show() and Wake() do that. The panel keeps its image.
func (d *SSD1680Minimal) Sleep() error { return d.deepSleep(0x01) }

func (d *SSD1680Minimal) command(cmd uint8, data ...byte) error {
	return d.conn.SendCommandHoldCS(cmd, data)
}

func (d *SSD1680Minimal) waitReady(timeout time.Duration) error {
	ok, err := d.conn.WaitBusy(true, timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrSSD1680BusyTimeout
	}
	return nil
}

// ssd1680Run runs the steps in order and stops at the first error.
func ssd1680Run(steps ...func() error) error {
	for _, step := range steps {
		if err := step(); err != nil {
			return err
		}
	}
	return nil
}

func (d *SSD1680Minimal) initSequence() error {
	d.conn.Delay(10 * time.Millisecond)
	wait := func() error { return d.waitReady(d.timeout) }
	return ssd1680Run(
		d.conn.Reset,
		wait,
		func() error { return d.command(ssd1680CmdSWReset) },
		wait,
		func() error { d.conn.Delay(10 * time.Millisecond); return nil },
		d.writeDriverOutput,
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.command(ssd1680CmdBorder, 0x05) },
		func() error { return d.command(ssd1680CmdTempSensor, 0x80) },
		func() error { return d.command(ssd1680CmdSoftStart, 0x8B, 0x9C, 0x96, 0x0F) },
		func() error { return d.setCounters(0, 0) },
		wait,
	)
}

func (d *SSD1680Minimal) wake() error {
	d.asleep = false
	d.userLUT = false // the waveform registers do not survive the reset
	return d.initSequence()
}

func (d *SSD1680Minimal) deepSleep(mode byte) error {
	// BUSY stays high until the next hardware reset, so there is no wait here
	if err := d.command(ssd1680CmdDeepSleep, mode); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *SSD1680Minimal) writeDriverOutput() error {
	last := d.height - 1
	return d.command(ssd1680CmdDriverOutput, byte(last), byte(last>>8), d.gateScan)
}

func (d *SSD1680Minimal) writeDataEntry() error {
	// AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
	mode := byte(0x03)
	if d.flipH {
		mode &^= 0x01
	}
	if d.flipV {
		mode &^= 0x02
	}
	return d.command(ssd1680CmdDataEntry, mode)
}

func (d *SSD1680Minimal) ramX(columnByte int) byte {
	if d.flipH {
		return byte(d.rowBytes - 1 - columnByte)
	}
	return byte(columnByte)
}

func (d *SSD1680Minimal) ramY(row int) int {
	if d.flipV {
		return d.height - 1 - row
	}
	return row
}

func (d *SSD1680Minimal) setWindow(bx0, bx1, y0, y1 int) error {
	if err := d.command(ssd1680CmdRAMX, d.ramX(bx0), d.ramX(bx1)); err != nil {
		return err
	}
	ys, ye := d.ramY(y0), d.ramY(y1)
	return d.command(ssd1680CmdRAMY, byte(ys), byte(ys>>8), byte(ye), byte(ye>>8))
}

func (d *SSD1680Minimal) setCounters(columnByte, row int) error {
	if err := d.command(ssd1680CmdCounterX, d.ramX(columnByte)); err != nil {
		return err
	}
	y := d.ramY(row)
	return d.command(ssd1680CmdCounterY, byte(y), byte(y>>8))
}

// windowBytes returns the window's bytes of one plane; the full unmirrored
// frame is passed through without a copy.
func (d *SSD1680Minimal) windowBytes(plane []byte, bx0, bx1, y0, y1 int) []byte {
	count := bx1 - bx0 + 1
	if plane != nil && count == d.rowBytes && !d.flipH {
		return plane[y0*d.rowBytes : (y1+1)*d.rowBytes]
	}
	out := make([]byte, count*(y1-y0+1))
	if plane == nil {
		return out
	}
	for row := y0; row <= y1; row++ {
		start := row*d.rowBytes + bx0
		copy(out[(row-y0)*count:], plane[start:start+count])
	}
	if d.flipH {
		// X decrement mirrors the byte order only; the 8 pixels of a byte are
		// mirrored here
		for i, b := range out {
			out[i] = bits.Reverse8(b)
		}
	}
	return out
}

func (d *SSD1680Minimal) writeWindow(bx0, bx1, y0, y1 int) error {
	for i, plane := range [][]byte{d.bw, d.red} {
		cmd := ssd1680CmdRAMBW
		if i == 1 {
			cmd = ssd1680CmdRAMRed
		}
		if err := d.setCounters(bx0, y0); err != nil {
			return err
		}
		if err := d.conn.SendCommandHoldCS(cmd, d.windowBytes(plane, bx0, bx1, y0, y1)); err != nil {
			return err
		}
	}
	return nil
}

func (d *SSD1680Minimal) update() error {
	// 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
	// and therefore keep a user waveform
	sequence := byte(0xF7)
	if d.userLUT {
		sequence = 0xC7
	}
	if d.mode == SSD1680ModeBW {
		sequence |= 0x08
	}
	if err := d.command(ssd1680CmdUpdateCtrl2, sequence); err != nil {
		return err
	}
	if err := d.command(ssd1680CmdActivate); err != nil {
		return err
	}
	return d.waitReady(d.timeout)
}
