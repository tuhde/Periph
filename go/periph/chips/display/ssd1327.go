package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1327 geometry, gray range and transfer limits.
const (
	// SSD1327Width and SSD1327Height are the maximum dimensions of the SSD1327 RAM (128 columns x 128 rows).
	SSD1327Width  = 128
	SSD1327Height = 128
	// SSD1327GrayMin and SSD1327GrayMax are the lowest and highest gray level.
	SSD1327GrayMin = 0
	SSD1327GrayMax = 15
	// SSD1327I2CChunk is the largest I2C write in bytes including the control byte (the 32-byte limit of some I2C layers).
	SSD1327I2CChunk = 32
	// SSD1327SPIChunk is the largest data write in bytes on the SPI transport.
	SSD1327SPIChunk = 128
)

// ErrSSD1327Argument is returned for a size, position or buffer argument that is out of range.
var ErrSSD1327Argument = errors.New("ssd1327: argument out of range")

const (
	ssd1327CmdColumn     = 0x15
	ssd1327CmdRow        = 0x75
	ssd1327CmdContrast   = 0x81
	ssd1327CmdRemap      = 0xA0
	ssd1327CmdStartLine  = 0xA1
	ssd1327CmdOffset     = 0xA2
	ssd1327CmdModeNormal = 0xA4
	ssd1327CmdMultiplex  = 0xA8
	ssd1327CmdFunctionA  = 0xAB
	ssd1327CmdDisplayOff = 0xAE
	ssd1327CmdDisplayOn  = 0xAF
	ssd1327CmdPhase      = 0xB1
	ssd1327CmdClock      = 0xB3
	ssd1327CmdGPIO       = 0xB5
	ssd1327CmdPrecharge2 = 0xB6
	ssd1327CmdGrayTable  = 0xB8
	ssd1327CmdGrayLinear = 0xB9
	ssd1327CmdPrechargeV = 0xBC
	ssd1327CmdVcomh      = 0xBE
	ssd1327CmdFunctionB  = 0xD5
	ssd1327CmdLock       = 0xFD
)

// SSD1327Minimal is the SSD1327 128 x 128 16-gray OLED controller-driver — minimal interface.
//
// Drives a 4-bit gray-scale SSD1327 OLED panel (e.g. a 1.5" 128 x 128 module) over I2C at 0x3C (SA0 = VSS)
// or 0x3D (SA0 = VCI), or over 4-wire SPI. The OLED supply VCC (8-18 V) is external.
//
// All drawing goes into a framebuffer of (width / 2) * height bytes in RAM order (row-major; one byte holds
// two horizontally adjacent pixels, the LOW nibble is the left pixel). A pixel value 0..15 is the gray-scale
// table index. Show sends it to the display RAM. The initialisation follows the datasheet power-on flow:
// reset, 300 ms wait, setup stream, RAM clear, display on + 200 ms.
type SSD1327Minimal struct {
	bus             monoOLEDBus
	width           int
	height          int
	rowBytes        int
	remap           byte
	deep            bool
	secondPrecharge bool
	extVSL          bool
	fb              []byte
}

// NewSSD1327Minimal creates the driver on an I2C connection and runs the initialisation sequence (about 500 ms).
//
// conn is the connection at 0x3C or 0x3D. width is even, 2..128, and height 16..128 (pass 0 for the default
// 128). remap is the value for the 0xA0 re-map command (0x00 is the chip's reset value). It returns
// ErrSSD1327Argument for bad arguments.
func NewSSD1327Minimal(conn connection.Connection, width, height int, remap byte) (*SSD1327Minimal, error) {
	return newSSD1327(&monoOLEDI2C{conn: conn}, width, height, remap)
}

// NewSSD1327SpiMinimal creates the driver on a 4-wire SPI display connection (CS, D/C, RES optional, no BUSY;
// SPI mode 0, up to 4 MHz; chip strapped BS[2:0] = 000). Every command byte, including its parameters, is sent
// with D/C low; RAM data with D/C high. Arguments as for NewSSD1327Minimal.
func NewSSD1327SpiMinimal(conn connection.DisplayConn, width, height int, remap byte) (*SSD1327Minimal, error) {
	return newSSD1327(&monoOLEDSPI{conn: conn, chunk: SSD1327SPIChunk}, width, height, remap)
}

