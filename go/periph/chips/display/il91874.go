package display

import (
	"errors"
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// IL91874 colours.
const (
	IL91874Black uint8 = 0
	IL91874White uint8 = 1
	IL91874Red   uint8 = 2
)

// IL91874 pixel modes (PSR.BWR): black/white (default) and black/white/red.
const (
	IL91874ModeKW  uint8 = 0
	IL91874ModeKWR uint8 = 1
)

// IL91874 maximum panel size.
const (
	IL91874MaxWidth  = 320
	IL91874MaxHeight = 300
)

const (
	il91874CmdPSR   uint8 = 0x00
	il91874CmdPWR   uint8 = 0x01
	il91874CmdPOF   uint8 = 0x02
	il91874CmdPFS   uint8 = 0x03
	il91874CmdPON   uint8 = 0x04
	il91874CmdBTST  uint8 = 0x06
	il91874CmdDSLP  uint8 = 0x07
	il91874CmdDTM1  uint8 = 0x10
	il91874CmdDRF   uint8 = 0x12
	il91874CmdDTM2  uint8 = 0x13
	il91874CmdPDTM1 uint8 = 0x14
	il91874CmdPDTM2 uint8 = 0x15
	il91874CmdPDRF  uint8 = 0x16
	il91874CmdLUTC  uint8 = 0x20
	il91874CmdOSC   uint8 = 0x30
	il91874CmdTSC   uint8 = 0x40
	il91874CmdTSE   uint8 = 0x41
	il91874CmdCDI   uint8 = 0x50
	il91874CmdLPD   uint8 = 0x51
	il91874CmdTRES  uint8 = 0x61
	il91874CmdREV   uint8 = 0x70
	il91874CmdFLG   uint8 = 0x71
	il91874CmdVV    uint8 = 0x81
	il91874CmdVDCS  uint8 = 0x82
	il91874CmdROTP  uint8 = 0xA2
)

// ErrIL91874BusyTimeout is returned when BUSY_N does not go high within the timeout.
var ErrIL91874BusyTimeout = errors.New("il91874: BUSY_N did not go high within the timeout")

// ErrIL91874InvalidTable is returned by WriteLUT for a table above 4 or a wrong data length.
var ErrIL91874InvalidTable = errors.New("il91874: LUT table must be 0..4 with 44 (VCOM) or 42 bytes")

// ErrIL91874InvalidWindow is returned by ShowRegion for an empty or off-panel window.
var ErrIL91874InvalidWindow = errors.New("il91874: window is empty or outside the panel")

func il91874Code(value, base, step float64, maxCode int) uint8 {
	c := int((value-base)/step + 0.5)
	if c < 0 {
		c = 0
	}
	if c > maxCode {
		c = maxCode
	}
	return uint8(c)
}

// IL91874Minimal drives an IL91874 black/white e-paper controller (up to
// 320 x 300; Waveshare 2.7inch e-Paper V1 believed, unverified; the IL0373 /
// IL0398 command family with partial-window commands). The datasheet is the
// Good Display IL91874 specification v0.3.
//
// The driver keeps the picture in a framebuffer and sends it on Show(). Every
// update is the datasheet sequence DTM1 + DTM2 -> PON -> DRF -> POF, waiting
// on BUSY_N (active low) after each power/refresh step; Show blocks for the
// whole refresh (no stated duration; not yet measured).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY_N (see specs/transport_display.md).
//
// Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
// bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
// differ, so the driver sends OLD = NOT NEW and every pixel is driven to its
// final state. PSR and CDI are written explicitly at initialisation.
type IL91874Minimal struct {
	conn     connection.DisplayConn
	width    int
	height   int
	rowBytes int
	size     int
	timeout  time.Duration
	bw       []byte
	red      []byte // allocated by SetMode(IL91874ModeKWR)
	mode     uint8
	psr      uint8
	cdi      uint8
	tse      int // TSE value sent after PON, -1 = not set
	powered  bool
	asleep   bool
}

// NewIL91874Minimal runs the initialisation sequence: hardware reset, wait for
// BUSY_N, PSR 0x1F (B/W, LUT from OTP, scan up, shift right, booster on),
// TRES, and CDI 0x97 (VBD = 10, DDX = 01). The panel picture is left unchanged
// until Show().
//
// width is even in 2..320, height in 1..300; busyTimeout limits
// every BUSY_N wait (<= 0 waits forever; 30 s is a good default, the
// refresh has no stated duration).
func NewIL91874Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL91874Minimal, error) {
	if width < 2 || width > IL91874MaxWidth || width%2 != 0 {
		return nil, fmt.Errorf("il91874: width %d must be even in 2..%d", width, IL91874MaxWidth)
	}
	if height < 1 || height > IL91874MaxHeight {
		return nil, fmt.Errorf("il91874: height %d must be in 1..%d", height, IL91874MaxHeight)
	}
	d := &IL91874Minimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: (width + 7) / 8,
		size:     (width + 7) / 8 * height,
		timeout:  busyTimeout,
		psr:      0x1F,
		cdi:      0x97,
		mode:     IL91874ModeKW,
		tse:      -1,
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
func (d *IL91874Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *IL91874Minimal) Height() int { return d.height }

// Clear fills the framebuffer with one colour (IL91874White or IL91874Black;
// IL91874Red in IL91874ModeKWR, black in IL91874ModeKW). The panel is unchanged
// until Show().
func (d *IL91874Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == IL91874White {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if d.red != nil {
		r := byte(0)
		if color == IL91874Red && d.mode == IL91874ModeKWR {
			r = 0xFF
		}
		for i := range d.red {
			d.red[i] = r
		}
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
// IL91874Red is drawn as black in IL91874ModeKW.
func (d *IL91874Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == IL91874White {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if d.red != nil {
		if color == IL91874Red && d.mode == IL91874ModeKWR {
			d.red[index] |= mask
		} else {
			d.red[index] &^= mask
		}
	}
}

// Show writes both planes to the controller and runs a full display update:
// DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A sleeping
// controller is woken (hardware reset + initialisation) first. It returns
// ErrIL91874BusyTimeout when a BUSY_N wait exceeds the timeout.
func (d *IL91874Minimal) Show() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.writePlanes(); err != nil {
		return err
	}
	return d.powerCycleRefresh()
}

// Sleep puts the controller into deep sleep (POF if powered, then DSLP with
// check code 0xA5). Only a hardware reset restores communication; Show() and
// Wake() do that. The panel keeps its image.
func (d *IL91874Minimal) Sleep() error {
	if d.powered {
		if err := d.conn.SendCommand(il91874CmdPOF, nil); err != nil {
			return err
		}
		d.powered = false
		if err := d.waitReady(); err != nil {
			return err
		}
	}
	if err := d.conn.SendCommand(il91874CmdDSLP, []byte{0xA5}); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *IL91874Minimal) waitReady() error {
	ok, err := d.conn.WaitBusy(false, d.timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrIL91874BusyTimeout
	}
	return nil
}

func (d *IL91874Minimal) initSequence() error {
	d.powered = false
	if err := d.conn.Reset(); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il91874CmdPSR, []byte{d.psr}); err != nil {
		return err
	}
	tres := []byte{
		byte((d.width >> 8) & 1), byte(d.width & 0xFE),
		byte((d.height >> 8) & 1), byte(d.height & 0xFF),
	}
	if err := d.conn.SendCommand(il91874CmdTRES, tres); err != nil {
		return err
	}
	// KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7)
	return d.conn.SendCommand(il91874CmdCDI, []byte{d.cdi})
}

func (d *IL91874Minimal) wake() error {
	d.asleep = false
	return d.initSequence()
}

func (d *IL91874Minimal) sendZeros(total int) error {
	var zeros [512]byte
	for total > 0 {
		n := total
		if n > len(zeros) {
			n = len(zeros)
		}
		if err := d.conn.SendData(zeros[:n]); err != nil {
			return err
		}
		total -= n
	}
	return nil
}

func (d *IL91874Minimal) sendPlane(cmd uint8, plane []byte) error {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return err
	}
	if plane == nil {
		return d.sendZeros(d.size)
	}
	return d.conn.SendData(plane)
}

func (d *IL91874Minimal) sendInverted(plane []byte) error {
	var block [64]byte
	for len(plane) > 0 {
		n := len(plane)
		if n > len(block) {
			n = len(block)
		}
		for i := 0; i < n; i++ {
			block[i] = ^plane[i]
		}
		if err := d.conn.SendData(block[:n]); err != nil {
			return err
		}
		plane = plane[n:]
	}
	return nil
}

func (d *IL91874Minimal) writePlanes() error {
	if d.mode == IL91874ModeKW {
		if err := d.conn.SendCommand(il91874CmdDTM1, nil); err != nil {
			return err
		}
		if err := d.sendInverted(d.bw); err != nil { // OLD = NOT NEW
			return err
		}
		return d.sendPlane(il91874CmdDTM2, d.bw) // NEW
	}
	if err := d.sendPlane(il91874CmdDTM1, d.bw); err != nil {
		return err
	}
	return d.sendPlane(il91874CmdDTM2, d.red)
}

func (d *IL91874Minimal) powerCycleRefresh() error {
	if err := d.powerOn(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il91874CmdDRF, nil); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	return d.powerOff()
}

// powerOn sends PON, waits for BUSY_N, then the stored TSE (only active after PON).
func (d *IL91874Minimal) powerOn() error {
	if err := d.conn.SendCommand(il91874CmdPON, nil); err != nil {
		return err
	}
	d.powered = true
	if err := d.waitReady(); err != nil {
		return err
	}
	if d.tse >= 0 {
		return d.conn.SendCommand(il91874CmdTSE, []byte{byte(d.tse)})
	}
	return nil
}

func (d *IL91874Minimal) powerOff() error {
	if err := d.conn.SendCommand(il91874CmdPOF, nil); err != nil {
		return err
	}
	d.powered = false
	return d.waitReady()
}

// IL91874Full extends IL91874Minimal with drawing helpers, the partial-window
// update (PDTM1 / PDTM2 / PDRF), pixel mode / scan direction, power, VCOM and
// power-off settings, oscillator, user LUTs and the read commands (status, temperature,
// revision, VCOM, low power, OTP).
//
// Register layouts follow the IL91874 datasheet; see specs/display/il91874.md. The Read*
// methods need a half-duplex wire mode; with a simplex connection they
// return connection.ErrReadUnavailable.
type IL91874Full struct {
	*IL91874Minimal
}

// NewIL91874Full is NewIL91874Minimal returning the full interface.
func NewIL91874Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL91874Full, error) {
	m, err := NewIL91874Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &IL91874Full{IL91874Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (IL91874Red only in
// IL91874ModeKWR; IL91874Black when out of range).
func (d *IL91874Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return IL91874Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.mode == IL91874ModeKWR && d.red[index]&mask != 0 {
		return IL91874Red
	}
	if d.bw[index]&mask != 0 {
		return IL91874White
	}
	return IL91874Black
}

func il91874Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *IL91874Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := il91874Abs(x1 - x0)
	dy := -il91874Abs(y1 - y0)
	sx, sy := 1, 1
	if x0 >= x1 {
		sx = -1
	}
	if y0 >= y1 {
		sy = -1
	}
	err := dx + dy
	for {
		d.SetPixel(x0, y0, color)
		if x0 == x1 && y0 == y1 {
			break
		}
		e2 := 2 * err
		if e2 >= dy {
			err += dy
			x0 += sx
		}
		if e2 <= dx {
			err += dx
			y0 += sy
		}
	}
}

// DrawRect draws a rectangle outline, or a filled rectangle when fill is true.
func (d *IL91874Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
	if w <= 0 || h <= 0 {
		return
	}
	if fill {
		for j := 0; j < h; j++ {
			for i := 0; i < w; i++ {
				d.SetPixel(x+i, y+j, color)
			}
		}
		return
	}
	d.DrawLine(x, y, x+w-1, y, color)
	d.DrawLine(x, y+h-1, x+w-1, y+h-1, color)
	d.DrawLine(x, y, x, y+h-1, color)
	d.DrawLine(x+w-1, y, x+w-1, y+h-1, color)
}

// Blit copies a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to
// whole bytes) into the framebuffer. Set bits are drawn in color, clear bits
// leave the framebuffer unchanged.
func (d *IL91874Full) Blit(x, y int, data []byte, w, h int, color uint8) {
	if w <= 0 || h <= 0 {
		return
	}
	rowBytes := (w + 7) / 8
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			if data[j*rowBytes+(i>>3)]&(0x80>>uint(i&7)) != 0 {
				d.SetPixel(x+i, y+j, color)
			}
		}
	}
}

// ShowRegion updates only a window: PON, PDTM1 / PDTM2 with the window's bytes
// (x and w widened to whole 8-pixel columns), PDRF with the window, wait
// BUSY_N, POF. It saves SPI time; the waveform is the OTP waveform (the
// datasheet defines no partial waveform), so flicker-freeness is unconfirmed.
// dataFollowVcom sets DFV_EN (B/W mode only): pixels whose NEW and OLD bits are
// equal in the window follow the VCOM LUT. It returns ErrIL91874InvalidWindow
// for an empty or off-panel window.
func (d *IL91874Full) ShowRegion(x, y, w, h int, dataFollowVcom bool) error {
	if w <= 0 || h <= 0 {
		return ErrIL91874InvalidWindow
	}
	if x < 0 {
		w += x
		x = 0
	}
	if y < 0 {
		h += y
		y = 0
	}
	if x >= d.width || y >= d.height || w <= 0 || h <= 0 {
		return ErrIL91874InvalidWindow
	}
	x0 := x &^ 7
	x1 := (x + w - 1) | 7
	if x1 >= d.rowBytes*8 {
		x1 = d.rowBytes*8 - 1
	}
	y0 := y
	y1 := y + h - 1
	if y1 >= d.height {
		y1 = d.height - 1
	}
	ww := x1 - x0 + 1
	length := y1 - y0 + 1
	win := []byte{
		byte((x0 >> 8) & 1), byte(x0 & 0xF8),
		byte((y0 >> 8) & 1), byte(y0 & 0xFF),
		byte((ww >> 8) & 1), byte(ww & 0xF8),
		byte((length >> 8) & 1), byte(length & 0xFF),
	}
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.powerOn(); err != nil {
		return err
	}
	winBytes := ww / 8
	for plane := 0; plane < 2; plane++ {
		cmd := il91874CmdPDTM1
		if plane == 1 {
			cmd = il91874CmdPDTM2
		}
		if err := d.conn.SendCommand(cmd, win); err != nil {
			return err
		}
		// KW: PDTM1 = OLD = NOT NEW, PDTM2 = NEW (both from the B/W buffer);
		// KWR: PDTM1 = B/W plane, PDTM2 = red plane.
		src := d.bw
		if plane == 1 && d.mode == IL91874ModeKWR {
			src = d.red
		}
		invert := d.mode == IL91874ModeKW && plane == 0
		for row := y0; row <= y1; row++ {
			var err error
			if src == nil {
				err = d.sendZeros(winBytes)
			} else {
				start := row*d.rowBytes + (x0 >> 3)
				if invert {
					err = d.sendInverted(src[start : start+winBytes])
				} else {
					err = d.conn.SendData(src[start : start+winBytes])
				}
			}
			if err != nil {
				return err
			}
		}
	}
	if dataFollowVcom && d.mode == IL91874ModeKW {
		win[0] |= 0x80
	}
	if err := d.conn.SendCommand(il91874CmdPDRF, win); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	return d.powerOff()
}

// Wake runs a hardware reset and the initialisation sequence (exit from deep
// sleep). The framebuffers are kept.
func (d *IL91874Full) Wake() error { return d.wake() }

// WaitBusy waits for BUSY_N to go high; the second result is false on
// timeout. timeout <= 0 waits forever.
func (d *IL91874Full) WaitBusy(timeout time.Duration) (bool, error) {
	return d.conn.WaitBusy(false, timeout)
}

func (d *IL91874Full) writePSR() error {
	return d.conn.SendCommand(il91874CmdPSR, []byte{d.psr})
}

// SetMode selects the pixel mode (PSR.BWR and the matching CDI):
// IL91874ModeKW (black/white, default) or IL91874ModeKWR (black/white/red;
// allocates the red plane, needs KWR waveforms in OTP). The framebuffer is
// kept.
func (d *IL91874Full) SetMode(mode uint8) error {
	if mode == IL91874ModeKWR {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		d.mode = IL91874ModeKWR
		d.psr &^= 0x10
		d.cdi = 0xD7
	} else {
		d.mode = IL91874ModeKW
		d.psr |= 0x10
		d.cdi = 0x97
	}
	if err := d.writePSR(); err != nil {
		return err
	}
	return d.conn.SendCommand(il91874CmdCDI, []byte{d.cdi})
}

// SetFlip mirrors the picture: horizontal clears SHL, vertical clears UD. The
// framebuffer is unchanged.
func (d *IL91874Full) SetFlip(horizontal, vertical bool) error {
	if horizontal {
		d.psr &^= 0x04
	} else {
		d.psr |= 0x04
	}
	if vertical {
		d.psr &^= 0x08
	} else {
		d.psr |= 0x08
	}
	return d.writePSR()
}

// SetPower writes PWR (internal DC-DC).
//
// Advanced: the values must match the panel vendor's; a wrong set can drive
// the panel outside its rating. The driver does not write PWR by default.
// vsh, vsl (magnitude) and vshr (signed, |value|) are 2.4..11.0 V in 0.2 V
// steps; vgh is 16, 15, 14 or 13 V (VGL = -VGH).
func (d *IL91874Full) SetPower(vsh, vsl, vshr, vgh float64) error {
	if vsl < 0 {
		vsl = -vsl
	}
	neg := vshr < 0
	if neg {
		vshr = -vshr
	}
	lv := int(16.0 - vgh + 0.5)
	if lv < 0 {
		lv = 0
	}
	if lv > 3 {
		lv = 3
	}
	r := il91874Code(vshr, 2.4, 0.2, 0x2B)
	if neg {
		r |= 0x40
	}
	return d.conn.SendCommand(il91874CmdPWR, []byte{
		0x03,     // VDS_EN | VDG_EN
		byte(lv), // VCOM_HV = 0, VGHL_LV[1:0]
		il91874Code(vsh, 2.4, 0.2, 0x2B),
		il91874Code(vsl, 2.4, 0.2, 0x2B),
		r,
	})
}

// SetVcomDc writes VDCS: -0.10 .. -3.00 V in 0.05 V steps.
func (d *IL91874Full) SetVcomDc(volts float64) error {
	return d.conn.SendCommand(il91874CmdVDCS, []byte{il91874Code(-0.10-volts, 0.0, 0.05, 0x3A)})
}

// SetOsc writes OSC (0x30) with the raw fields selDiv 0..3 and selF 0..63. The
// datasheet maps them to 20..197 Hz (power-on 0x3C = 76.29 Hz); the driver does
// not convert a frequency.
func (d *IL91874Full) SetOsc(selDiv, selF uint8) error {
	return d.conn.SendCommand(il91874CmdOSC, []byte{(selDiv&3)<<6 | selF&0x3F})
}

// SetSoftStart writes BTST (booster soft start phases A, B, C).
func (d *IL91874Full) SetSoftStart(a, b, c uint8) error {
	return d.conn.SendCommand(il91874CmdBTST, []byte{a, b, c})
}

// SetPowerOffDelays writes PFS: the VSH, VSL and VSHR off delays in ms (5, 10,
// 20 or 40; the nearest value is used).
func (d *IL91874Full) SetPowerOffDelays(vshMs, vslMs, vshrMs int) error {
	code := func(ms int) byte {
		switch {
		case ms < 8:
			return 0
		case ms < 15:
			return 1
		case ms < 30:
			return 2
		}
		return 3
	}
	return d.conn.SendCommand(il91874CmdPFS, []byte{code(vshMs)<<4 | code(vslMs)<<2 | code(vshrMs)})
}

// SetInterval writes CDI (one byte): interval code cdi 0..15 (0b0111 = 10
// hsync), border VBD 0..3 (2 in KW mode as at initialisation, 3 in KWR) and
// data polarity DDX 0..3. The framebuffer mapping assumes polarity 1;
// changing it is the caller's responsibility.
func (d *IL91874Full) SetInterval(cdi, border, polarity uint8) error {
	d.cdi = (border&3)<<6 | (polarity&3)<<4 | cdi&0x0F
	return d.conn.SendCommand(il91874CmdCDI, []byte{d.cdi})
}

// SetTemperatureSensor selects the TSE source: internal (default) or external
// LM75 sensor, offset -7..+7 degrees Celsius (sign + magnitude). TSE is only
// active after PON, so the value is stored and sent right after PON inside
// Show() and ShowRegion().
func (d *IL91874Full) SetTemperatureSensor(external bool, offset int8) error {
	if offset > 7 {
		offset = 7
	}
	if offset < -7 {
		offset = -7
	}
	v := il91874Abs(int(offset))
	if offset < 0 {
		v |= 0x08
	}
	if external {
		v |= 0x80
	}
	d.tse = v
	return nil
}

// WriteLUT loads one user waveform table and selects register LUTs
// (PSR.REG = 1). LUTC is 44 bytes, the other tables 42 (each checked);
// untested: the datasheet gives no example waveform. table: 0 = VCOM, 1 = W-W, 2 = B-W
// (R), 3 = W-B (W), 4 = B-B (B); a larger value or a wrong length returns ErrIL91874InvalidTable.
func (d *IL91874Full) WriteLUT(table uint8, data []byte) error {
	if table > 4 || len(data) != map[bool]int{true: 44, false: 42}[table == 0] {
		return ErrIL91874InvalidTable
	}
	if err := d.conn.SendCommand(il91874CmdLUTC+table, data); err != nil {
		return err
	}
	d.psr |= 0x20
	return d.writePSR()
}

// SendCommand sends a raw command and parameters (escape hatch).
func (d *IL91874Full) SendCommand(command uint8, data []byte) error {
	return d.conn.SendCommand(command, data)
}

func (d *IL91874Full) read(cmd uint8, n int) ([]byte, error) {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return nil, err
	}
	return d.conn.ReadData(n)
}

