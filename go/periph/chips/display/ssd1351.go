package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1351 panel geometry (128 x 128; 128 x 96 for the 1.27inch module).
const (
	SSD1351Width      = 128
	SSD1351Height     = 128
	SSD1351BufferSize = SSD1351Width * SSD1351Height * 2
)

// SSD1351 RGB565 colours.
const (
	SSD1351Black   uint16 = 0x0000
	SSD1351White   uint16 = 0xFFFF
	SSD1351Red     uint16 = 0xF800
	SSD1351Green   uint16 = 0x07E0
	SSD1351Blue    uint16 = 0x001F
	SSD1351Yellow  uint16 = 0xFFE0
	SSD1351Cyan    uint16 = 0x07FF
	SSD1351Magenta uint16 = 0xF81F
)

// SSD1351 display modes for SetDisplayMode.
const (
	SSD1351ModeOff     uint8 = 0xA4
	SSD1351ModeOn      uint8 = 0xA5
	SSD1351ModeNormal  uint8 = 0xA6
	SSD1351ModeInverse uint8 = 0xA7
)

const (
	ssd1351CmdColumn      uint8 = 0x15
	ssd1351CmdRow         uint8 = 0x75
	ssd1351CmdWriteRAM    uint8 = 0x5C
	ssd1351CmdRemap       uint8 = 0xA0
	ssd1351CmdStartLine   uint8 = 0xA1
	ssd1351CmdOffset      uint8 = 0xA2
	ssd1351CmdModeNormal  uint8 = 0xA6
	ssd1351CmdFunction    uint8 = 0xAB
	ssd1351CmdDisplayOff  uint8 = 0xAE
	ssd1351CmdDisplayOn   uint8 = 0xAF
	ssd1351CmdPhase       uint8 = 0xB1
	ssd1351CmdClock       uint8 = 0xB3
	ssd1351CmdVSL         uint8 = 0xB4
	ssd1351CmdGPIO        uint8 = 0xB5
	ssd1351CmdPrecharge2  uint8 = 0xB6
	ssd1351CmdGrayTable   uint8 = 0xB8
	ssd1351CmdGrayLinear  uint8 = 0xB9
	ssd1351CmdPrechargeV  uint8 = 0xBB
	ssd1351CmdVCOMH       uint8 = 0xBE
	ssd1351CmdContrast    uint8 = 0xC1
	ssd1351CmdMaster      uint8 = 0xC7
	ssd1351CmdMux         uint8 = 0xCA
	ssd1351CmdLock        uint8 = 0xFD
	ssd1351CmdScrollSetup uint8 = 0x96
	ssd1351CmdScrollStop  uint8 = 0x9E
	ssd1351CmdScrollStart uint8 = 0x9F
)

// ErrSSD1351Argument is returned for an out-of-range argument (invalid size or gray table).
var ErrSSD1351Argument = errors.New("ssd1351: invalid argument")

// SSD1351RGB packs 8-bit R, G, B into RGB565.
func SSD1351RGB(r, g, b uint8) uint16 {
	return uint16(r&0xF8)<<8 | uint16(g&0xFC)<<3 | uint16(b>>3)
}

// SSD1351Minimal drives an SSD1351 128 x 128 RGB OLED controller over 4-wire
// SPI (write-only).
//
// The picture is kept in a width x height RGB565 framebuffer (32 768 bytes at
// 128 x 128, high byte first) and sent to the display RAM by Show().
//
// The connection is a connection.DisplayConn with no BUSY pin (see
// specs/transport_display.md). Unlike the SSD1331 the SSD1351 takes command
// parameters with D/C# high, so the driver sends SendCommand(cmd, params) and
// writes RAM as SendCommand(0x5C, pixels). After reset the commands 0xA2,
// 0xB1, 0xB3, 0xBB and 0xBE are locked; the initialisation unlocks them.
type SSD1351Minimal struct {
	conn          connection.DisplayConn
	fb            []byte
	width, height int
	remap         uint8
	deep          bool
}

