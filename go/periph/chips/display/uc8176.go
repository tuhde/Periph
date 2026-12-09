package display

import (
	"errors"
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// UC8176 colours.
const (
	UC8176Black uint8 = 0
	UC8176White uint8 = 1
	UC8176Red   uint8 = 2
)

// UC8176 pixel modes (PSR.BWR): black/white (default) and black/white/red.
const (
	UC8176ModeKW  uint8 = 0
	UC8176ModeKWR uint8 = 1
)

// UC8176 maximum panel size.
const (
	UC8176MaxWidth  = 400
	UC8176MaxHeight = 300
)

const (
	uc8176CmdPSR   uint8 = 0x00
	uc8176CmdPWR   uint8 = 0x01
	uc8176CmdPOF   uint8 = 0x02
	uc8176CmdPON   uint8 = 0x04
	uc8176CmdBTST  uint8 = 0x06
	uc8176CmdDSLP  uint8 = 0x07
	uc8176CmdDTM1  uint8 = 0x10
	uc8176CmdDRF   uint8 = 0x12
	uc8176CmdDTM2  uint8 = 0x13
	uc8176CmdLUTC  uint8 = 0x20
	uc8176CmdPLL   uint8 = 0x30
	uc8176CmdTSC   uint8 = 0x40
	uc8176CmdTSE   uint8 = 0x41
	uc8176CmdCDI   uint8 = 0x50
	uc8176CmdLPD   uint8 = 0x51
	uc8176CmdTRES  uint8 = 0x61
	uc8176CmdREV   uint8 = 0x70
	uc8176CmdFLG   uint8 = 0x71
	uc8176CmdVV    uint8 = 0x81
	uc8176CmdVDCS  uint8 = 0x82
	uc8176CmdPTL   uint8 = 0x90
	uc8176CmdPTIN  uint8 = 0x91
	uc8176CmdPTOUT uint8 = 0x92
	uc8176CmdROTP  uint8 = 0xA2
)

// ErrUC8176BusyTimeout is returned when BUSY_N does not go high within the timeout.
var ErrUC8176BusyTimeout = errors.New("uc8176: BUSY_N did not go high within the timeout")

// ErrUC8176InvalidTable is returned by WriteLUT for a table above 4.
var ErrUC8176InvalidTable = errors.New("uc8176: LUT table must be 0..4")

// ErrUC8176InvalidWindow is returned by ShowRegion for an empty or off-panel window.
var ErrUC8176InvalidWindow = errors.New("uc8176: window is empty or outside the panel")

// uc8176PLLHz is the frame rate in Hz for PLL M (rows, 1..7) and N (columns, 1..7).
var uc8176PLLHz = [7][7]int{
	{29, 14, 10, 7, 6, 5, 4},
	{57, 29, 19, 14, 11, 10, 8},
	{86, 43, 29, 21, 17, 14, 12},
	{114, 57, 38, 29, 23, 19, 16},
	{150, 72, 48, 36, 29, 24, 20},
	{171, 86, 57, 43, 34, 29, 24},
	{200, 100, 67, 50, 40, 33, 29},
}

func uc8176Code(value, base, step float64, maxCode int) uint8 {
	c := int((value-base)/step + 0.5)
	if c < 0 {
		c = 0
	}
	if c > maxCode {
		c = maxCode
	}
	return uint8(c)
}

// UC8176Minimal drives an UC8176 black/white e-paper controller (up to
// 400 x 300; no confirmed Waveshare module; same silicon as the IL0398). The datasheet is UC8176c_A0.1.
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
type UC8176Minimal struct {
	conn     connection.DisplayConn
	width    int
	height   int
	rowBytes int
	size     int
	timeout  time.Duration
	bw       []byte
	red      []byte // allocated by SetMode(UC8176ModeKWR)
	mode     uint8
	psr      uint8
	cdi      uint8
	powered  bool
	asleep   bool
}

// NewUC8176Minimal runs the initialisation sequence: hardware reset, wait for
// BUSY_N, PSR 0x1F (B/W, LUT from OTP, scan up, shift right, booster on),
// TRES, and CDI 0x97 (VBD = 10, DDX = 01). The panel picture is left unchanged
// until Show().
//
// width is a multiple of 8 in 8..400, height in 1..300; busyTimeout limits
// every BUSY_N wait (<= 0 waits forever; 30 s is a good default, the
// refresh has no stated duration).
func NewUC8176Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*UC8176Minimal, error) {
	if width < 8 || width > UC8176MaxWidth || width%8 != 0 {
		return nil, fmt.Errorf("uc8176: width %d must be a multiple of 8 in 8..%d", width, UC8176MaxWidth)
	}
	if height < 1 || height > UC8176MaxHeight {
		return nil, fmt.Errorf("uc8176: height %d must be in 1..%d", height, UC8176MaxHeight)
	}
	d := &UC8176Minimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: width / 8,
		size:     width / 8 * height,
		timeout:  busyTimeout,
		psr:      0x1F,
		cdi:      0x97,
		mode:     UC8176ModeKW,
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
func (d *UC8176Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *UC8176Minimal) Height() int { return d.height }

// Clear fills the framebuffer with one colour (UC8176White or UC8176Black;
// UC8176Red in UC8176ModeKWR, black in UC8176ModeKW). The panel is unchanged
// until Show().
func (d *UC8176Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == UC8176White {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if d.red != nil {
		r := byte(0)
		if color == UC8176Red && d.mode == UC8176ModeKWR {
			r = 0xFF
		}
		for i := range d.red {
			d.red[i] = r
		}
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
// UC8176Red is drawn as black in UC8176ModeKW.
func (d *UC8176Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == UC8176White {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if d.red != nil {
		if color == UC8176Red && d.mode == UC8176ModeKWR {
			d.red[index] |= mask
		} else {
			d.red[index] &^= mask
		}
	}
}

// Show writes both planes to the controller and runs a full display update:
// DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A sleeping
// controller is woken (hardware reset + initialisation) first. It returns
// ErrUC8176BusyTimeout when a BUSY_N wait exceeds the timeout.
func (d *UC8176Minimal) Show() error {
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
func (d *UC8176Minimal) Sleep() error {
	if d.powered {
		if err := d.conn.SendCommand(uc8176CmdPOF, nil); err != nil {
			return err
		}
		d.powered = false
		if err := d.waitReady(); err != nil {
			return err
		}
	}
	if err := d.conn.SendCommand(uc8176CmdDSLP, []byte{0xA5}); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *UC8176Minimal) waitReady() error {
	ok, err := d.conn.WaitBusy(false, d.timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrUC8176BusyTimeout
	}
	return nil
}

func (d *UC8176Minimal) initSequence() error {
	d.powered = false
	if err := d.conn.Reset(); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(uc8176CmdPSR, []byte{d.psr}); err != nil {
		return err
	}
	tres := []byte{
		byte((d.width >> 8) & 1), byte(d.width & 0xF8),
		byte((d.height >> 8) & 1), byte(d.height & 0xFF),
	}
	if err := d.conn.SendCommand(uc8176CmdTRES, tres); err != nil {
		return err
	}
	// KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7)
	return d.conn.SendCommand(uc8176CmdCDI, []byte{d.cdi})
}

func (d *UC8176Minimal) wake() error {
	d.asleep = false
	return d.initSequence()
}

func (d *UC8176Minimal) sendZeros(total int) error {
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

func (d *UC8176Minimal) sendPlane(cmd uint8, plane []byte) error {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return err
	}
	if plane == nil {
		return d.sendZeros(d.size)
	}
	return d.conn.SendData(plane)
}

func (d *UC8176Minimal) sendInverted(plane []byte) error {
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

func (d *UC8176Minimal) writePlanes() error {
	if d.mode == UC8176ModeKW {
		if err := d.conn.SendCommand(uc8176CmdDTM1, nil); err != nil {
			return err
		}
		if err := d.sendInverted(d.bw); err != nil { // OLD = NOT NEW
			return err
		}
		return d.sendPlane(uc8176CmdDTM2, d.bw) // NEW
	}
	if err := d.sendPlane(uc8176CmdDTM1, d.bw); err != nil {
		return err
	}
	return d.sendPlane(uc8176CmdDTM2, d.red)
}

func (d *UC8176Minimal) powerCycleRefresh() error {
	for _, cmd := range []uint8{uc8176CmdPON, uc8176CmdDRF, uc8176CmdPOF} {
		if err := d.conn.SendCommand(cmd, nil); err != nil {
			return err
		}
		d.powered = cmd == uc8176CmdPON
		if err := d.waitReady(); err != nil {
			return err
		}
	}
	return nil
}

// UC8176Full extends UC8176Minimal with drawing helpers, partial-window
// updates, pixel mode / scan direction, power and VCOM
// settings, frame rate, user LUTs and the read commands (status, temperature,
// revision, VCOM, low power, OTP).
//
// Register layouts follow the UC8176 datasheet; see specs/display/uc8176.md. The Read*
// methods need a half-duplex wire mode; with a simplex connection they
// return connection.ErrReadUnavailable.
type UC8176Full struct {
	*UC8176Minimal
}

// NewUC8176Full is NewUC8176Minimal returning the full interface.
func NewUC8176Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*UC8176Full, error) {
	m, err := NewUC8176Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &UC8176Full{UC8176Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (UC8176Red only in
// UC8176ModeKWR; UC8176Black when out of range).
func (d *UC8176Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return UC8176Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.mode == UC8176ModeKWR && d.red[index]&mask != 0 {
		return UC8176Red
	}
	if d.bw[index]&mask != 0 {
		return UC8176White
	}
	return UC8176Black
}

func uc8176Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *UC8176Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := uc8176Abs(x1 - x0)
	dy := -uc8176Abs(y1 - y0)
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
func (d *UC8176Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *UC8176Full) Blit(x, y int, data []byte, w, h int, color uint8) {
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
// It returns ErrUC8176InvalidWindow for an empty or off-panel window.
func (d *UC8176Full) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrUC8176InvalidWindow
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
		return ErrUC8176InvalidWindow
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
	if err := d.conn.SendCommand(uc8176CmdPTIN, nil); err != nil {
		return err
	}
	ptl := []byte{
		byte((x0 >> 8) & 1), byte(x0 & 0xF8),
		byte((x1 >> 8) & 1), byte((x1 & 0xF8) | 0x07),
		byte((y0 >> 8) & 1), byte(y0 & 0xFF),
		byte((y1 >> 8) & 1), byte(y1 & 0xFF),
		0x00, // PT_SCAN = 0: scan only inside the window
	}
	if err := d.conn.SendCommand(uc8176CmdPTL, ptl); err != nil {
		return err
	}
	winBytes := (x1 - x0 + 1) / 8
	for plane := 0; plane < 2; plane++ {
		cmd := uc8176CmdDTM1
		if plane == 1 {
			cmd = uc8176CmdDTM2
		}
		if err := d.conn.SendCommand(cmd, nil); err != nil {
			return err
		}
		// KW: DTM1 = OLD = NOT NEW, DTM2 = NEW (both from the B/W buffer);
		// KWR: DTM1 = B/W plane, DTM2 = red plane.
		src := d.bw
		if plane == 1 && d.mode == UC8176ModeKWR {
			src = d.red
		}
		invert := d.mode == UC8176ModeKW && plane == 0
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
	if err := d.conn.SendCommand(uc8176CmdPTOUT, nil); err != nil && refreshErr == nil {
		return err
	}
	return refreshErr
}

// Wake runs a hardware reset and the initialisation sequence (exit from deep
// sleep). The framebuffers are kept.
func (d *UC8176Full) Wake() error { return d.wake() }

// WaitBusy waits for BUSY_N to go high; the second result is false on
// timeout. timeout <= 0 waits forever.
func (d *UC8176Full) WaitBusy(timeout time.Duration) (bool, error) {
	return d.conn.WaitBusy(false, timeout)
}

func (d *UC8176Full) writePSR() error {
	return d.conn.SendCommand(uc8176CmdPSR, []byte{d.psr})
}

// SetMode selects the pixel mode (PSR.BWR and the matching CDI):
// UC8176ModeKW (black/white, default) or UC8176ModeKWR (black/white/red;
// allocates the red plane, needs KWR waveforms in OTP). The framebuffer is
// kept.
func (d *UC8176Full) SetMode(mode uint8) error {
	if mode == UC8176ModeKWR {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		d.mode = UC8176ModeKWR
		d.psr &^= 0x10
		d.cdi = 0xD7
	} else {
		d.mode = UC8176ModeKW
		d.psr |= 0x10
		d.cdi = 0x97
	}
	if err := d.writePSR(); err != nil {
		return err
	}
	return d.conn.SendCommand(uc8176CmdCDI, []byte{d.cdi})
}

// SetFlip mirrors the picture: horizontal clears SHL, vertical clears UD. The
// framebuffer is unchanged.
func (d *UC8176Full) SetFlip(horizontal, vertical bool) error {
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
func (d *UC8176Full) SetPower(vdh, vdl, vdhr, vgh float64) error {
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
	return d.conn.SendCommand(uc8176CmdPWR, []byte{
		0x03,     // VDS_EN | VDG_EN
		byte(lv), // VCOM_HV = 0, VGHL_LV[1:0]
		uc8176Code(vdh, 2.4, 0.2, 0x2B),
		uc8176Code(vdl, 2.4, 0.2, 0x2B),
		uc8176Code(vdhr, 2.4, 0.2, 0x2B),
	})
}

// SetVcomDc writes VDCS: -0.10 .. -3.00 V in 0.05 V steps.
func (d *UC8176Full) SetVcomDc(volts float64) error {
	return d.conn.SendCommand(uc8176CmdVDCS, []byte{uc8176Code(-0.10-volts, 0.0, 0.05, 0x3A)})
}

// SetFrameRate writes PLL (M/N layout) with the nearest rate of the table (4..200 Hz).
func (d *UC8176Full) SetFrameRate(hz int) error {
	best := byte(0x3C) // M = 7, N = 4 (50 Hz)
	bestDiff := 1 << 30
	for m := 1; m <= 7; m++ {
		for n := 1; n <= 7; n++ {
			diff := uc8176Abs(uc8176PLLHz[m-1][n-1] - hz)
			if diff < bestDiff {
				bestDiff = diff
				best = byte(m<<3 | n)
			}
		}
	}
	return d.conn.SendCommand(uc8176CmdPLL, []byte{best})
}

// SetSoftStart writes BTST (booster soft start phases A, B, C).
func (d *UC8176Full) SetSoftStart(a, b, c uint8) error {
	return d.conn.SendCommand(uc8176CmdBTST, []byte{a, b, c})
}

// SetInterval writes CDI (one byte): interval code cdi 0..15 (0b0111 = 10
// hsync), border VBD 0..3 (2 in KW mode as at initialisation, 3 in KWR) and
// data polarity DDX 0..3. The framebuffer mapping assumes polarity 1;
// changing it is the caller's responsibility.
func (d *UC8176Full) SetInterval(cdi, border, polarity uint8) error {
	d.cdi = (border&3)<<6 | (polarity&3)<<4 | cdi&0x0F
	return d.conn.SendCommand(uc8176CmdCDI, []byte{d.cdi})
}

// SetTemperatureSensor writes TSE: internal (default) or external LM75 sensor,
// offset -8..+7 degrees Celsius.
func (d *UC8176Full) SetTemperatureSensor(external bool, offset int8) error {
	v := byte(offset) & 0x0F
	if external {
		v |= 0x80
	}
	return d.conn.SendCommand(uc8176CmdTSE, []byte{v})
}

// WriteLUT loads one user waveform table and selects register LUTs
// (PSR.REG = 1). The datasheet defines no format or length for these
// commands; sibling chips use 44 (VCOM) and 42 bytes per table. The bytes are
// sent as given (untested escape hatch). table: 0 = VCOM, 1 = W-W, 2 = B-W
// (R), 3 = W-B (W), 4 = B-B (B); a larger value returns ErrUC8176InvalidTable.
func (d *UC8176Full) WriteLUT(table uint8, data []byte) error {
	if table > 4 {
		return ErrUC8176InvalidTable
	}
	if err := d.conn.SendCommand(uc8176CmdLUTC+table, data); err != nil {
		return err
	}
	d.psr |= 0x20
	return d.writePSR()
}

// SendCommand sends a raw command and parameters (escape hatch).
func (d *UC8176Full) SendCommand(command uint8, data []byte) error {
	return d.conn.SendCommand(command, data)
}

func (d *UC8176Full) read(cmd uint8, n int) ([]byte, error) {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return nil, err
	}
	return d.conn.ReadData(n)
}

// ReadStatus reads FLG: bit 6 PTL_FLAG, 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag,
// 2 PON, 1 POF, 0 BUSY_N.
func (d *UC8176Full) ReadStatus() (uint8, error) {
	b, err := d.read(uc8176CmdFLG, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadTemperature reads the internal temperature sensor (TSC) in signed
// degrees Celsius.
func (d *UC8176Full) ReadTemperature() (int, error) {
	b, err := d.read(uc8176CmdTSC, 2)
	if err != nil {
		return 0, err
	}
	return int(int8(b[0])), nil
}

// ReadRevision reads REV: LUT_REV (one byte).
func (d *UC8176Full) ReadRevision() (uint8, error) {
	b, err := d.read(uc8176CmdREV, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadVcom reads the measured VCOM (VV) in volts: -0.10 V - 0.05 V x VV[5:0].
func (d *UC8176Full) ReadVcom() (float64, error) {
	b, err := d.read(uc8176CmdVV, 1)
	if err != nil {
		return 0, err
	}
	return -0.10 - 0.05*float64(b[0]&0x3F), nil
}

// ReadLowPower reads low-power detection (LPD); true when the
// supply is low.
func (d *UC8176Full) ReadLowPower() (bool, error) {
	b, err := d.read(uc8176CmdLPD, 1)
	if err != nil {
		return false, err
	}
	return b[0]&1 == 0, nil
}

// ReadOTP reads length OTP bytes from address 0 (ROTP; the dummy byte is dropped).
func (d *UC8176Full) ReadOTP(length int) ([]byte, error) {
	if err := d.conn.SendCommand(uc8176CmdROTP, nil); err != nil {
		return nil, err
	}
	if _, err := d.conn.ReadData(1); err != nil {
		return nil, err
	}
	return d.conn.ReadData(length)
}