func newSSD1327(bus monoOLEDBus, width, height int, remap byte) (*SSD1327Minimal, error) {
	if width == 0 {
		width = SSD1327Width
	}
	if height == 0 {
		height = SSD1327Height
	}
	if width < 2 || width > SSD1327Width || width%2 != 0 || height < 16 || height > SSD1327Height {
		return nil, ErrSSD1327Argument
	}
	d := &SSD1327Minimal{
		bus: bus, width: width, height: height, rowBytes: width / 2, remap: remap,
		fb: make([]byte, width/2*height),
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the visible columns of the framebuffer.
func (d *SSD1327Minimal) Width() int { return d.width }

// Height returns the rows of the framebuffer.
func (d *SSD1327Minimal) Height() int { return d.height }

// Clear fills the framebuffer with a gray level 0..15. Call Show to update the panel.
func (d *SSD1327Minimal) Clear(gray byte) {
	g := gray & 0x0F
	for i := range d.fb {
		d.fb[i] = g | g<<4
	}
}

// SetPixel sets one pixel in the framebuffer to a gray level 0..15. Out-of-range coordinates are ignored.
func (d *SSD1327Minimal) SetPixel(x, y int, gray byte) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	i := y*d.rowBytes + x>>1
	g := gray & 0x0F
	if x&1 == 1 {
		d.fb[i] = d.fb[i]&0x0F | g<<4
	} else {
		d.fb[i] = d.fb[i]&0xF0 | g
	}
}

// Show writes the whole framebuffer to the display RAM (column and row window, then width / 2 * height data bytes).
func (d *SSD1327Minimal) Show() error {
	if err := d.setWindow(0, d.rowBytes-1, 0, d.height-1); err != nil {
		return err
	}
	return d.bus.writeData(d.fb)
}

// ---- internals ------------------------------------------------------------------------------

func (d *SSD1327Minimal) command(b ...byte) error { return d.bus.writeCommands(b) }

func (d *SSD1327Minimal) setWindow(c0, c1, r0, r1 int) error {
	return d.command(ssd1327CmdColumn, byte(c0), byte(c1), ssd1327CmdRow, byte(r0), byte(r1))
}

// initSequence is the datasheet power-on flow: reset, wait, setup stream, RAM clear, display on.
func (d *SSD1327Minimal) initSequence() error {
	if err := d.bus.hardwareReset(); err != nil {
		return err
	}
	time.Sleep(300 * time.Millisecond)
	if err := d.command(ssd1327CmdLock, 0x12,
		ssd1327CmdDisplayOff,
		ssd1327CmdMultiplex, byte(d.height-1),
		ssd1327CmdStartLine, 0x00,
		ssd1327CmdOffset, 0x00,
		ssd1327CmdRemap, d.remap,
		ssd1327CmdFunctionA, 0x01,
		ssd1327CmdContrast, 0x7F,
		ssd1327CmdPhase, 0x74,
		ssd1327CmdClock, 0x00,
		ssd1327CmdGrayLinear,
		ssd1327CmdPrechargeV, 0x05,
		ssd1327CmdVcomh, 0x05,
		ssd1327CmdModeNormal); err != nil {
		return err
	}
	if err := d.Show(); err != nil { // the framebuffer is still zero: this is the RAM clear
		return err
	}
	if err := d.command(ssd1327CmdDisplayOn); err != nil {
		return err
	}
	time.Sleep(200 * time.Millisecond)
	return nil
}

// SSD1327Full is the SSD1327 OLED controller-driver — full interface.
//
// It extends SSD1327Minimal with drawing primitives, bitmaps, partial updates, contrast, sleep, invert / all-on
// tests, flip and remap, start line, offset, multiplex ratio, clock, phase length, second pre-charge,
// pre-charge voltage, VCOMH, gray table, VDD regulator, external VSL, GPIO, command lock, hardware horizontal
// scroll and raw commands.
type SSD1327Full struct {
	*SSD1327Minimal
}

// NewSSD1327Full creates the driver on an I2C connection and runs the initialisation sequence (arguments as
// for NewSSD1327Minimal).
func NewSSD1327Full(conn connection.Connection, width, height int, remap byte) (*SSD1327Full, error) {
	m, err := newSSD1327(&monoOLEDI2C{conn: conn}, width, height, remap)
	if err != nil {
		return nil, err
	}
	return &SSD1327Full{m}, nil
}

// NewSSD1327SpiFull creates the full driver on a 4-wire SPI display connection (see NewSSD1327SpiMinimal).
func NewSSD1327SpiFull(conn connection.DisplayConn, width, height int, remap byte) (*SSD1327Full, error) {
	m, err := newSSD1327(&monoOLEDSPI{conn: conn, chunk: SSD1327SPIChunk}, width, height, remap)
	if err != nil {
		return nil, err
	}
	return &SSD1327Full{m}, nil
}

// GetPixel returns a framebuffer pixel as a gray level 0..15; out-of-range coordinates read as 0.
func (d *SSD1327Full) GetPixel(x, y int) byte {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return 0
	}
	return d.fb[y*d.rowBytes+x>>1] >> (4 * uint(x&1)) & 0x0F
}