// NewSSD1351Minimal runs the initialisation sequence: hardware reset (100 ms
// settle), unlock, display off, multiplex height, start line and offset 0,
// re-map (0x44), linear gray table, contrast 8A 51 8A, master contrast 15,
// normal display, RAM cleared, display on, 200 ms wait. width is 1..128 and
// height 16..128 (96 for the 1.27inch module); remap 0x44 is the default.
func NewSSD1351Minimal(conn connection.DisplayConn, width, height int, remap uint8) (*SSD1351Minimal, error) {
	if width < 1 || width > 128 || height < 16 || height > 128 {
		return nil, ErrSSD1351Argument
	}
	d := &SSD1351Minimal{conn: conn, fb: make([]byte, width*height*2), width: width, height: height, remap: remap}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the visible columns.
func (d *SSD1351Minimal) Width() int { return d.width }

// Height returns the visible rows.
func (d *SSD1351Minimal) Height() int { return d.height }

// Clear fills the framebuffer with one RGB565 colour. The display is unchanged
// until Show().
func (d *SSD1351Minimal) Clear(color uint16) {
	hi, lo := byte(color>>8), byte(color)
	for i := 0; i < len(d.fb); i += 2 {
		d.fb[i] = hi
		d.fb[i+1] = lo
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
func (d *SSD1351Minimal) SetPixel(x, y int, color uint16) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	i := (y*d.width + x) * 2
	d.fb[i] = byte(color >> 8)
	d.fb[i+1] = byte(color)
}

// Show sends the whole framebuffer to the display RAM: the column and row
// windows, then one Write RAM (0x5C) command with the framebuffer.
func (d *SSD1351Minimal) Show() error {
	if err := d.window(0, 0, uint8(d.width-1), uint8(d.height-1)); err != nil {
		return err
	}
	return d.conn.SendCommand(ssd1351CmdWriteRAM, d.fb)
}

// DisplayOn switches the display on (0xAF); the RAM content is shown.
func (d *SSD1351Minimal) DisplayOn() error { return d.cmd(ssd1351CmdDisplayOn) }

// DisplayOff switches the display off (0xAE); the RAM content is kept.
func (d *SSD1351Minimal) DisplayOff() error { return d.cmd(ssd1351CmdDisplayOff) }

// cmd sends one command with its parameters (parameters with D/C# high).
func (d *SSD1351Minimal) cmd(command uint8, params ...uint8) error {
	return d.conn.SendCommand(command, params)
}

func (d *SSD1351Minimal) window(x0, y0, x1, y1 uint8) error {
	if err := d.cmd(ssd1351CmdColumn, x0, x1); err != nil {
		return err
	}
	return d.cmd(ssd1351CmdRow, y0, y1)
}

func (d *SSD1351Minimal) initSequence() error {
	if err := d.conn.Reset(); err != nil {
		return err
	}
	d.conn.Delay(100 * time.Millisecond)
	steps := [][]uint8{
		{ssd1351CmdLock, 0x12},
		{ssd1351CmdLock, 0xB1},
		{ssd1351CmdDisplayOff},
		{ssd1351CmdMux, uint8(d.height - 1)},
		{ssd1351CmdStartLine, 0x00},
		{ssd1351CmdOffset, 0x00},
		{ssd1351CmdRemap, d.remap},
		{ssd1351CmdGrayLinear},
		{ssd1351CmdContrast, 0x8A, 0x51, 0x8A},
		{ssd1351CmdMaster, 0x0F},
		{ssd1351CmdModeNormal},
	}
	for _, s := range steps {
		if err := d.cmd(s[0], s[1:]...); err != nil {
			return err
		}
	}
	if err := d.window(0, 0, 127, 127); err != nil {
		return err
	}
	zeros := make([]byte, 2048)
	if err := d.conn.SendCommand(ssd1351CmdWriteRAM, zeros); err != nil {
		return err
	}
	for i := 1; i < 16; i++ {
		if err := d.conn.SendData(zeros); err != nil {
			return err
		}
	}
	if err := d.cmd(ssd1351CmdDisplayOn); err != nil {
		return err
	}
	d.conn.Delay(200 * time.Millisecond)
	return nil
}

// SSD1351Full extends SSD1351Minimal with software drawing into the
// framebuffer (the chip has no drawing engine), partial transfers, per-colour
// and master contrast, display mode, re-map / flip / colour order, start line,
// offset, MUX ratio, clock, phase length, pre-charge, VCOMH, gray scale table,
// VSL source, VDD regulator, GPIO, command lock, hardware horizontal scrolling
// and sleep.
type SSD1351Full struct {
	*SSD1351Minimal
}

// NewSSD1351Full runs the initialisation sequence of NewSSD1351Minimal.
func NewSSD1351Full(conn connection.DisplayConn, width, height int, remap uint8) (*SSD1351Full, error) {
	m, err := NewSSD1351Minimal(conn, width, height, remap)
	if err != nil {
		return nil, err
	}
	return &SSD1351Full{SSD1351Minimal: m}, nil
}

// GetPixel returns the RGB565 colour of one framebuffer pixel (0 when out of range).
func (d *SSD1351Full) GetPixel(x, y int) uint16 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return 0
	}
	i := (y*d.width + x) * 2
	return uint16(d.fb[i])<<8 | uint16(d.fb[i+1])
}

