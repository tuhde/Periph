package display

import (
	"errors"
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// UC8179 colours.
const (
	UC8179Black uint8 = 0
	UC8179White uint8 = 1
	UC8179Red   uint8 = 2
)

// UC8179 pixel modes (PSR.KW/R).
const (
	UC8179ModeKWR uint8 = 0
	UC8179ModeKW  uint8 = 1
)

// UC8179 maximum panel size.
const (
	UC8179MaxWidth  = 800
	UC8179MaxHeight = 600
)

const (
	uc8179CmdPSR   uint8 = 0x00
	uc8179CmdPWR   uint8 = 0x01
	uc8179CmdPOF   uint8 = 0x02
	uc8179CmdPON   uint8 = 0x04
	uc8179CmdBTST  uint8 = 0x06
	uc8179CmdDSLP  uint8 = 0x07
	uc8179CmdDTM1  uint8 = 0x10
	uc8179CmdDRF   uint8 = 0x12
	uc8179CmdDTM2  uint8 = 0x13
	uc8179CmdAUTO  uint8 = 0x17
	uc8179CmdLUTC  uint8 = 0x20
	uc8179CmdLUTWW uint8 = 0x21
	uc8179CmdLUTKW uint8 = 0x22
	uc8179CmdLUTWK uint8 = 0x23
	uc8179CmdLUTKK uint8 = 0x24
	uc8179CmdLUTBD uint8 = 0x25
	uc8179CmdPLL   uint8 = 0x30
	uc8179CmdTSC   uint8 = 0x40
	uc8179CmdTSE   uint8 = 0x41
	uc8179CmdCDI   uint8 = 0x50
	uc8179CmdLPD   uint8 = 0x51
	uc8179CmdTRES  uint8 = 0x61
	uc8179CmdREV   uint8 = 0x70
	uc8179CmdFLG   uint8 = 0x71
	uc8179CmdVV    uint8 = 0x81
	uc8179CmdVDCS  uint8 = 0x82
	uc8179CmdPTL   uint8 = 0x90
	uc8179CmdPTIN  uint8 = 0x91
	uc8179CmdPTOUT uint8 = 0x92
	uc8179CmdROTP  uint8 = 0xA2
)

// ErrUC8179BusyTimeout is returned when BUSY_N does not go high within the timeout.
var ErrUC8179BusyTimeout = errors.New("uc8179: BUSY_N did not go high within the timeout")

// ErrUC8179InvalidWindow is returned by ShowRegion for an empty or off-panel window.
var ErrUC8179InvalidWindow = errors.New("uc8179: window is empty or outside the panel")

// uc8179FRSHz is the frame rate in Hz for PLL FRS codes 0..15 (UC8179 datasheet).
var uc8179FRSHz = [16]int{5, 10, 15, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 130, 150, 200}

func uc8179Code(value, base, step float64, maxCode int) uint8 {
	c := int((value-base)/step + 0.5)
	if c < 0 {
		c = 0
	}
	if c > maxCode {
		c = maxCode
	}
	return uint8(c)
}

// UC8179Minimal drives a UC8179 black/white/red e-paper controller
// (up to 800 x 600; candidate modules: Waveshare 7.5inch e-Paper V2 / (B) V2
// and 5.83inch e-Paper V2, unverified).
//
// The driver keeps the picture in framebuffers and sends it on Show(). Every
// update is the datasheet sequence DTM1 + DTM2 -> PON -> DRF -> POF, waiting
// on BUSY_N (active low) after each power/refresh step; Show blocks for the
// whole refresh (no stated duration; not yet measured on
// an 800 x 600 panel).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY_N (see specs/transport_display.md).
//
// Pixel polarity: the framebuffer mapping (B/W bit 1 = white, red bit 1 =
// red) holds for CDI.DDX = 01, which the driver writes explicitly at
// initialisation instead of relying on the OTP default.
type UC8179Minimal struct {
	conn     connection.DisplayConn
	width    int
	height   int
	rowBytes int
	size     int
	timeout  time.Duration
	bw       []byte
	red      []byte // nil until the first red pixel
	psr      uint8
	asleep   bool
}

// NewUC8179Minimal runs the initialisation sequence: hardware reset, wait for
// BUSY_N, PSR 0x0F (KWR, LUT from OTP, scan up, shift right, booster on),
// TRES, and CDI 0x31 0x07. The panel picture is
// left unchanged until Show().
//
// width is a multiple of 8 in 8..800, height in 1..600; busyTimeout limits
// every BUSY_N wait (<= 0 waits forever; 60 s is a good default, the
// refresh has no stated duration).
func NewUC8179Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*UC8179Minimal, error) {
	if width < 8 || width > UC8179MaxWidth || width%8 != 0 {
		return nil, fmt.Errorf("uc8179: width %d must be a multiple of 8 in 8..%d", width, UC8179MaxWidth)
	}
	if height < 1 || height > UC8179MaxHeight {
		return nil, fmt.Errorf("uc8179: height %d must be in 1..%d", height, UC8179MaxHeight)
	}
	d := &UC8179Minimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: width / 8,
		size:     width / 8 * height,
		timeout:  busyTimeout,
		psr:      0x0F,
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
func (d *UC8179Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *UC8179Minimal) Height() int { return d.height }

// Clear fills the framebuffers with one colour (UC8179White, UC8179Black or
// UC8179Red). The panel is unchanged until Show().
func (d *UC8179Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == UC8179White {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if color == UC8179Red {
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
// The red plane is allocated on the first UC8179Red pixel.
func (d *UC8179Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == UC8179White {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if color == UC8179Red {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		d.red[index] |= mask
	} else if d.red != nil {
		d.red[index] &^= mask
	}
}

// Show writes both planes to the controller and runs a full display update:
// DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A sleeping
// controller is woken (hardware reset + initialisation) first. It returns
// ErrUC8179BusyTimeout when a BUSY_N wait exceeds the timeout.
func (d *UC8179Minimal) Show() error {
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

// Sleep puts the controller into deep sleep (DSLP with check code 0xA5). Only
// a hardware reset restores communication; Show() and Wake() do that. The
// panel keeps its image.
func (d *UC8179Minimal) Sleep() error {
	if err := d.conn.SendCommand(uc8179CmdDSLP, []byte{0xA5}); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *UC8179Minimal) waitReady() error {
	ok, err := d.conn.WaitBusy(false, d.timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrUC8179BusyTimeout
	}
	return nil
}

func (d *UC8179Minimal) initSequence() error {
	if err := d.conn.Reset(); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(uc8179CmdPSR, []byte{d.psr}); err != nil {
		return err
	}
	tres := []byte{
		byte((d.width >> 8) & 3), byte(d.width & 0xF8),
		byte((d.height >> 8) & 3), byte(d.height & 0xFF),
	}
	if err := d.conn.SendCommand(uc8179CmdTRES, tres); err != nil {
		return err
	}
	// BDV = 11, DDX = 01, interval 10 hsync: the framebuffer polarity holds
	return d.conn.SendCommand(uc8179CmdCDI, []byte{0x31, 0x07})
}

func (d *UC8179Minimal) wake() error {
	d.asleep = false
	return d.initSequence()
}

func (d *UC8179Minimal) sendZeros(total int) error {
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

func (d *UC8179Minimal) sendPlane(cmd uint8, plane []byte) error {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return err
	}
	if plane == nil {
		return d.sendZeros(d.size)
	}
	return d.conn.SendData(plane)
}

func (d *UC8179Minimal) writePlanes() error {
	if err := d.sendPlane(uc8179CmdDTM1, d.bw); err != nil {
		return err
	}
	return d.sendPlane(uc8179CmdDTM2, d.red)
}

func (d *UC8179Minimal) powerCycleRefresh() error {
	for _, cmd := range []uint8{uc8179CmdPON, uc8179CmdDRF, uc8179CmdPOF} {
		if err := d.conn.SendCommand(cmd, nil); err != nil {
			return err
		}
		if err := d.waitReady(); err != nil {
			return err
		}
	}
	return nil
}

// UC8179Full extends UC8179Minimal with drawing helpers, partial-window
// updates, the auto sequence, pixel mode / scan direction, power and VCOM
// settings, frame rate, user LUTs and the read commands (status, temperature,
// revision, VCOM, low power, OTP).
//
// Register layouts follow the UC8179c datasheet; see specs/display/uc8179.md. The Read*
// methods need a half-duplex wire mode; with a simplex connection they
// return connection.ErrReadUnavailable.
type UC8179Full struct {
	*UC8179Minimal
}

// NewUC8179Full is NewUC8179Minimal returning the full interface.
func NewUC8179Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*UC8179Full, error) {
	m, err := NewUC8179Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &UC8179Full{UC8179Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (UC8179Black when out of range).
func (d *UC8179Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return UC8179Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.red[index]&mask != 0 {
		return UC8179Red
	}
	if d.bw[index]&mask != 0 {
		return UC8179White
	}
	return UC8179Black
}

func uc8179Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *UC8179Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := uc8179Abs(x1 - x0)
	dy := -uc8179Abs(y1 - y0)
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
func (d *UC8179Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *UC8179Full) Blit(x, y int, data []byte, w, h int, color uint8) {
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
// It returns ErrUC8179InvalidWindow for an empty or off-panel window.
func (d *UC8179Full) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrUC8179InvalidWindow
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
		return ErrUC8179InvalidWindow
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
	if err := d.conn.SendCommand(uc8179CmdPTIN, nil); err != nil {
		return err
	}
	ptl := []byte{
		byte((x0 >> 8) & 3), byte(x0 & 0xF8),
		byte((x1 >> 8) & 3), byte((x1 & 0xF8) | 0x07),
		byte((y0 >> 8) & 3), byte(y0 & 0xFF),
		byte((y1 >> 8) & 3), byte(y1 & 0xFF),
		0x00, // PT_SCAN = 0: scan only inside the window
	}
	if err := d.conn.SendCommand(uc8179CmdPTL, ptl); err != nil {
		return err
	}
	winBytes := (x1 - x0 + 1) / 8
	planes := []struct {
		cmd   uint8
		plane []byte
	}{{uc8179CmdDTM1, d.bw}, {uc8179CmdDTM2, d.red}}
	for _, p := range planes {
		if err := d.conn.SendCommand(p.cmd, nil); err != nil {
			return err
		}
		for row := y0; row <= y1; row++ {
			var err error
			if p.plane == nil {
				err = d.sendZeros(winBytes)
			} else {
				start := row*d.rowBytes + (x0 >> 3)
				err = d.conn.SendData(p.plane[start : start+winBytes])
			}
			if err != nil {
				return err
			}
		}
	}
	refreshErr := d.powerCycleRefresh()
	if err := d.conn.SendCommand(uc8179CmdPTOUT, nil); err != nil && refreshErr == nil {
		return err
	}
	return refreshErr
}

// RefreshAuto writes the planes, then runs the AUTO sequence (0xA5, or 0xA7
// with deepSleep, which also enters deep sleep) instead of PON/DRF/POF.
//
// Unverified on this chip: on the sibling UC8276C, AUTO starts no refresh
// (the call returns after the plane transfer and the panel keeps its
// picture). Use Show() unless your panel is known to accept it.
func (d *UC8179Full) RefreshAuto(deepSleep bool) error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.writePlanes(); err != nil {
		return err
	}
	code := byte(0xA5)
	if deepSleep {
		code = 0xA7
	}
	if err := d.conn.SendCommand(uc8179CmdAUTO, []byte{code}); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	if deepSleep {
		d.asleep = true
	}
	return nil
}

// Wake runs a hardware reset and the initialisation sequence (exit from deep
// sleep). The framebuffers are kept.
func (d *UC8179Full) Wake() error { return d.wake() }

// WaitBusy waits for BUSY_N to go high; the second result is false on
// timeout. timeout <= 0 waits forever.
func (d *UC8179Full) WaitBusy(timeout time.Duration) (bool, error) {
	return d.conn.WaitBusy(false, timeout)
}

func (d *UC8179Full) writePSR() error {
	return d.conn.SendCommand(uc8179CmdPSR, []byte{d.psr})
}

// SetMode selects the pixel mode: UC8179ModeKWR (black/white/red, default)
// or UC8179ModeKW (black/white with NEW/OLD; needs KW LUTs in OTP).
func (d *UC8179Full) SetMode(mode uint8) error {
	if mode == UC8179ModeKW {
		d.psr |= 0x10
	} else {
		d.psr &^= 0x10
	}
	return d.writePSR()
}

// SetFlip mirrors the picture: horizontal clears SHL, vertical clears UD. The
// framebuffer is unchanged.
func (d *UC8179Full) SetFlip(horizontal, vertical bool) error {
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
// vdh, vdl (magnitude) and vdhr are 2.4..15.0 V in 0.2 V steps; vgh is 9..12
// or 17..20 V (VGL = -VGH).
func (d *UC8179Full) SetPower(vdh, vdl, vdhr, vgh float64) error {
	if vdl < 0 {
		vdl = -vdl
	}
	var lv int
	if vgh < 14.0 {
		lv = int(vgh - 9.0 + 0.5)
		if lv < 0 {
			lv = 0
		}
		if lv > 3 {
			lv = 3
		}
	} else {
		lv = int(vgh - 17.0 + 0.5)
		if lv < 0 {
			lv = 0
		}
		if lv > 3 {
			lv = 3
		}
		lv += 4
	}
	return d.conn.SendCommand(uc8179CmdPWR, []byte{
		0x07,            // VSR_EN | VS_EN | VG_EN
		0x10 | byte(lv), // VCOM_SLEW (fixed 1), VG_LVL[2:0]
		uc8179Code(vdh, 2.4, 0.2, 0x3F),
		uc8179Code(vdl, 2.4, 0.2, 0x3F),
		uc8179Code(vdhr, 2.4, 0.2, 0x3F),
	})
}

// SetVcomDc writes VDCS: -0.10 .. -3.30 V in 0.05 V steps.
func (d *UC8179Full) SetVcomDc(volts float64) error {
	return d.conn.SendCommand(uc8179CmdVDCS, []byte{uc8179Code(-0.10-volts, 0.0, 0.05, 0x40)})
}

// SetFrameRate writes PLL (FRS) with the nearest rate of the 16-entry table (5..200 Hz).
func (d *UC8179Full) SetFrameRate(hz int) error {
	best := byte(0)
	bestDiff := 1 << 30
	for code := 0; code < 16; code++ {
		diff := uc8179Abs(uc8179FRSHz[code] - hz)
		if diff < bestDiff {
			bestDiff = diff
			best = byte(code)
		}
	}
	return d.conn.SendCommand(uc8179CmdPLL, []byte{best})
}

// SetSoftStart writes BTST (booster soft start phases A, B, C1, C2).
func (d *UC8179Full) SetSoftStart(a, b, c1, c2 uint8) error {
	return d.conn.SendCommand(uc8179CmdBTST, []byte{a, b, c1, c2})
}

// SetInterval writes CDI (two parameter bytes; BDZ and N2OCP stay 0): interval
// code cdi 0..15 (0b0111 default), border BDV 0..3 and data polarity DDX 0..3.
// The framebuffer mapping assumes polarity 1; changing it is the caller's
// responsibility.
func (d *UC8179Full) SetInterval(cdi, border, polarity uint8) error {
	return d.conn.SendCommand(uc8179CmdCDI, []byte{(border&3)<<4 | polarity&3, cdi & 0x0F})
}

// SetTemperatureSensor writes TSE: internal (default) or external LM75 sensor,
// offset -8..+7 degrees Celsius.
func (d *UC8179Full) SetTemperatureSensor(external bool, offset int8) error {
	v := byte(offset) & 0x0F
	if external {
		v |= 0x80
	}
	return d.conn.SendCommand(uc8179CmdTSE, []byte{v})
}

// WriteLUT loads user waveform tables and selects them (PSR.REG = 1).
// Lengths: lutC 61, lutWW 43, lutKW 61, lutWK 61, lutKK 61, lutBD 43 bytes.
// KWR uses lutC, lutKW (red), lutWK (white) and lutKK (black). Any table may
// be nil to leave it alone.
func (d *UC8179Full) WriteLUT(lutC, lutWW, lutKW, lutWK, lutKK, lutBD []byte) error {
	tables := []struct {
		cmd   uint8
		table []byte
	}{{uc8179CmdLUTC, lutC}, {uc8179CmdLUTWW, lutWW}, {uc8179CmdLUTKW, lutKW},
		{uc8179CmdLUTWK, lutWK}, {uc8179CmdLUTKK, lutKK}, {uc8179CmdLUTBD, lutBD}}
	for _, t := range tables {
		if t.table == nil {
			continue
		}
		if err := d.conn.SendCommand(t.cmd, t.table); err != nil {
			return err
		}
	}
	d.psr |= 0x20
	return d.writePSR()
}

// SendCommand sends a raw command and parameters (escape hatch).
func (d *UC8179Full) SendCommand(command uint8, data []byte) error {
	return d.conn.SendCommand(command, data)
}

func (d *UC8179Full) read(cmd uint8, n int) ([]byte, error) {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return nil, err
	}
	return d.conn.ReadData(n)
}

// ReadStatus reads FLG: bit 6 PTL_FLAG, 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag,
// 2 PON, 1 POF, 0 BUSY_N.
func (d *UC8179Full) ReadStatus() (uint8, error) {
	b, err := d.read(uc8179CmdFLG, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadTemperature reads the internal temperature sensor (TSC) in signed
// degrees Celsius.
func (d *UC8179Full) ReadTemperature() (int, error) {
	b, err := d.read(uc8179CmdTSC, 2)
	if err != nil {
		return 0, err
	}
	return int(int8(b[0])), nil
}

// ReadRevision reads REV (7 bytes): PROD_REV[23:0], LUT_REV[23:0] and CHIP_REV.
func (d *UC8179Full) ReadRevision() (prodRev, lutRev uint32, chipRev uint8, err error) {
	b, e := d.read(uc8179CmdREV, 7)
	if e != nil {
		return 0, 0, 0, e
	}
	prodRev = uint32(b[0])<<16 | uint32(b[1])<<8 | uint32(b[2])
	lutRev = uint32(b[3])<<16 | uint32(b[4])<<8 | uint32(b[5])
	return prodRev, lutRev, b[6], nil
}

// ReadVcom reads the measured VCOM (VV) in volts: -0.10 V - 0.05 V x VV[6:0].
func (d *UC8179Full) ReadVcom() (float64, error) {
	b, err := d.read(uc8179CmdVV, 1)
	if err != nil {
		return 0, err
	}
	return -0.10 - 0.05*float64(b[0]&0x7F), nil
}

// ReadLowPower reads low-power detection (LPD); true when the
// supply is low.
func (d *UC8179Full) ReadLowPower() (bool, error) {
	b, err := d.read(uc8179CmdLPD, 1)
	if err != nil {
		return false, err
	}
	return b[0]&1 == 0, nil
}

// ReadOTP reads length OTP bytes from address 0 (ROTP; the dummy byte is dropped).
func (d *UC8179Full) ReadOTP(length int) ([]byte, error) {
	if err := d.conn.SendCommand(uc8179CmdROTP, nil); err != nil {
		return nil, err
	}
	if _, err := d.conn.ReadData(1); err != nil {
		return nil, err
	}
	return d.conn.ReadData(length)
}
