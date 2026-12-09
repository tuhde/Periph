package display

import (
	"errors"
	"fmt"
	"math/bits"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1675A colours.
const (
	SSD1675ABlack uint8 = 0
	SSD1675AWhite uint8 = 1
	SSD1675ARed   uint8 = 2
)

// SSD1675A maximum panel size.
const (
	SSD1675AMaxWidth  = 160
	SSD1675AMaxHeight = 296
)

const (
	ssd1675aCmdDriverOutput  uint8 = 0x01
	ssd1675aCmdGateVoltage   uint8 = 0x03
	ssd1675aCmdSourceVoltage uint8 = 0x04
	ssd1675aCmdSoftStart     uint8 = 0x0C
	ssd1675aCmdGateStart     uint8 = 0x0F
	ssd1675aCmdDeepSleep     uint8 = 0x10
	ssd1675aCmdDataEntry     uint8 = 0x11
	ssd1675aCmdSWReset       uint8 = 0x12
	ssd1675aCmdWriteTemp     uint8 = 0x1A
	ssd1675aCmdActivate      uint8 = 0x20
	ssd1675aCmdUpdateCtrl1   uint8 = 0x21
	ssd1675aCmdUpdateCtrl2   uint8 = 0x22
	ssd1675aCmdRAMBW         uint8 = 0x24
	ssd1675aCmdRAMRed        uint8 = 0x26
	ssd1675aCmdVcom          uint8 = 0x2C
	ssd1675aCmdLUT           uint8 = 0x32
	ssd1675aCmdDummyLine     uint8 = 0x3A
	ssd1675aCmdGateWidth     uint8 = 0x3B
	ssd1675aCmdBorder        uint8 = 0x3C
	ssd1675aCmdRAMX          uint8 = 0x44
	ssd1675aCmdRAMY          uint8 = 0x45
	ssd1675aCmdCounterX      uint8 = 0x4E
	ssd1675aCmdCounterY      uint8 = 0x4F
	ssd1675aCmdAnalogBlock   uint8 = 0x74
	ssd1675aCmdDigitalBlock  uint8 = 0x7E
)

// ssd1675aVcomCodes holds the VCOM register codes for -0.2 V (index 0) to -3.0 V
// (index 28) in 0.1 V steps.
var ssd1675aVcomCodes = [29]byte{
	0x08, 0x0B, 0x10, 0x14, 0x17, 0x1B, 0x20, 0x24, 0x28, 0x2C, 0x2F, 0x34, 0x37, 0x3C, 0x40,
	0x44, 0x48, 0x4B, 0x50, 0x54, 0x58, 0x5B, 0x5F, 0x64, 0x68, 0x6C, 0x6F, 0x73, 0x78,
}

// SSD1675A errors.
var (
	// ErrSSD1675ABusyTimeout is returned when BUSY does not go low within the timeout.
	ErrSSD1675ABusyTimeout = errors.New("ssd1675a: BUSY did not go low within the timeout")
	// ErrSSD1675AInvalidWindow is returned by ShowRegion for an empty or off-panel window.
	ErrSSD1675AInvalidWindow = errors.New("ssd1675a: window is empty or outside the panel")
	// ErrSSD1675AInvalidLUT is returned by WriteLUT for a table that is not 70 or 76 bytes.
	ErrSSD1675AInvalidLUT = errors.New("ssd1675a: lut must be 70 or 76 bytes")
)

// SSD1675AMinimal drives an SSD1675A / IL3897 black/white/red e-paper controller
// (up to 160 x 296 pixels; the SSD1675B is not supported: it uses a different
// waveform format).
//
// The driver keeps the picture in framebuffers and sends it on Show(), which
// writes both RAM planes, loads the OTP waveform for 25 °C (the chip has no
// temperature sensor of its own) and runs a full display update. Show blocks
// until BUSY is low again (several seconds).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY (see specs/transport_display.md). RES# and BUSY must be wired; BUSY is
// active high. Give the connection a reset pulse of at least 10 ms with
// SetResetTiming. Every command is sent with SendCommandHoldCS.
type SSD1675AMinimal struct {
	conn      connection.DisplayConn
	width     int
	height    int
	rowBytes  int
	size      int
	timeout   time.Duration
	bw        []byte
	red       []byte // nil until the first red pixel
	userLUT   []byte // user waveform (70 or 76 bytes), nil = OTP waveform
	external  bool
	temp      float64
	gateStart int
	flipH     bool
	flipV     bool
	gateScan  uint8
	asleep    bool
}

// NewSSD1675AMinimal runs the initialisation sequence and leaves the panel
// picture unchanged until Show().
//
// width is in 1..160 (the row stride is ceil(width / 8)), height in 16..296;
// busyTimeout limits every BUSY wait (<= 0 waits forever,
// 30 s is a good default).
func NewSSD1675AMinimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1675AMinimal, error) {
	if width < 1 || width > SSD1675AMaxWidth {
		return nil, fmt.Errorf("ssd1675a: width %d must be in 1..%d", width, SSD1675AMaxWidth)
	}
	if height < 16 || height > SSD1675AMaxHeight {
		return nil, fmt.Errorf("ssd1675a: height %d must be in 16..%d", height, SSD1675AMaxHeight)
	}
	d := &SSD1675AMinimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: (width + 7) / 8,
		size:     (width + 7) / 8 * height,
		timeout:  busyTimeout,
		temp:     25.0,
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
func (d *SSD1675AMinimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *SSD1675AMinimal) Height() int { return d.height }

// Clear fills the framebuffers with one colour (SSD1675AWhite, SSD1675ABlack or
// SSD1675ARed). The panel is unchanged until Show().
func (d *SSD1675AMinimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == SSD1675AWhite {
		fill = 0xFF
	}
	for i := range d.bw {
		d.bw[i] = fill
	}
	if color == SSD1675ARed {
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
// The red plane is allocated on the first SSD1675ARed pixel.
func (d *SSD1675AMinimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == SSD1675AWhite {
		d.bw[index] |= mask
	} else {
		d.bw[index] &^= mask
	}
	if color == SSD1675ARed {
		if d.red == nil {
			d.red = make([]byte, d.size)
		}
		d.red[index] |= mask
	} else if d.red != nil {
		d.red[index] &^= mask
	}
}

// Show writes both planes to the controller RAM (zeros for the red plane when
// no red pixel was drawn) and runs a full display update. A sleeping controller is woken (hardware reset + initialisation)
// first. It returns ErrSSD1675ABusyTimeout when a BUSY wait times out.
func (d *SSD1675AMinimal) Show() error {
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
func (d *SSD1675AMinimal) Sleep() error { return d.deepSleep(0x01) }

func (d *SSD1675AMinimal) command(cmd uint8, data ...byte) error {
	return d.conn.SendCommandHoldCS(cmd, data)
}

func (d *SSD1675AMinimal) waitReady(timeout time.Duration) error {
	ok, err := d.conn.WaitBusy(true, timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrSSD1675ABusyTimeout
	}
	return nil
}

// ssd1675aRun runs the steps in order and stops at the first error.
func ssd1675aRun(steps ...func() error) error {
	for _, step := range steps {
		if err := step(); err != nil {
			return err
		}
	}
	return nil
}

func (d *SSD1675AMinimal) initSequence() error {
	d.conn.Delay(10 * time.Millisecond)
	wait := func() error { return d.waitReady(d.timeout) }
	return ssd1675aRun(
		d.conn.Reset,
		wait,
		func() error { return d.command(ssd1675aCmdSWReset) },
		wait,
		func() error { return d.command(ssd1675aCmdAnalogBlock, 0x54) },
		func() error { return d.command(ssd1675aCmdDigitalBlock, 0x3B) },
		d.writeDriverOutput,
		func() error { return d.command(ssd1675aCmdDummyLine, 0x30) },
		func() error { return d.command(ssd1675aCmdGateWidth, 0x0A) },
		func() error { return d.command(ssd1675aCmdBorder, 0x05) },
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.setCounters(0, 0) },
		func() error {
			if d.userLUT != nil {
				return d.sendLUT(d.userLUT)
			}
			return nil
		},
		wait,
	)
}

func (d *SSD1675AMinimal) wake() error {
	d.asleep = false
	return d.initSequence() // a user waveform is sent again: the registers do not survive the reset
}

// sendLUT writes 70 bytes to 0x32; with 76 the trailing six set VGH,
// VSH1/VSH2/VSL, the dummy line period and the gate line width.
func (d *SSD1675AMinimal) sendLUT(lut []byte) error {
	if err := d.command(ssd1675aCmdLUT, lut[:70]...); err != nil {
		return err
	}
	if len(lut) == 76 {
		return ssd1675aRun(
			func() error { return d.command(ssd1675aCmdGateVoltage, lut[70]) },
			func() error { return d.command(ssd1675aCmdSourceVoltage, lut[71:74]...) },
			func() error { return d.command(ssd1675aCmdDummyLine, lut[74]) },
			func() error { return d.command(ssd1675aCmdGateWidth, lut[75]) },
		)
	}
	return nil
}

func (d *SSD1675AMinimal) deepSleep(mode byte) error {
	// BUSY stays high until the next hardware reset, so there is no wait here
	if err := d.command(ssd1675aCmdDeepSleep, mode); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *SSD1675AMinimal) writeDriverOutput() error {
	last := d.height - 1
	if err := d.command(ssd1675aCmdDriverOutput, byte(last), byte(last>>8), d.gateScan); err != nil {
		return err
	}
	if d.gateStart != 0 {
		return d.command(ssd1675aCmdGateStart, byte(d.gateStart), byte(d.gateStart>>8))
	}
	return nil
}

func (d *SSD1675AMinimal) writeDataEntry() error {
	// AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
	mode := byte(0x03)
	if d.flipH {
		mode &^= 0x01
	}
	if d.flipV {
		mode &^= 0x02
	}
	return d.command(ssd1675aCmdDataEntry, mode)
}

func (d *SSD1675AMinimal) ramX(columnByte int) byte {
	if d.flipH {
		return byte(d.rowBytes - 1 - columnByte)
	}
	return byte(columnByte)
}

func (d *SSD1675AMinimal) ramY(row int) int {
	if d.flipV {
		return d.height - 1 - row
	}
	return row
}

func (d *SSD1675AMinimal) setWindow(bx0, bx1, y0, y1 int) error {
	if err := d.command(ssd1675aCmdRAMX, d.ramX(bx0), d.ramX(bx1)); err != nil {
		return err
	}
	ys, ye := d.ramY(y0), d.ramY(y1)
	return d.command(ssd1675aCmdRAMY, byte(ys), byte(ys>>8), byte(ye), byte(ye>>8))
}

func (d *SSD1675AMinimal) setCounters(columnByte, row int) error {
	if err := d.command(ssd1675aCmdCounterX, d.ramX(columnByte)); err != nil {
		return err
	}
	y := d.ramY(row)
	return d.command(ssd1675aCmdCounterY, byte(y), byte(y>>8))
}

// windowBytes returns the window's bytes of one plane; the full unmirrored
// frame is passed through without a copy.
func (d *SSD1675AMinimal) windowBytes(plane []byte, bx0, bx1, y0, y1 int) []byte {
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

func (d *SSD1675AMinimal) writeWindow(bx0, bx1, y0, y1 int) error {
	for i, plane := range [][]byte{d.bw, d.red} {
		cmd := ssd1675aCmdRAMBW
		if i == 1 {
			cmd = ssd1675aCmdRAMRed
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

func (d *SSD1675AMinimal) update() error {
	if d.userLUT == nil {
		// the OTP waveform is selected by the temperature register (the chip has no
		// sensor of its own); 0xC7 alone does not load a waveform
		if d.external {
			if err := d.command(ssd1675aCmdUpdateCtrl2, 0xB0); err != nil {
				return err
			}
		} else {
			value := (int(d.temp*16+2048.5) - 2048) & 0xFFF
			if err := d.command(ssd1675aCmdWriteTemp, byte(value>>4), byte((value&0x0F)<<4)); err != nil {
				return err
			}
			if err := d.command(ssd1675aCmdUpdateCtrl2, 0x90); err != nil {
				return err
			}
		}
		if err := d.command(ssd1675aCmdActivate); err != nil {
			return err
		}
		if err := d.waitReady(d.timeout); err != nil {
			return err
		}
	}
	if err := d.command(ssd1675aCmdUpdateCtrl2, 0xC7); err != nil {
		return err
	}
	if err := d.command(ssd1675aCmdActivate); err != nil {
		return err
	}
	return d.waitReady(d.timeout)
}

// SSD1675AFull extends SSD1675AMinimal with drawing helpers, RAM-window updates,
// temperature (host value or external I2C sensor), mirroring and gate scan
// order, gate/source/VCOM voltages, frame timing, border, soft start, a user
// waveform and a raw command.
type SSD1675AFull struct {
	*SSD1675AMinimal
}

// NewSSD1675AFull creates the full driver; see NewSSD1675AMinimal.
func NewSSD1675AFull(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1675AFull, error) {
	m, err := NewSSD1675AMinimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &SSD1675AFull{SSD1675AMinimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (SSD1675ABlack when out of range).
func (d *SSD1675AFull) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return SSD1675ABlack
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.red != nil && d.red[index]&mask != 0 {
		return SSD1675ARed
	}
	if d.bw[index]&mask != 0 {
		return SSD1675AWhite
	}
	return SSD1675ABlack
}

func ssd1675aAbs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *SSD1675AFull) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := ssd1675aAbs(x1 - x0)
	dy := -ssd1675aAbs(y1 - y0)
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
func (d *SSD1675AFull) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *SSD1675AFull) Blit(x, y int, data []byte, w, h int, color uint8) {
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
func (d *SSD1675AFull) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrSSD1675AInvalidWindow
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
		return ErrSSD1675AInvalidWindow
	}
	bx0 := x >> 3
	bx1 := min(x+w-1, d.width-1) >> 3
	y1 := min(y+h-1, d.height-1)
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return ssd1675aRun(
		func() error { return d.setWindow(bx0, bx1, y, y1) },
		func() error { return d.writeWindow(bx0, bx1, y, y1) },
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		d.update,
	)
}

// Refresh runs the display update again from the current RAM without writing it.
// After Sleep(false) the RAM content is undefined: use Show().
func (d *SSD1675AFull) Refresh() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return d.update()
}

// SetTemperature sets the temperature that selects the OTP waveform,
// -128.0..127.9375 °C (clamped, default 25.0). The chip has no temperature
// sensor: the value is written to the temperature register (0x1A) before every
// OTP-waveform update. Nothing is sent now.
func (d *SSD1675AFull) SetTemperature(celsius float64) {
	d.temp = ssd1675aClamp(celsius, -128, 127.9375)
}

// UseExternalSensor loads the temperature from an I2C sensor on TSCL/TSDA
// (update sequence 0xB0) instead of writing the temperature register.
func (d *SSD1675AFull) UseExternalSensor(enabled bool) { d.external = enabled }

// Wake performs a hardware reset and initialisation (exit from deep sleep).
// Framebuffers, temperature, flip, gate scan and a user waveform are kept (the
// waveform is sent again).
func (d *SSD1675AFull) Wake() error { return d.wake() }

// Sleep enters deep sleep: retainRAM selects mode 1 (RAM retained), else mode 2.
func (d *SSD1675AFull) Sleep(retainRAM bool) error {
	if retainRAM {
		return d.deepSleep(0x01)
	}
	return d.deepSleep(0x03)
}

// WaitBusy waits for BUSY to go low (timeout <= 0 waits forever) and returns
// ErrSSD1675ABusyTimeout when it stays high.
func (d *SSD1675AFull) WaitBusy(timeout time.Duration) error { return d.waitReady(timeout) }

// SetFlip mirrors the picture from the next Show() on; the framebuffer is unchanged.
func (d *SSD1675AFull) SetFlip(horizontal, vertical bool) error {
	d.flipH, d.flipV = horizontal, vertical
	return ssd1675aRun(
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.setCounters(0, 0) },
	)
}

// SetGateScan sets the gate scan order (driver output control B[2:0]): gd first
// output gate line, sm interlaced order, tb scan from the last gate line; start
// is the first scanned gate line (0x0F).
func (d *SSD1675AFull) SetGateScan(gd, sm, tb bool, start int) error {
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
	d.gateStart = max(0, min(start, d.height-1))
	if err := d.writeDriverOutput(); err != nil {
		return err
	}
	if d.gateStart == 0 {
		return d.command(ssd1675aCmdGateStart, 0, 0)
	}
	return nil
}

func ssd1675aClamp(v, lo, hi float64) float64 { return max(lo, min(hi, v)) }

// ssd1675aSteps rounds a non-negative step count half up.
func ssd1675aSteps(v float64) byte { return byte(v + 0.5) }

func ssd1675aVSHCode(volts float64) byte {
	v := ssd1675aClamp(volts, 2.4, 18.0)
	if v < 8.9 {
		return 0x8E + ssd1675aSteps((min(v, 8.8)-2.4)/0.1)
	}
	return 0x23 + ssd1675aSteps((max(v, 9.0)-9.0)/0.2)
}

// SetGateVoltage sets VGH, 10.0..21.0 V in 0.5 V steps (clamped).
func (d *SSD1675AFull) SetGateVoltage(volts float64) error {
	return d.command(ssd1675aCmdGateVoltage, 3+ssd1675aSteps((ssd1675aClamp(volts, 10, 21)-10)/0.5))
}

// SetSourceVoltage sets VSH1 and VSH2 (2.4..18.0 V; 0.1 V steps up to 8.8 V,
// 0.2 V from 9.0 V) and VSL (-9.0..-18.0 V in 0.5 V steps, clamped).
func (d *SSD1675AFull) SetSourceVoltage(vsh1, vsh2, vsl float64) error {
	code := 0x1A + 2*ssd1675aSteps((-9-ssd1675aClamp(vsl, -18, -9))/0.5)
	return d.command(ssd1675aCmdSourceVoltage, ssd1675aVSHCode(vsh1), ssd1675aVSHCode(vsh2), code)
}

// SetVcom sets VCOM, -0.2..-3.0 V; the nearest entry of the datasheet table is used.
func (d *SSD1675AFull) SetVcom(volts float64) error {
	return d.command(ssd1675aCmdVcom, ssd1675aVcomCodes[ssd1675aSteps((-0.2-ssd1675aClamp(volts, -3, -0.2))/0.1)])
}

// SetFrameTiming sets the frame rate: the dummy line period (0x3A, 0..127,
// default 48) and the gate line width (0x3B, 0..15, default 10; 50 Hz at 296 lines).
func (d *SSD1675AFull) SetFrameTiming(dummyLines, gateWidth uint8) error {
	if err := d.command(ssd1675aCmdDummyLine, dummyLines&0x7F); err != nil {
		return err
	}
	return d.command(ssd1675aCmdGateWidth, gateWidth&0x0F)
}

// SetBorder writes the border waveform control (0x3C; 0x05 after initialisation).
func (d *SSD1675AFull) SetBorder(value uint8) error { return d.command(ssd1675aCmdBorder, value) }

// SetSoftStart writes the booster soft start settings (0x0C).
func (d *SSD1675AFull) SetSoftStart(a, b, c, e uint8) error {
	return d.command(ssd1675aCmdSoftStart, a, b, c, e)
}

// WriteLUT loads a user waveform of 70 bytes (waveform setting bytes 0..69,
// command 0x32), or 76 bytes where the last six set VGH (0x03), VSH1, VSH2 and
// VSL (0x04), the dummy line period (0x3A) and the gate line width (0x3B).
// Subsequent updates skip the OTP waveform load and run the display sequence
// only; UseOTPWaveform() returns to the OTP waveform. The waveform is sent
// again after Wake().
func (d *SSD1675AFull) WriteLUT(lut []byte) error {
	if len(lut) != 70 && len(lut) != 76 {
		return ErrSSD1675AInvalidLUT
	}
	d.userLUT = append([]byte(nil), lut...)
	return d.sendLUT(d.userLUT)
}

// UseOTPWaveform returns to the OTP waveform selected by the temperature.
func (d *SSD1675AFull) UseOTPWaveform() { d.userLUT = nil }

// SendCommand sends a raw command and parameters (escape hatch); no BUSY wait.
func (d *SSD1675AFull) SendCommand(command uint8, data []byte) error {
	return d.command(command, data...)
}