// ReadStatus reads FLG: bit 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF,
// 0 BUSY_N.
func (d *IL91874Full) ReadStatus() (uint8, error) {
	b, err := d.read(il91874CmdFLG, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadTemperature reads the internal temperature sensor (TSC) in signed
// degrees Celsius. The booster must be on, so the driver powers on around the
// read when it is off.
func (d *IL91874Full) ReadTemperature() (int, error) {
	wasOn := d.powered
	if !wasOn {
		if err := d.conn.SendCommand(il91874CmdPON, nil); err != nil {
			return 0, err
		}
		d.powered = true
		if err := d.waitReady(); err != nil {
			return 0, err
		}
	}
	b, err := d.read(il91874CmdTSC, 2)
	if !wasOn {
		if perr := d.powerOff(); perr != nil && err == nil {
			err = perr
		}
	}
	if err != nil {
		return 0, err
	}
	return int(int8(b[0])), nil
}

// ReadRevision reads REV: LUT_REV (one byte).
func (d *IL91874Full) ReadRevision() (uint8, error) {
	b, err := d.read(il91874CmdREV, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadVcom reads the measured VCOM (VV) in volts: -0.10 V - 0.05 V x VV[5:0].
func (d *IL91874Full) ReadVcom() (float64, error) {
	b, err := d.read(il91874CmdVV, 1)
	if err != nil {
		return 0, err
	}
	return -0.10 - 0.05*float64(b[0]&0x3F), nil
}

// ReadLowPower reads low-power detection (LPD); true when the
// supply is low.
func (d *IL91874Full) ReadLowPower() (bool, error) {
	b, err := d.read(il91874CmdLPD, 1)
	if err != nil {
		return false, err
	}
	return b[0]&1 == 0, nil
}

// ReadOTP reads length OTP bytes from address 0 (ROTP; the dummy byte is dropped).
func (d *IL91874Full) ReadOTP(length int) ([]byte, error) {
	if err := d.conn.SendCommand(il91874CmdROTP, nil); err != nil {
		return nil, err
	}
	if _, err := d.conn.ReadData(1); err != nil {
		return nil, err
	}
	return d.conn.ReadData(length)
}