// Fill sets the whole framebuffer to a gray level 0..15.
func (d *SSD1327Full) Fill(gray byte) { d.Clear(gray) }

// DrawLine draws a Bresenham line into the framebuffer.
func (d *SSD1327Full) DrawLine(x0, y0, x1, y1 int, gray byte) {
	dx, dy := x1-x0, y1-y0
	if dx < 0 {
		dx = -dx
	}
	if dy < 0 {
		dy = -dy
	}
	dy = -dy
	sx, sy := 1, 1
	if x0 >= x1 {
		sx = -1
	}
	if y0 >= y1 {
		sy = -1
	}
	err := dx + dy
	for {
		d.SetPixel(x0, y0, gray)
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

// DrawRect draws a rectangle outline or a filled rectangle into the framebuffer.
func (d *SSD1327Full) DrawRect(x, y, w, h int, gray byte, fill bool) {
	if w <= 0 || h <= 0 {
		return
	}
	if fill {
		for yy := y; yy < y+h; yy++ {
			for xx := x; xx < x+w; xx++ {
				d.SetPixel(xx, yy, gray)
			}
		}
		return
	}
	d.DrawLine(x, y, x+w-1, y, gray)
	d.DrawLine(x, y+h-1, x+w-1, y+h-1, gray)
	d.DrawLine(x, y, x, y+h-1, gray)
	d.DrawLine(x+w-1, y, x+w-1, y+h-1, gray)
}

// Blit copies a 1-bit-per-pixel bitmap (row-major, MSB first, rows padded to whole bytes): 1 bits are drawn at
// gray, 0 bits are left unchanged. It returns ErrSSD1327Argument if data is shorter than the bitmap.
func (d *SSD1327Full) Blit(x, y int, data []byte, w, h int, gray byte) error {
	stride := (w + 7) / 8
	if w < 0 || h < 0 || len(data) < stride*h {
		return ErrSSD1327Argument
	}
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			if data[j*stride+i>>3]&(0x80>>uint(i&7)) != 0 {
				d.SetPixel(x+i, y+j, gray)
			}
		}
	}
	return nil
}

// BlitGray copies a 4-bit-per-pixel bitmap in RAM layout (two pixels per byte, low nibble first, rows padded to
// whole bytes). It returns ErrSSD1327Argument if data is shorter than the bitmap.
func (d *SSD1327Full) BlitGray(x, y int, data []byte, w, h int) error {
	stride := (w + 1) / 2
	if w < 0 || h < 0 || len(data) < stride*h {
		return ErrSSD1327Argument
	}
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			d.SetPixel(x+i, y+j, data[j*stride+i>>1]>>(4*uint(i&1))&0x0F)
		}
	}
	return nil
}

// ShowRegion writes only a window of the framebuffer (x and w are widened to even values).
func (d *SSD1327Full) ShowRegion(x, y, w, h int) error {
	x0 := x
	if x0 < 0 {
		x0 = 0
	}
	x0 &^= 1
	x1 := x + w
	if x1 > d.width {
		x1 = d.width
	}
	x1 = (x1 + 1) &^ 1
	y0, y1 := y, y+h
	if y0 < 0 {
		y0 = 0
	}
	if y1 > d.height {
		y1 = d.height
	}
	if x1 <= x0 || y1 <= y0 {
		return nil
	}
	if err := d.setWindow(x0>>1, x1>>1-1, y0, y1-1); err != nil {
		return err
	}
	out := make([]byte, 0, (x1-x0)/2*(y1-y0))
	for r := y0; r < y1; r++ {
		out = append(out, d.fb[r*d.rowBytes+x0>>1:r*d.rowBytes+x1>>1]...)
	}
	return d.bus.writeData(out)
}