// Fill sets the whole framebuffer to one colour (same as Clear).
func (d *SSD1351Full) Fill(color uint16) { d.Clear(color) }

func ssd1351Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *SSD1351Full) DrawLine(x0, y0, x1, y1 int, color uint16) {
	dx := ssd1351Abs(x1 - x0)
	dy := -ssd1351Abs(y1 - y0)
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

// DrawRect draws a rectangle outline or filled rectangle into the framebuffer.
func (d *SSD1351Full) DrawRect(x, y, w, h int, color uint16, fill bool) {
	if w <= 0 || h <= 0 {
		return
	}
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			if fill || i == 0 || j == 0 || i == w-1 || j == h-1 {
				d.SetPixel(x+i, y+j, color)
			}
		}
	}
}

// Blit copies a row-major w x h RGB565 bitmap (two bytes per pixel, high byte first) into the framebuffer.
func (d *SSD1351Full) Blit(x, y int, data []byte, w, h int) {
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			k := (j*w + i) * 2
			if k+1 < len(data) {
				d.SetPixel(x+i, y+j, uint16(data[k])<<8|uint16(data[k+1]))
			}
		}
	}
}

// ShowRegion sends only a rectangle of the framebuffer (one window, one Write
// RAM: the first row with the 0x5C command, the following rows as data). The
// region is clipped to the panel.
func (d *SSD1351Full) ShowRegion(x, y, w, h int) error {
	if x < 0 {
		w += x
		x = 0
	}
	if y < 0 {
		h += y
		y = 0
	}
	if x+w > d.width {
		w = d.width - x
	}
	if y+h > d.height {
		h = d.height - y
	}
	if w <= 0 || h <= 0 {
		return nil
	}
	if err := d.window(uint8(x), uint8(y), uint8(x+w-1), uint8(y+h-1)); err != nil {
		return err
	}
	for j := 0; j < h; j++ {
		start := ((y+j)*d.width + x) * 2
		row := d.fb[start : start+w*2]
		var err error
		if j == 0 {
			err = d.conn.SendCommand(ssd1351CmdWriteRAM, row)
		} else {
			err = d.conn.SendData(row)
		}
		if err != nil {
			return err
		}
	}
	return nil
}

// SetContrast sets the contrast currents of colour channels A, B, C (0xC1), 0..255.
func (d *SSD1351Full) SetContrast(a, b, c uint8) error { return d.cmd(ssd1351CmdContrast, a, b, c) }

