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

// SSD1680Full extends SSD1680Minimal with drawing helpers, RAM-window updates,
// update mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
// soft start, temperature sensor, a user waveform and a raw command.
type SSD1680Full struct {
	*SSD1680Minimal
}

// NewSSD1680Full creates the full driver; see NewSSD1680Minimal.
func NewSSD1680Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1680Full, error) {
	m, err := NewSSD1680Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &SSD1680Full{SSD1680Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (SSD1680Black when out of range).
func (d *SSD1680Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return SSD1680Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.red[index]&mask != 0 {
		return SSD1680Red
	}
	if d.bw[index]&mask != 0 {
		return SSD1680White
	}
	return SSD1680Black
}

func ssd1680Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *SSD1680Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := ssd1680Abs(x1 - x0)
	dy := -ssd1680Abs(y1 - y0)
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
func (d *SSD1680Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *SSD1680Full) Blit(x, y int, data []byte, w, h int, color uint8) {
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
func (d *SSD1680Full) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrSSD1680InvalidWindow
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
		return ErrSSD1680InvalidWindow
	}
	bx0 := x >> 3
	bx1 := min(x+w-1, d.width-1) >> 3
	y1 := min(y+h-1, d.height-1)
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return ssd1680Run(
		func() error { return d.setWindow(bx0, bx1, y, y1) },
		func() error { return d.writeWindow(bx0, bx1, y, y1) },
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		d.update,
	)
}

// Refresh runs the display update again from the current RAM without writing it.
// After Sleep(false) the RAM content is undefined: use Show().
func (d *SSD1680Full) Refresh() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return d.update()
}

// SetUpdateMode selects the waveform kind of subsequent updates:
// SSD1680ModeColor (default) or SSD1680ModeBW.
func (d *SSD1680Full) SetUpdateMode(mode uint8) {
	d.mode = SSD1680ModeColor
	if mode == SSD1680ModeBW {
		d.mode = SSD1680ModeBW
	}
}

// Wake performs a hardware reset and initialisation (exit from deep sleep).
// Framebuffers, update mode, flip and gate scan order are kept.
func (d *SSD1680Full) Wake() error { return d.wake() }

// Sleep enters deep sleep: retainRAM selects mode 1 (RAM retained), else mode 2.
func (d *SSD1680Full) Sleep(retainRAM bool) error {
	if retainRAM {
		return d.deepSleep(0x01)
	}
	return d.deepSleep(0x03)
}

// WaitBusy waits for BUSY to go low (timeout <= 0 waits forever) and returns
// ErrSSD1680BusyTimeout when it stays high.
func (d *SSD1680Full) WaitBusy(timeout time.Duration) error { return d.waitReady(timeout) }

// SetFlip mirrors the picture from the next Show() on; the framebuffer is unchanged.
func (d *SSD1680Full) SetFlip(horizontal, vertical bool) error {
	d.flipH, d.flipV = horizontal, vertical
	return ssd1680Run(
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.setCounters(0, 0) },
	)
}

// SetGateScan sets the gate scan order (driver output control B[2:0]): gd first
// output gate line, sm interlaced order, tb scan from the last gate line.
func (d *SSD1680Full) SetGateScan(gd, sm, tb bool) error {
	d.gateScan = 0
	if gd {
		d.gateScan |= 0x04
	}
	if sm {
		d.gateScan |= 0x02
	}
	if tb {
		d.gateScan |= 0x01
	}
	return d.writeDriverOutput()
}

func ssd1680Clamp(v, lo, hi float64) float64 { return max(lo, min(hi, v)) }

// ssd1680Steps rounds a non-negative step count half up.
func ssd1680Steps(v float64) byte { return byte(v + 0.5) }

func ssd1680VSHCode(volts float64) byte {
	v := ssd1680Clamp(volts, 2.4, 17.0)
	if v < 8.9 {
		return 0x8E + ssd1680Steps((min(v, 8.8)-2.4)/0.1)
	}
	return 0x23 + ssd1680Steps((max(v, 9.0)-9.0)/0.2)
}