// SetContrast sets the segment current, 0..255.
func (d *SSD1327Full) SetContrast(value byte) error { return d.command(ssd1327CmdContrast, value) }

// SetDisplay switches the display on or off (RAM kept).
func (d *SSD1327Full) SetDisplay(on bool) error {
	if on {
		return d.command(ssd1327CmdDisplayOn)
	}
	return d.command(ssd1327CmdDisplayOff)
}

// Sleep turns the display off and, when deep, the internal VDD regulator off (RAM kept but not accessible).
func (d *SSD1327Full) Sleep(deep bool) error {
	if err := d.command(ssd1327CmdDisplayOff); err != nil {
		return err
	}
	if deep {
		if err := d.command(ssd1327CmdFunctionA, 0x00); err != nil {
			return err
		}
		d.deep = true
	}
	return nil
}

// Wake leaves sleep: re-enables the VDD regulator if needed, turns the display on and waits 200 ms.
func (d *SSD1327Full) Wake() error {
	if d.deep {
		if err := d.command(ssd1327CmdFunctionA, 0x01); err != nil {
			return err
		}
		d.deep = false
		time.Sleep(time.Millisecond)
	}
	if err := d.command(ssd1327CmdDisplayOn); err != nil {
		return err
	}
	time.Sleep(200 * time.Millisecond)
	return nil
}

// SetInvert inverts the gray levels (GS0 <-> GS15).
func (d *SSD1327Full) SetInvert(on bool) error {
	if on {
		return d.command(0xA7)
	}
	return d.command(ssd1327CmdModeNormal)
}

// SetAllOn selects a test mode with the RAM kept: 0 normal, 1 all pixels GS15, 2 all pixels GS0.
func (d *SSD1327Full) SetAllOn(mode int) error {
	if mode < 0 || mode > 2 {
		return ErrSSD1327Argument
	}
	return d.command(byte(ssd1327CmdModeNormal + mode))
}

// SetFlip mirrors the picture through the re-map register (the framebuffer is unchanged): horizontal sets the
// column and nibble remap bits together (A[1:0] = 11), vertical sets the COM remap bit A[4].
func (d *SSD1327Full) SetFlip(horizontal, vertical bool) error {
	r := d.remap &^ 0x13
	if horizontal {
		r |= 0x03
	}
	if vertical {
		r |= 0x10
	}
	return d.SetRemap(r)
}

// SetRemap writes the raw re-map byte (0xA0); the framebuffer layout assumes horizontal address increment (A[2] = 0).
func (d *SSD1327Full) SetRemap(value byte) error {
	d.remap = value
	return d.command(ssd1327CmdRemap, value)
}

// SetStartLine sets the display start line (hardware vertical scroll), 0..127.
func (d *SSD1327Full) SetStartLine(line int) error {
	return d.command(ssd1327CmdStartLine, byte(line&0x7F))
}

// SetDisplayOffset sets the vertical display offset, 0..127.
func (d *SSD1327Full) SetDisplayOffset(offset int) error {
	return d.command(ssd1327CmdOffset, byte(offset&0x7F))
}

// SetMultiplex sets the multiplex ratio, 16..128.
func (d *SSD1327Full) SetMultiplex(ratio int) error {
	if ratio < 16 || ratio > 128 {
		return ErrSSD1327Argument
	}
	return d.command(ssd1327CmdMultiplex, byte(ratio-1))
}

// SetClock sets the front clock divider (1..16) and oscillator frequency (0..15, higher = faster).
func (d *SSD1327Full) SetClock(divide, osc int) error {
	if divide < 1 || divide > 16 || osc < 0 || osc > 15 {
		return ErrSSD1327Argument
	}
	return d.command(ssd1327CmdClock, byte(osc<<4|(divide-1)))
}

// SetPhaseLength sets the phase 1 and phase 2 lengths in DCLKs, 1..15 each.
func (d *SSD1327Full) SetPhaseLength(phase1, phase2 int) error {
	if phase1 < 1 || phase1 > 15 || phase2 < 1 || phase2 > 15 {
		return ErrSSD1327Argument
	}
	return d.command(ssd1327CmdPhase, byte(phase2<<4|phase1))
}