// SetMasterContrast sets the master contrast (0xC7), n/16 for n = 1..16 (clamped).
func (d *SSD1351Full) SetMasterContrast(n int) error {
	if n < 1 {
		n = 1
	}
	if n > 16 {
		n = 16
	}
	return d.cmd(ssd1351CmdMaster, uint8(n-1))
}

// SetDisplayMode sets the display mode: SSD1351ModeOff, ModeOn, ModeNormal or ModeInverse.
func (d *SSD1351Full) SetDisplayMode(mode uint8) error { return d.cmd(mode) }

// SetRemap writes the raw re-map and colour depth byte (0xA0).
func (d *SSD1351Full) SetRemap(value uint8) error {
	d.remap = value
	return d.cmd(ssd1351CmdRemap, value)
}

// SetFlip mirrors horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4).
func (d *SSD1351Full) SetFlip(horizontal, vertical bool) error {
	r := d.remap &^ 0x12
	if horizontal {
		r |= 0x02
	}
	if vertical {
		r |= 0x10
	}
	return d.SetRemap(r)
}

// SetColorOrder selects the colour sequence (remap bit 2): true = C -> B -> A
// (RGB565 words on RGB panels), false = A -> B -> C.
func (d *SSD1351Full) SetColorOrder(bgr bool) error {
	r := d.remap &^ 0x04
	if bgr {
		r |= 0x04
	}
	return d.SetRemap(r)
}

// SetStartLine sets the RAM row shown at COM0 (0xA1), 0..127: hardware vertical scroll.
func (d *SSD1351Full) SetStartLine(line uint8) error { return d.cmd(ssd1351CmdStartLine, line&0x7F) }

// SetDisplayOffset sets the vertical shift by COM (0xA2), 0..127.
func (d *SSD1351Full) SetDisplayOffset(offset uint8) error {
	return d.cmd(ssd1351CmdOffset, offset&0x7F)
}

// SetMultiplex sets the multiplex ratio (0xCA), 16..128 (clamped).
func (d *SSD1351Full) SetMultiplex(ratio int) error {
	if ratio < 16 {
		ratio = 16
	}
	if ratio > 128 {
		ratio = 128
	}
	return d.cmd(ssd1351CmdMux, uint8(ratio-1))
}

// SetClock sets the clock divider code 0..10 (divide by 2^code) and oscillator 0..15 (0xB3).
func (d *SSD1351Full) SetClock(divideCode, osc uint8) error {
	return d.cmd(ssd1351CmdClock, (osc&0x0F)<<4|divideCode&0x0F)
}

// SetPhaseLength sets phase 1 (code 2..15) and phase 2 (code 3..15) lengths (0xB1).
func (d *SSD1351Full) SetPhaseLength(phase1, phase2 uint8) error {
	return d.cmd(ssd1351CmdPhase, (phase2&0x0F)<<4|phase1&0x0F)
}

// SetSecondPrecharge sets the second pre-charge period (0xB6), 1..15 DCLK.
func (d *SSD1351Full) SetSecondPrecharge(period uint8) error {
	return d.cmd(ssd1351CmdPrecharge2, period&0x0F)
}

// SetPrechargeVoltage sets the pre-charge voltage (0xBB), 0..31.
func (d *SSD1351Full) SetPrechargeVoltage(value uint8) error {
	return d.cmd(ssd1351CmdPrechargeV, value&0x1F)
}

// SetVcomh sets the VCOMH voltage (0xBE), 0..7.
func (d *SSD1351Full) SetVcomh(value uint8) error { return d.cmd(ssd1351CmdVCOMH, value&0x07) }

