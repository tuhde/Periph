package display

import (
	"errors"
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// IL0398 colours.
const (
	IL0398Black uint8 = 0
	IL0398White uint8 = 1
	IL0398Red   uint8 = 2
)

// IL0398 pixel modes (PSR.BWR): black/white (default) and black/white/red.
const (
	IL0398ModeKW  uint8 = 0
	IL0398ModeKWR uint8 = 1
)

// IL0398 maximum panel size.
const (
	IL0398MaxWidth  = 400
	IL0398MaxHeight = 300
)

const (
	il0398CmdPSR   uint8 = 0x00
	il0398CmdPWR   uint8 = 0x01
	il0398CmdPOF   uint8 = 0x02
	il0398CmdPON   uint8 = 0x04
	il0398CmdBTST  uint8 = 0x06
	il0398CmdDSLP  uint8 = 0x07
	il0398CmdDTM1  uint8 = 0x10
	il0398CmdDRF   uint8 = 0x12
	il0398CmdDTM2  uint8 = 0x13
	il0398CmdLUTC  uint8 = 0x20
	il0398CmdPLL   uint8 = 0x30
	il0398CmdTSC   uint8 = 0x40
	il0398CmdTSE   uint8 = 0x41
	il0398CmdCDI   uint8 = 0x50
	il0398CmdLPD   uint8 = 0x51
	il0398CmdTRES  uint8 = 0x61
	il0398CmdREV   uint8 = 0x70
	il0398CmdFLG   uint8 = 0x71
	il0398CmdVV    uint8 = 0x81
	il0398CmdVDCS  uint8 = 0x82
	il0398CmdPTL   uint8 = 0x90
	il0398CmdPTIN  uint8 = 0x91
	il0398CmdPTOUT uint8 = 0x92
	il0398CmdROTP  uint8 = 0xA2
)

// ErrIL0398BusyTimeout is returned when BUSY_N does not go high within the timeout.
var ErrIL0398BusyTimeout = errors.New("il0398: BUSY_N did not go high within the timeout")

// ErrIL0398InvalidTable is returned by WriteLUT for a table above 4.
var ErrIL0398InvalidTable = errors.New("il0398: LUT table must be 0..4")

// ErrIL0398InvalidWindow is returned by ShowRegion for an empty or off-panel window.
var ErrIL0398InvalidWindow = errors.New("il0398: window is empty or outside the panel")

// il0398PLLHz is the frame rate in Hz for PLL M (rows, 1..7) and N (columns, 1..7).
var il0398PLLHz = [7][7]int{
	{29, 14, 10, 7, 6, 5, 4},
	{57, 29, 19, 14, 11, 10, 8},
	{86, 43, 29, 21, 17, 14, 12},
	{114, 57, 38, 29, 23, 19, 16},
	{150, 72, 48, 36, 29, 24, 20},
	{171, 86, 57, 43, 34, 29, 24},
	{200, 100, 67, 50, 40, 33, 29},
}

func il0398Code(value, base, step float64, maxCode int) uint8 {
	c := int((value-base)/step + 0.5)
	if c < 0 {
		c = 0
	}
	if c > maxCode {
		c = maxCode
	}
	return uint8(c)
}

// IL0398Minimal drives an IL0398 black/white e-paper controller (up to
// 400 x 300; candidate module: Waveshare 4.2inch e-Paper V1, unverified). The
// datasheet is titled IL0389; the silicon matches the UC8176.
//
// The driver keeps the picture in a framebuffer and sends it on Show(). Every
// update is the datasheet sequence DTM1 + DTM2 -> PON -> DRF -> POF, waiting
// on BUSY_N (active low) after each power/refresh step; Show blocks for the
// whole refresh (no stated duration; not yet measured on a 400 x 300 panel).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY_N (see specs/transport_display.md).
//
// Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
// bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
// differ, so the driver sends OLD = NOT NEW and every pixel is driven to its
// final state. PSR and CDI are written explicitly at initialisation.
type IL0398Minimal struct {
	conn     connection.DisplayConn
	width    int
	height   int
	rowBytes int
	size     int
	timeout  time.Duration
	bw       []byte
	red      []byte // allocated by SetMode(IL0398ModeKWR)
	mode     uint8
	psr      uint8
	cdi      uint8
	powered  bool
	asleep   bool
}

// NewIL0398Minimal runs the initialisation sequence: hardware reset, wait for
// BUSY_N, PSR 0x1F (B/W, LUT from OTP, scan up, shift right, booster on),
// TRES, and CDI 0x97 (VBD = 10, DDX = 01). The panel picture is left unchanged
// until Show().
//
// width is a multiple of 8 in 8..400, height in 1..300; busyTimeout limits
// every BUSY_N wait (<= 0 waits forever; 30 s is a good default, the
// refresh has no stated duration).
func NewIL0398Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL0398Minimal, error) {
	if width < 8 || width > IL0398MaxWidth || width%8 != 0 {
		return nil, fmt.Errorf("il0398: width %d must be a multiple of 8 in 8..%d", width, IL0398MaxWidth)
	}
	if height < 1 || height > IL0398MaxHeight {
		return nil, fmt.Errorf("il0398: height %d must be in 1..%d", height, IL0398MaxHeight)
	}
	d := &IL0398Minimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: width / 8,
		size:     width / 8 * height,
		timeout:  busyTimeout,
		psr:      0x1F,
		cdi:      0x97,
		mode:     IL0398ModeKW,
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
func (d *IL0398Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *IL0398Minimal) Height() int { return d.height }

// Clear fills the framebuffer with one colour (IL0398White or IL0398Black;
// IL0398Red in IL0398ModeKWR, black in IL0398ModeKW). The panel is unchanged
// until Show().
func (d *IL0398Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == IL0398White {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if d.red != nil {
		r := byte(0)
		if color == IL0398Red && d.mode == IL0398ModeKWR {
			r = 0xFF
		}
		for i := range d.red {
			d.red[i] = r
		}
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
// IL0398Red is drawn as black in IL0398ModeKW.
func (d *IL0398Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == IL0398White {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if d.red != nil {
		if color == IL0398Red && d.mode == IL0398ModeKWR {
			d.red[index] |= mask
		} else {
			d.red[index] &^= mask
		}
	}
}

// Show writes both planes to the controller and runs a full display update:
// DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A sleeping
// controller is woken (hardware reset + initialisation) first. It returns
// ErrIL0398BusyTimeout when a BUSY_N wait exceeds the timeout.
func (d *IL0398Minimal) Show() error {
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
func (d *IL0398Minimal) Sleep() error {
	if d.powered {
		if err := d.conn.SendCommand(il0398CmdPOF, nil); err != nil {
			return err
		}
		d.powered = false
		if err := d.waitReady(); err != nil {
			return err
		}
	}
	if err := d.conn.SendCommand(il0398CmdDSLP, []byte{0xA5}); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *IL0398Minimal) waitReady() error {
	ok, err := d.conn.WaitBusy(false, d.timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrIL0398BusyTimeout
	}
	return nil
}

func (d *IL0398Minimal) initSequence() error {
	d.powered = false
	if err := d.conn.Reset(); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0398CmdPSR, []byte{d.psr}); err != nil {
		return err
	}
	tres := []byte{
		byte((d.width >> 8) & 1), byte(d.width & 0xF8),
		byte((d.height >> 8) & 1), byte(d.height & 0xFF),
	}
	if err := d.conn.SendCommand(il0398CmdTRES, tres); err != nil {
		return err
	}
	// KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7)
	return d.conn.SendCommand(il0398CmdCDI, []byte{d.cdi})
}

func (d *IL0398Minimal) wake() error {
	d.asleep = false
	return d.initSequence()
}

func (d *IL0398Minimal) sendZeros(total int) error {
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

func (d *IL0398Minimal) sendPlane(cmd uint8, plane []byte) error {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return err
	}
	if plane == nil {
		return d.sendZeros(d.size)
	}
	return d.conn.SendData(plane)
}

func (d *IL0398Minimal) sendInverted(plane []byte) error {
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

func (d *IL0398Minimal) writePlanes() error {
	if d.mode == IL0398ModeKW {
		if err := d.conn.SendCommand(il0398CmdDTM1, nil); err != nil {
			return err
		}
		if err := d.sendInverted(d.bw); err != nil { // OLD = NOT NEW
			return err
		}
		return d.sendPlane(il0398CmdDTM2, d.bw) // NEW
	}
	if err := d.sendPlane(il0398CmdDTM1, d.bw); err != nil {
		return err
	}
	return d.sendPlane(il0398CmdDTM2, d.red)
}

func (d *IL0398Minimal) powerCycleRefresh() error {
	for _, cmd := range []uint8{il0398CmdPON, il0398CmdDRF, il0398CmdPOF} {
		if err := d.conn.SendCommand(cmd, nil); err != nil {
			return err
		}
		d.powered = cmd == il0398CmdPON
		if err := d.waitReady(); err != nil {
			return err
		}
	}
	return nil
}

// IL0398Full extends IL0398Minimal with drawing helpers, partial-window
// updates, pixel mode / scan direction, power and VCOM
// settings, frame rate, user LUTs and the read commands (status, temperature,
// revision, VCOM, low power, OTP).
//
// Register layouts follow the IL0389 datasheet; see specs/display/il0398.md. The Read*
// methods need a half-duplex wire mode; with a simplex connection they
// return connection.ErrReadUnavailable.
type IL0398Full struct {
	*IL0398Minimal
}

// NewIL0398Full is NewIL0398Minimal returning the full interface.
func NewIL0398Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL0398Full, error) {
	m, err := NewIL0398Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &IL0398Full{IL0398Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (IL0398Red only in
// IL0398ModeKWR; IL0398Black when out of range).
func (d *IL0398Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return IL0398Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.mode == IL0398ModeKWR && d.red[index]&mask != 0 {
		return IL0398Red
	}
	if d.bw[index]&mask != 0 {
		return IL0398White
	}
	return IL0398Black
}

func il0398Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *IL0398Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := il0398Abs(x1 - x0)
	dy := -il0398Abs(y1 - y0)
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
func (d *IL0398Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *IL0398Full) Blit(x, y int, data []byte, w, h int, color uint8) {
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

// ShowRegion updates only a window: PTIN, PTL (window widened to whole 8-pixel
// columns), the window's bytes of both planes, PON, DRF, POF, PTOUT. It saves
// SPI time; the waveform is the OTP full waveform, so the panel still flashes.
// It returns ErrIL0398InvalidWindow for an empty or off-panel window.
func (d *IL0398Full) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrIL0398InvalidWindow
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
		return ErrIL0398InvalidWindow
	}
	x0 := x &^ 7
	x1 := (x + w - 1) | 7
	if x1 >= d.width {
		x1 = d.width - 1
	}
	y0 := y
	y1 := y + h - 1
	if y1 >= d.height {
		y1 = d.height - 1
	}
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.conn.SendCommand(il0398CmdPTIN, nil); err != nil {
		return err
	}
	ptl := []byte{
		byte((x0 >> 8) & 1), byte(x0 & 0xF8),
		byte((x1 >> 8) & 1), byte((x1 & 0xF8) | 0x07),
		byte((y0 >> 8) & 1), byte(y0 & 0xFF),
		byte((y1 >> 8) & 1), byte(y1 & 0xFF),
		0x00, // PT_SCAN = 0: scan only inside the window
	}
	if err := d.conn.SendCommand(il0398CmdPTL, ptl); err != nil {
		return err
	}
	winBytes := (x1 - x0 + 1) / 8
	for plane := 0; plane < 2; plane++ {
		cmd := il0398CmdDTM1
		if plane == 1 {
			cmd = il0398CmdDTM2
		}
		if err := d.conn.SendCommand(cmd, nil); err != nil {
			return err
		}
		// KW: DTM1 = OLD = NOT NEW, DTM2 = NEW (both from the B/W buffer);
		// KWR: DTM1 = B/W plane, DTM2 = red plane.
		src := d.bw
		if plane == 1 && d.mode == IL0398ModeKWR {
			src = d.red
		}
		invert := d.mode == IL0398ModeKW && plane == 0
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
	refreshErr := d.powerCycleRefresh()
	if err := d.conn.SendCommand(il0398CmdPTOUT, nil); err != nil && refreshErr == nil {
		return err
	}
	return refreshErr
}

// Wake runs a hardware reset and the initialisation sequence (exit from deep
// sleep). The framebuffers are kept.
func (d *IL0398Full) Wake() error { return d.wake() }

// WaitBusy waits for BUSY_N to go high; the second result is false on
// timeout. timeout <= 0 waits forever.
func (d *IL0398Full) WaitBusy(timeout time.Duration) (bool, error) {
	return d.conn.WaitBusy(false, timeout)
}

func (d *IL0398Full) writePSR() error {
	return d.conn.SendCommand(il0398CmdPSR, []byte{d.psr})
}

// SetMode selects the pixel mode (PSR.BWR and the matching CDI):
// IL0398ModeKW (black/white, default) or IL0398ModeKWR (black/white/red;
// allocates the red plane, needs KWR waveforms in OTP). The framebuffer is
// kept.
func (d *IL0398Full) SetMode(mode uint8) error {
	if mode == IL0398ModeKWR {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		d.mode = IL0398ModeKWR
		d.psr &^= 0x10
		d.cdi = 0xD7
	} else {
		d.mode = IL0398ModeKW
		d.psr |= 0x10
		d.cdi = 0x97
	}
	if err := d.writePSR(); err != nil {
		return err
	}
	return d.conn.SendCommand(il0398CmdCDI, []byte{d.cdi})
}

// SetFlip mirrors the picture: horizontal clears SHL, vertical clears UD. The
// framebuffer is unchanged.
func (d *IL0398Full) SetFlip(horizontal, vertical bool) error {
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
// vdh, vdl (magnitude) and vdhr are 2.4..11.0 V in 0.2 V steps; vgh is 16, 15,
// 14 or 13 V (VGL = -VGH).
func (d *IL0398Full) SetPower(vdh, vdl, vdhr, vgh float64) error {
	if vdl < 0 {
		vdl = -vdl
	}
	lv := int(16.0 - vgh + 0.5)
	if lv < 0 {
		lv = 0
	}
	if lv > 3 {
		lv = 3
	}
	return d.conn.SendCommand(il0398CmdPWR, []byte{
		0x03,     // VDS_EN | VDG_EN
		byte(lv), // VCOM_HV = 0, VGHL_LV[1:0]
		il0398Code(vdh, 2.4, 0.2, 0x2B),
		il0398Code(vdl, 2.4, 0.2, 0x2B),
		il0398Code(vdhr, 2.4, 0.2, 0x2B),
	})
}

// SetVcomDc writes VDCS: -0.10 .. -3.00 V in 0.05 V steps.
func (d *IL0398Full) SetVcomDc(volts float64) error {
	return d.conn.SendCommand(il0398CmdVDCS, []byte{il0398Code(-0.10-volts, 0.0, 0.05, 0x3A)})
}

// SetFrameRate writes PLL (M/N layout) with the nearest rate of the table (4..200 Hz).
func (d *IL0398Full) SetFrameRate(hz int) error {
	best := byte(0x3C) // M = 7, N = 4 (50 Hz)
	bestDiff := 1 << 30
	for m := 1; m <= 7; m++ {
		for n := 1; n <= 7; n++ {
			diff := il0398Abs(il0398PLLHz[m-1][n-1] - hz)
			if diff < bestDiff {
				bestDiff = diff
				best = byte(m<<3 | n)
			}
		}
	}
	return d.conn.SendCommand(il0398CmdPLL, []byte{best})
}

// SetSoftStart writes BTST (booster soft start phases A, B, C).
func (d *IL0398Full) SetSoftStart(a, b, c uint8) error {
	return d.conn.SendCommand(il0398CmdBTST, []byte{a, b, c})
}

// SetInterval writes CDI (one byte): interval code cdi 0..15 (0b0111 = 10
// hsync), border VBD 0..3 (2 in KW mode as at initialisation, 3 in KWR) and
// data polarity DDX 0..3. The framebuffer mapping assumes polarity 1;
// changing it is the caller's responsibility.
func (d *IL0398Full) SetInterval(cdi, border, polarity uint8) error {
	d.cdi = (border&3)<<6 | (polarity&3)<<4 | cdi&0x0F
	return d.conn.SendCommand(il0398CmdCDI, []byte{d.cdi})
}

// SetTemperatureSensor writes TSE: internal (default) or external LM75 sensor,
// offset -8..+7 degrees Celsius.
func (d *IL0398Full) SetTemperatureSensor(external bool, offset int8) error {
	v := byte(offset) & 0x0F
	if external {
		v |= 0x80
	}
	return d.conn.SendCommand(il0398CmdTSE, []byte{v})
}

// WriteLUT loads one user waveform table and selects register LUTs
// (PSR.REG = 1). The datasheet defines no format or length for these
// commands; sibling chips use 44 (VCOM) and 42 bytes per table. The bytes are
// sent as given (untested escape hatch). table: 0 = VCOM, 1 = W-W, 2 = B-W
// (R), 3 = W-B (W), 4 = B-B (B); a larger value returns ErrIL0398InvalidTable.
func (d *IL0398Full) WriteLUT(table uint8, data []byte) error {
	if table > 4 {
		return ErrIL0398InvalidTable
	}
	if err := d.conn.SendCommand(il0398CmdLUTC+table, data); err != nil {
		return err
	}
	d.psr |= 0x20
	return d.writePSR()
}

// SendCommand sends a raw command and parameters (escape hatch).
func (d *IL0398Full) SendCommand(command uint8, data []byte) error {
	return d.conn.SendCommand(command, data)
}

func (d *IL0398Full) read(cmd uint8, n int) ([]byte, error) {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return nil, err
	}
	return d.conn.ReadData(n)
}

// ReadStatus reads FLG: bit 6 PTL_FLAG, 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag,
// 2 PON, 1 POF, 0 BUSY_N.
func (d *IL0398Full) ReadStatus() (uint8, error) {
	b, err := d.read(il0398CmdFLG, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadTemperature reads the internal temperature sensor (TSC) in signed
// degrees Celsius.
func (d *IL0398Full) ReadTemperature() (int, error) {
	b, err := d.read(il0398CmdTSC, 2)
	if err != nil {
		return 0, err
	}
	return int(int8(b[0])), nil
}

// ReadRevision reads REV: LUT_REV (one byte).
func (d *IL0398Full) ReadRevision() (uint8, error) {
	b, err := d.read(il0398CmdREV, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadVcom reads the measured VCOM (VV) in volts: -0.10 V - 0.05 V x VV[5:0].
func (d *IL0398Full) ReadVcom() (float64, error) {
	b, err := d.read(il0398CmdVV, 1)
	if err != nil {
		return 0, err
	}
	return -0.10 - 0.05*float64(b[0]&0x3F), nil
}

// ReadLowPower reads low-power detection (LPD); true when the
// supply is low.
func (d *IL0398Full) ReadLowPower() (bool, error) {
	b, err := d.read(il0398CmdLPD, 1)
	if err != nil {
		return false, err
	}
	return b[0]&1 == 0, nil
}

// ReadOTP reads length OTP bytes from address 0 (ROTP; the dummy byte is dropped).
func (d *IL0398Full) ReadOTP(length int) ([]byte, error) {
	if err := d.conn.SendCommand(il0398CmdROTP, nil); err != nil {
		return nil, err
	}
	if _, err := d.conn.ReadData(1); err != nil {
		return nil, err
	}
	return d.conn.ReadData(length)
}