// SetGateVoltage sets VGH, 10.0..20.0 V in 0.5 V steps (clamped).
func (d *SSD1680Full) SetGateVoltage(volts float64) error {
	return d.command(ssd1680CmdGateVoltage, 3+ssd1680Steps((ssd1680Clamp(volts, 10, 20)-10)/0.5))
}

// SetSourceVoltage sets VSH1 and VSH2 (2.4..17.0 V; 0.1 V steps up to 8.8 V,
// 0.2 V from 9.0 V) and VSL (-5.0..-17.0 V in 0.5 V steps). It returns
// ErrSSD1680InvalidVoltage if vsh1 is lower than vsh2.
func (d *SSD1680Full) SetSourceVoltage(vsh1, vsh2, vsl float64) error {
	if vsh1 < vsh2 {
		return ErrSSD1680InvalidVoltage
	}
	code := 0x0A + 2*ssd1680Steps((-5-ssd1680Clamp(vsl, -17, -5))/0.5)
	return d.command(ssd1680CmdSourceVoltage, ssd1680VSHCode(vsh1), ssd1680VSHCode(vsh2), code)
}

// SetVcom sets VCOM, -0.2..-3.0 V in 0.1 V steps (clamped).
func (d *SSD1680Full) SetVcom(volts float64) error {
	return d.command(ssd1680CmdVcom, 0x08+4*ssd1680Steps((-0.2-ssd1680Clamp(volts, -3, -0.2))/0.1))
}

// SetBorder writes the border waveform control (0x3C; 0x05 after initialisation).
func (d *SSD1680Full) SetBorder(value uint8) error { return d.command(ssd1680CmdBorder, value) }

// SetSoftStart writes the booster soft start settings (0x0C).
func (d *SSD1680Full) SetSoftStart(a, b, c, e uint8) error {
	return d.command(ssd1680CmdSoftStart, a, b, c, e)
}

// SetTemperatureSensor selects the on-chip (true) or an external I2C sensor.
func (d *SSD1680Full) SetTemperatureSensor(internal bool) error {
	if internal {
		return d.command(ssd1680CmdTempSensor, 0x80)
	}
	return d.command(ssd1680CmdTempSensor, 0x48)
}

// WriteTemperature writes the temperature register (12 bit, 1/16 °C),
// -128.0..127.9375 °C (clamped).
func (d *SSD1680Full) WriteTemperature(celsius float64) error {
	value := (int(ssd1680Clamp(celsius, -128, 127.9375)*16+2048.5) - 2048) & 0xFFF
	return d.command(ssd1680CmdWriteTemp, byte(value>>4), byte((value&0x0F)<<4))
}

// SetSourceOutputMode selects S0..S175 (false) or S8..S167 (true).
func (d *SSD1680Full) SetSourceOutputMode(narrow bool) error {
	b := byte(0x00)
	if narrow {
		b = 0x80
	}
	return d.command(ssd1680CmdUpdateCtrl1, 0x00, b)
}

// WriteLUT loads a user waveform of 153 bytes, or 159 bytes where the last six
// set the end option, VGH, VSH1, VSH2, VSL and VCOM. Subsequent updates use the
// display-only sequence, which keeps it; Wake() returns to the OTP waveform.
func (d *SSD1680Full) WriteLUT(lut []byte) error {
	if len(lut) != 153 && len(lut) != 159 {
		return ErrSSD1680InvalidLUT
	}
	if err := d.command(ssd1680CmdLUT, lut[:153]...); err != nil {
		return err
	}
	if len(lut) == 159 {
		err := ssd1680Run(
			func() error { return d.command(ssd1680CmdEndOption, lut[153]) },
			func() error { return d.command(ssd1680CmdGateVoltage, lut[154]) },
			func() error { return d.command(ssd1680CmdSourceVoltage, lut[155:158]...) },
			func() error { return d.command(ssd1680CmdVcom, lut[158]) },
		)
		if err != nil {
			return err
		}
	}
	d.userLUT = true
	return nil
}

// SendCommand sends a raw command and parameters (escape hatch); no BUSY wait.
func (d *SSD1680Full) SendCommand(command uint8, data []byte) error {
	return d.command(command, data...)
}
