package display

import (
	"errors"
	"fmt"
	"math/bits"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1677 colours.
const (
	SSD1677Black uint8 = 0
	SSD1677White uint8 = 1
	SSD1677Red   uint8 = 2
)

// SSD1677 update modes.
const (
	SSD1677ModeColor uint8 = 0
	SSD1677ModeBW    uint8 = 1
)

// SSD1677 maximum panel size.
const (
	SSD1677MaxWidth  = 960
	SSD1677MaxHeight = 680
)

const (
	ssd1677CmdDriverOutput  uint8 = 0x01
	ssd1677CmdGateVoltage   uint8 = 0x03
	ssd1677CmdSourceVoltage uint8 = 0x04
	ssd1677CmdSoftStart     uint8 = 0x0C
	ssd1677CmdDeepSleep     uint8 = 0x10
	ssd1677CmdDataEntry     uint8 = 0x11
	ssd1677CmdSWReset       uint8 = 0x12
	ssd1677CmdTempSensor    uint8 = 0x18
	ssd1677CmdWriteTemp     uint8 = 0x1A
	ssd1677CmdActivate      uint8 = 0x20
	ssd1677CmdUpdateCtrl2   uint8 = 0x22
	ssd1677CmdRAMBW         uint8 = 0x24
	ssd1677CmdRAMRed        uint8 = 0x26
	ssd1677CmdVcom          uint8 = 0x2C
	ssd1677CmdLUT           uint8 = 0x32
	ssd1677CmdBorder        uint8 = 0x3C
	ssd1677CmdRAMX          uint8 = 0x44
	ssd1677CmdRAMY          uint8 = 0x45
	ssd1677CmdCounterX      uint8 = 0x4E
	ssd1677CmdCounterY      uint8 = 0x4F
)

// SSD1677 errors.
var (
	// ErrSSD1677BusyTimeout is returned when BUSY does not go low within the timeout.
	ErrSSD1677BusyTimeout = errors.New("ssd1677: BUSY did not go low within the timeout")
	// ErrSSD1677InvalidWindow is returned by ShowRegion for an empty or off-panel window.
	ErrSSD1677InvalidWindow = errors.New("ssd1677: window is empty or outside the panel")
	// ErrSSD1677InvalidVoltage is returned by SetSourceVoltage when VSH1 < VSH2.
	ErrSSD1677InvalidVoltage = errors.New("ssd1677: vsh1 must not be lower than vsh2")
	// ErrSSD1677InvalidLUT is returned by WriteLUT for a table that is not 105 or 110 bytes.
	ErrSSD1677InvalidLUT = errors.New("ssd1677: lut must be 105 or 110 bytes")
)

// SSD1677Minimal drives an SSD1677 black/white/red e-paper controller (up to
// 960 x 680 pixels).
//
// The driver keeps the picture in framebuffers and sends it on Show(), which
// writes both RAM planes and runs a full update (0x22 + 0x20) with the OTP
// waveform. Show blocks until BUSY is low again (several seconds, longer
// for three-colour panels).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY (see specs/transport_display.md). RES# and BUSY must be wired; BUSY is
// active high. Give the connection a reset pulse of at least 10 ms with
// SetResetTiming. Every command is sent with SendCommandHoldCS.
type SSD1677Minimal struct {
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

// NewSSD1677Minimal runs the initialisation sequence and leaves the panel
// picture unchanged until Show().
//
// width is a multiple of 8 in 8..960, height in 1..680 (800 x 480 is the usual size); busyTimeout limits every BUSY wait (<= 0 waits forever,
// 60 s is a good default).
func NewSSD1677Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1677Minimal, error) {
	if width < 8 || width > SSD1677MaxWidth || width%8 != 0 {
		return nil, fmt.Errorf("ssd1677: width %d must be a multiple of 8 in 8..%d", width, SSD1677MaxWidth)
	}
	if height < 1 || height > SSD1677MaxHeight {
		return nil, fmt.Errorf("ssd1677: height %d must be in 1..%d", height, SSD1677MaxHeight)
	}
	d := &SSD1677Minimal{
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
func (d *SSD1677Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *SSD1677Minimal) Height() int { return d.height }

// Clear fills the framebuffers with one colour (SSD1677White, SSD1677Black or
// SSD1677Red). The panel is unchanged until Show().
func (d *SSD1677Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == SSD1677White {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if color == SSD1677Red {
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
// The red plane is allocated on the first SSD1677Red pixel.
func (d *SSD1677Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == SSD1677White {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if color == SSD1677Red {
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
// first. It returns ErrSSD1677BusyTimeout when a BUSY wait times out.
func (d *SSD1677Minimal) Show() error {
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

// Sleep enters deep sleep (0x10 0x03; the controller RAM is lost). Only a hardware
// reset restores communication; Show() and Wake() do that. The panel keeps its
// image and the framebuffers are kept.
func (d *SSD1677Minimal) Sleep() error { return d.deepSleep() }

func (d *SSD1677Minimal) command(cmd uint8, data ...byte) error {
	return d.conn.SendCommandHoldCS(cmd, data)
}

func (d *SSD1677Minimal) waitReady(timeout time.Duration) error {
	ok, err := d.conn.WaitBusy(true, timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrSSD1677BusyTimeout
	}
	return nil
}

// ssd1677Run runs the steps in order and stops at the first error.
func ssd1677Run(steps ...func() error) error {
	for _, step := range steps {
		if err := step(); err != nil {
			return err
		}
	}
	return nil
}

func (d *SSD1677Minimal) initSequence() error {
	d.conn.Delay(10 * time.Millisecond)
	wait := func() error { return d.waitReady(d.timeout) }
	return ssd1677Run(
		d.conn.Reset,
		wait,
		func() error { return d.command(ssd1677CmdSWReset) },
		wait,
		func() error { d.conn.Delay(10 * time.Millisecond); return nil },
		d.writeDriverOutput,
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.command(ssd1677CmdBorder, 0x05) },
		func() error { return d.command(ssd1677CmdTempSensor, 0x80) },
		func() error { return d.command(ssd1677CmdSoftStart, 0xAE, 0xC7, 0xC3, 0xC0, 0x40) },
		func() error { return d.setCounters(0, 0) },
		wait,
	)
}

func (d *SSD1677Minimal) wake() error {
	d.asleep = false
	d.userLUT = false // the waveform registers do not survive the reset
	return d.initSequence()
}

func (d *SSD1677Minimal) deepSleep() error {
	// BUSY stays high until the next hardware reset, so there is no wait here
	if err := d.command(ssd1677CmdDeepSleep, 0x03); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *SSD1677Minimal) writeDriverOutput() error {
	last := d.height - 1
	return d.command(ssd1677CmdDriverOutput, byte(last), byte(last>>8), d.gateScan)
}

func (d *SSD1677Minimal) writeDataEntry() error {
	// AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
	mode := byte(0x03)
	if d.flipH {
		mode &^= 0x01
	}
	if d.flipV {
		mode &^= 0x02
	}
	return d.command(ssd1677CmdDataEntry, mode)
}

// xStart is the X address of the first pixel of a byte column (the last one when
// mirrored); X addresses are pixels, not bytes.
func (d *SSD1677Minimal) xStart(columnByte int) int {
	if d.flipH {
		return d.width - 1 - 8*columnByte
	}
	return 8 * columnByte
}

func (d *SSD1677Minimal) xEnd(columnByte int) int {
	if d.flipH {
		return d.width - 1 - (8*columnByte + 7)
	}
	return 8*columnByte + 7
}

func (d *SSD1677Minimal) ramY(row int) int {
	if d.flipV {
		return d.height - 1 - row
	}
	return row
}

func (d *SSD1677Minimal) setWindow(bx0, bx1, y0, y1 int) error {
	xs, xe := d.xStart(bx0), d.xEnd(bx1)
	if err := d.command(ssd1677CmdRAMX, byte(xs), byte(xs>>8), byte(xe), byte(xe>>8)); err != nil {
		return err
	}
	ys, ye := d.ramY(y0), d.ramY(y1)
	return d.command(ssd1677CmdRAMY, byte(ys), byte(ys>>8), byte(ye), byte(ye>>8))
}

func (d *SSD1677Minimal) setCounters(columnByte, row int) error {
	x := d.xStart(columnByte)
	if err := d.command(ssd1677CmdCounterX, byte(x), byte(x>>8)); err != nil {
		return err
	}
	y := d.ramY(row)
	return d.command(ssd1677CmdCounterY, byte(y), byte(y>>8))
}

// windowBytes returns the window's bytes of one plane; the full unmirrored
// frame is passed through without a copy.
func (d *SSD1677Minimal) windowBytes(plane []byte, bx0, bx1, y0, y1 int) []byte {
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

func (d *SSD1677Minimal) writeWindow(bx0, bx1, y0, y1 int) error {
	for i, plane := range [][]byte{d.bw, d.red} {
		cmd := ssd1677CmdRAMBW
		if i == 1 {
			cmd = ssd1677CmdRAMRed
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

func (d *SSD1677Minimal) update() error {
	// 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
	// and therefore keep a user waveform
	sequence := byte(0xF7)
	if d.userLUT {
		sequence = 0xC7
	}
	if d.mode == SSD1677ModeBW {
		sequence |= 0x08
	}
	if err := d.command(ssd1677CmdUpdateCtrl2, sequence); err != nil {
		return err
	}
	if err := d.command(ssd1677CmdActivate); err != nil {
		return err
	}
	return d.waitReady(d.timeout)
}

// SSD1677Full extends SSD1677Minimal with drawing helpers, RAM-window updates,
// update mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
// soft start, temperature sensor, a user waveform and a raw command.
type SSD1677Full struct {
	*SSD1677Minimal
}

// NewSSD1677Full creates the full driver; see NewSSD1677Minimal.
func NewSSD1677Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1677Full, error) {
	m, err := NewSSD1677Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &SSD1677Full{SSD1677Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (SSD1677Black when out of range).
func (d *SSD1677Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return SSD1677Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.red[index]&mask != 0 {
		return SSD1677Red
	}
	if d.bw[index]&mask != 0 {
		return SSD1677White
	}
	return SSD1677Black
}

func ssd1677Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *SSD1677Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := ssd1677Abs(x1 - x0)
	dy := -ssd1677Abs(y1 - y0)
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
func (d *SSD1677Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *SSD1677Full) Blit(x, y int, data []byte, w, h int, color uint8) {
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

// ShowRegion writes only the RAM window covering a region, then runs a full
// update. x and w are widened to whole 8-pixel columns and the region is clipped
// to the panel. It saves SPI time, not refresh time; call Show() once first.
func (d *SSD1677Full) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrSSD1677InvalidWindow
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
		return ErrSSD1677InvalidWindow
	}
	bx0 := x >> 3
	bx1 := min(x+w-1, d.width-1) >> 3
	y1 := min(y+h-1, d.height-1)
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return ssd1677Run(
		func() error { return d.setWindow(bx0, bx1, y, y1) },
		func() error { return d.writeWindow(bx0, bx1, y, y1) },
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		d.update,
	)
}

// Refresh runs the display update again from the current RAM without writing it.
// After Sleep(false) the RAM content is undefined: use Show().
func (d *SSD1677Full) Refresh() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return d.update()
}

// SetUpdateMode selects the waveform kind of subsequent updates:
// SSD1677ModeColor (default) or SSD1677ModeBW.
func (d *SSD1677Full) SetUpdateMode(mode uint8) {
	d.mode = SSD1677ModeColor
	if mode == SSD1677ModeBW {
		d.mode = SSD1677ModeBW
	}
}

// Wake performs a hardware reset and initialisation (exit from deep sleep).
// Framebuffers, update mode, flip and gate scan order are kept.
func (d *SSD1677Full) Wake() error { return d.wake() }

// Sleep enters deep sleep (0x10 0x03; the controller RAM is lost, the framebuffers are not).
func (d *SSD1677Full) Sleep() error { return d.deepSleep() }

// WaitBusy waits for BUSY to go low (timeout <= 0 waits forever) and returns
// ErrSSD1677BusyTimeout when it stays high.
func (d *SSD1677Full) WaitBusy(timeout time.Duration) error { return d.waitReady(timeout) }

// SetFlip mirrors the picture from the next Show() on; the framebuffer is unchanged.
func (d *SSD1677Full) SetFlip(horizontal, vertical bool) error {
	d.flipH, d.flipV = horizontal, vertical
	return ssd1677Run(
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.setCounters(0, 0) },
	)
}

// SetGateScan sets the gate scan order (driver output control B[2:0]; TB is
// always 0): gd first output gate line, sm interlaced order.
func (d *SSD1677Full) SetGateScan(gd, sm bool) error {
	d.gateScan = 0
	if gd {
		d.gateScan |= 0x04
	}
	if sm {
		d.gateScan |= 0x02
	}
	return d.writeDriverOutput()
}

func ssd1677Clamp(v, lo, hi float64) float64 { return max(lo, min(hi, v)) }

// ssd1677Steps rounds a non-negative step count half up.
func ssd1677Steps(v float64) byte { return byte(v + 0.5) }

func ssd1677VSHCode(volts float64) byte {
	v := ssd1677Clamp(volts, 2.4, 17.0)
	if v < 8.9 {
		return 0x8E + ssd1677Steps((min(v, 8.8)-2.4)/0.1)
	}
	return 0x23 + ssd1677Steps((max(v, 9.0)-9.0)/0.2)
}

// SetGateVoltage sets VGH, 12.0..20.0 V in 0.5 V steps (clamped).
func (d *SSD1677Full) SetGateVoltage(volts float64) error {
	return d.command(ssd1677CmdGateVoltage, 0x07+ssd1677Steps((ssd1677Clamp(volts, 12, 20)-12)/0.5))
}

// SetSourceVoltage sets VSH1 (9.0..17.0 V in 0.2 V steps), VSH2 (2.4..17.0 V;
// 0.1 V steps up to 8.8 V, 0.2 V from 9.0 V) and VSL (-9.0..-17.0 V in 0.5 V
// steps); out-of-range VSH1 and VSL are clamped. It returns
// ErrSSD1677InvalidVoltage if vsh1 is lower than vsh2.
func (d *SSD1677Full) SetSourceVoltage(vsh1, vsh2, vsl float64) error {
	if vsh1 < vsh2 {
		return ErrSSD1677InvalidVoltage
	}
	code := 0x1A + 2*ssd1677Steps((-9-ssd1677Clamp(vsl, -17, -9))/0.5)
	vsh1Code := 0x23 + ssd1677Steps((ssd1677Clamp(vsh1, 9, 17)-9)/0.2)
	return d.command(ssd1677CmdSourceVoltage, vsh1Code, ssd1677VSHCode(vsh2), code)
}

// SetVcom sets VCOM, -0.2..-4.0 V in 0.1 V steps (clamped).
func (d *SSD1677Full) SetVcom(volts float64) error {
	return d.command(ssd1677CmdVcom, 0x08+4*ssd1677Steps((-0.2-ssd1677Clamp(volts, -4, -0.2))/0.1))
}

// SetBorder writes the border waveform control (0x3C; 0x05 after initialisation).
func (d *SSD1677Full) SetBorder(value uint8) error { return d.command(ssd1677CmdBorder, value) }

// SetSoftStart writes the five booster soft start bytes (0x0C; 0xAE 0xC7 0xC3
// 0xC0 0x40 after initialisation).
func (d *SSD1677Full) SetSoftStart(a, b, c, dd, e uint8) error {
	return d.command(ssd1677CmdSoftStart, a, b, c, dd, e)
}

// SetTemperatureSensor selects the on-chip (true) or an external I2C sensor.
func (d *SSD1677Full) SetTemperatureSensor(internal bool) error {
	if internal {
		return d.command(ssd1677CmdTempSensor, 0x80)
	}
	return d.command(ssd1677CmdTempSensor, 0x48)
}

// WriteTemperature writes the temperature register (12 bit, 1/16 °C),
// -128.0..127.9375 °C (clamped).
func (d *SSD1677Full) WriteTemperature(celsius float64) error {
	value := (int(ssd1677Clamp(celsius, -128, 127.9375)*16+2048.5) - 2048) & 0xFFF
	return d.command(ssd1677CmdWriteTemp, byte(value>>4), byte((value&0x0F)<<4))
}

// WriteLUT loads a user waveform of 105 bytes, or 110 bytes where the last five
// set VGH, VSH1, VSH2, VSL and VCOM. Subsequent updates use the
// display-only sequence, which keeps it; Wake() returns to the OTP waveform.
func (d *SSD1677Full) WriteLUT(lut []byte) error {
	if len(lut) != 105 && len(lut) != 110 {
		return ErrSSD1677InvalidLUT
	}
	if err := d.command(ssd1677CmdLUT, lut[:105]...); err != nil {
		return err
	}
	if len(lut) == 110 {
		err := ssd1677Run(
			func() error { return d.command(ssd1677CmdGateVoltage, lut[105]) },
			func() error { return d.command(ssd1677CmdSourceVoltage, lut[106:109]...) },
			func() error { return d.command(ssd1677CmdVcom, lut[109]) },
		)
		if err != nil {
			return err
		}
	}
	d.userLUT = true
	return nil
}

// SendCommand sends a raw command and parameters (escape hatch); no BUSY wait.
func (d *SSD1677Full) SendCommand(command uint8, data []byte) error {
	return d.command(command, data...)
}