// SetGrayTable sets the 63-entry gray scale table (0xB8): values 0..180, each
// more than 1 above the previous one. It returns ErrSSD1351Argument otherwise.
func (d *SSD1351Full) SetGrayTable(settings []uint8) error {
	if len(settings) != 63 {
		return ErrSSD1351Argument
	}
	for i, s := range settings {
		if s > 180 || (i > 0 && int(s) <= int(settings[i-1])+1) {
			return ErrSSD1351Argument
		}
	}
	return d.cmd(ssd1351CmdGrayTable, settings...)
}

// SetGrayLinear restores the built-in linear gray scale table (0xB9).
func (d *SSD1351Full) SetGrayLinear() error { return d.cmd(ssd1351CmdGrayLinear) }

// SetVSL selects the segment low voltage source (0xB4): true = internal, false = external (reset).
func (d *SSD1351Full) SetVSL(internal bool) error {
	v := uint8(0xA0)
	if internal {
		v = 0xA2
	}
	return d.cmd(ssd1351CmdVSL, v, 0xB5, 0x55)
}

// SetVddRegulator selects the VDD regulator (0xAB): true = internal (reset), false = external VDD.
func (d *SSD1351Full) SetVddRegulator(internal bool) error {
	v := uint8(0)
	if internal {
		v = 1
	}
	return d.cmd(ssd1351CmdFunction, v)
}

// SetGPIO sets the GPIO0 and GPIO1 modes (0xB5), each 0..3.
func (d *SSD1351Full) SetGPIO(gpio0, gpio1 uint8) error {
	return d.cmd(ssd1351CmdGPIO, gpio0&3|(gpio1&3)<<2)
}

// SetCommandLock locks (true: everything but 0xFD is ignored) or unlocks (false) the command set (0xFD).
func (d *SSD1351Full) SetCommandLock(lock bool) error {
	v := uint8(0x12)
	if lock {
		v = 0x16
	}
	return d.cmd(ssd1351CmdLock, v)
}

// ScrollHorizontal sets up horizontal scrolling (0x96); start it with ScrollStart.
// right scrolls toward SEG127, columns per step 1..127, startRow, rows
// (startRow + rows <= 128), interval 1 = normal, 2 = slow, 3 = slowest.
func (d *SSD1351Full) ScrollHorizontal(right bool, columns, startRow, rows, interval uint8) error {
	a := columns & 0x7F
	if !right {
		a |= 0x80
	}
	return d.cmd(ssd1351CmdScrollSetup, a, startRow&0x7F, rows, 0x00, interval&3)
}

// ScrollStart starts the scroll configured with ScrollHorizontal (0x9F).
func (d *SSD1351Full) ScrollStart() error { return d.cmd(ssd1351CmdScrollStart) }

// ScrollStop stops scrolling (0x9E) and rewrites the RAM from the framebuffer, as the datasheet requires.
func (d *SSD1351Full) ScrollStop() error {
	if err := d.cmd(ssd1351CmdScrollStop); err != nil {
		return err
	}
	return d.Show()
}

// Sleep enters sleep (0xAE); with deep it also disables the internal VDD regulator (0xAB).
func (d *SSD1351Full) Sleep(deep bool) error {
	if err := d.cmd(ssd1351CmdDisplayOff); err != nil {
		return err
	}
	if deep {
		if err := d.cmd(ssd1351CmdFunction, 0); err != nil {
			return err
		}
		d.deep = true
	}
	return nil
}

// Wake leaves sleep: re-enables the regulator if deep-slept (1 ms), display on (0xAF), 200 ms wait.
func (d *SSD1351Full) Wake() error {
	if d.deep {
		if err := d.cmd(ssd1351CmdFunction, 1); err != nil {
			return err
		}
		d.conn.Delay(time.Millisecond)
		d.deep = false
	}
	if err := d.cmd(ssd1351CmdDisplayOn); err != nil {
		return err
	}
	d.conn.Delay(200 * time.Millisecond)
	return nil
}

// SendCommand sends any command with parameters (parameters with D/C# high).
func (d *SSD1351Full) SendCommand(command uint8, params ...uint8) error {
	return d.cmd(command, params...)
}