func (d *SSD1327Full) functionB() error {
	v := byte(0x60)
	if d.secondPrecharge {
		v |= 0x02
	}
	if d.extVSL {
		v |= 0x01
	}
	return d.command(ssd1327CmdFunctionB, v)
}

// SetSecondPrecharge enables or disables the second pre-charge and sets its period, 1..15 DCLKs.
func (d *SSD1327Full) SetSecondPrecharge(enable bool, period int) error {
	if period < 1 || period > 15 {
		return ErrSSD1327Argument
	}
	d.secondPrecharge = enable
	if err := d.functionB(); err != nil {
		return err
	}
	return d.command(ssd1327CmdPrecharge2, byte(period))
}

// SetPrechargeVoltage sets the pre-charge voltage level, 0..8.
func (d *SSD1327Full) SetPrechargeVoltage(value int) error {
	if value < 0 || value > 8 {
		return ErrSSD1327Argument
	}
	return d.command(ssd1327CmdPrechargeV, byte(value))
}

// SetVcomh sets the VCOMH deselect level, 0..7.
func (d *SSD1327Full) SetVcomh(value int) error {
	if value < 0 || value > 7 {
		return ErrSSD1327Argument
	}
	return d.command(ssd1327CmdVcomh, byte(value))
}

// SetGrayTable sets the gray-scale table (GS1..GS15 pulse widths, 15 values 1..63, strictly increasing), or
// restores the linear table when widths is nil. It returns ErrSSD1327Argument for an invalid table.
func (d *SSD1327Full) SetGrayTable(widths []byte) error {
	if widths == nil {
		return d.command(ssd1327CmdGrayLinear)
	}
	if len(widths) != 15 {
		return ErrSSD1327Argument
	}
	prev := byte(0)
	for _, w := range widths {
		if w <= prev || w > 63 {
			return ErrSSD1327Argument
		}
		prev = w
	}
	return d.command(append([]byte{ssd1327CmdGrayTable}, widths...)...)
}

// SetVddRegulator selects the internal VDD regulator (needs VCI > 2.6 V) or an external VDD.
func (d *SSD1327Full) SetVddRegulator(internal bool) error {
	v := byte(0)
	if internal {
		v = 1
	}
	return d.command(ssd1327CmdFunctionA, v)
}

// SetExternalVSL selects an external VSL.
func (d *SSD1327Full) SetExternalVSL(external bool) error {
	d.extVSL = external
	return d.functionB()
}

// SetGPIO sets the GPIO pins: 0 input disabled, 1 input enabled, 2 output low, 3 output high.
func (d *SSD1327Full) SetGPIO(mode int) error {
	if mode < 0 || mode > 3 {
		return ErrSSD1327Argument
	}
	return d.command(ssd1327CmdGPIO, byte(mode))
}

// SetCommandLock locks (0x16) or unlocks (0x12) the command interface.
func (d *SSD1327Full) SetCommandLock(lock bool) error {
	if lock {
		return d.command(ssd1327CmdLock, 0x16)
	}
	return d.command(ssd1327CmdLock, 0x12)
}

// SetScrollHorizontal configures the continuous horizontal scroll (one column per step); start it with
// ScrollStart. interval is the step interval code 0..7 (0 = 6 frames, 1 = 32, 2 = 64, 3 = 256, 4 = 3, 5 = 4,
// 6 = 5, 7 = 2 frames); rows are 0..127 and columns (bytes of two pixels) 0..63.
func (d *SSD1327Full) SetScrollHorizontal(right bool, startRow, endRow, interval, startCol, endCol int) error {
	if interval < 0 || interval > 7 {
		return ErrSSD1327Argument
	}
	cmd := byte(0x27)
	if right {
		cmd = 0x26
	}
	return d.command(cmd, 0x00, byte(startRow), byte(interval), byte(endRow), byte(startCol), byte(endCol), 0x00)
}

// ScrollStart activates the scroll (0x2F).
func (d *SSD1327Full) ScrollStart() error { return d.command(0x2F) }

// ScrollStop deactivates the scroll (0x2E) and rewrites the RAM from the framebuffer.
func (d *SSD1327Full) ScrollStop() error {
	if err := d.command(0x2E); err != nil {
		return err
	}
	return d.Show()
}

// SendCommand sends raw bytes as one command stream.
func (d *SSD1327Full) SendCommand(b ...byte) error { return d.command(b...) }
