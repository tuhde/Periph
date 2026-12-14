package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// RGB565 colours of the colour TFT drivers.
const (
	TFTBlack   uint16 = 0x0000
	TFTWhite   uint16 = 0xFFFF
	TFTRed     uint16 = 0xF800
	TFTGreen   uint16 = 0x07E0
	TFTBlue    uint16 = 0x001F
	TFTYellow  uint16 = 0xFFE0
	TFTCyan    uint16 = 0x07FF
	TFTMagenta uint16 = 0xF81F
)

// TFTColor565 packs 8-bit R, G, B into RGB565.
func TFTColor565(r, g, b uint8) uint16 {
	return uint16(r&0xF8)<<8 | uint16(g&0xFC)<<3 | uint16(b>>3)
}

const (
	dcsSWRESET uint8 = 0x01
	dcsSLPIN   uint8 = 0x10
	dcsSLPOUT  uint8 = 0x11
	dcsPTLON   uint8 = 0x12
	dcsNORON   uint8 = 0x13
	dcsINVOFF  uint8 = 0x20
	dcsINVON   uint8 = 0x21
	dcsGAMSET  uint8 = 0x26
	dcsDISPOFF uint8 = 0x28
	dcsDISPON  uint8 = 0x29
	dcsCASET   uint8 = 0x2A
	dcsRASET   uint8 = 0x2B
	dcsRAMWR   uint8 = 0x2C
	dcsPTLAR   uint8 = 0x30
	dcsVSCRDEF uint8 = 0x33
	dcsTEOFF   uint8 = 0x34
	dcsTEON    uint8 = 0x35
	dcsMADCTL  uint8 = 0x36
	dcsVSCSAD  uint8 = 0x37
	dcsIDMOFF  uint8 = 0x38
	dcsIDMON   uint8 = 0x39
	dcsCOLMOD  uint8 = 0x3A
	dcsRDID1   uint8 = 0xDA
)

var dcsRotationBits = [4]byte{0x00, 0x60, 0xC0, 0xA0}

var (
	// ErrTFTSize is returned when the panel does not fit into the controller RAM.
	ErrTFTSize = errors.New("mipi dcs tft: panel does not fit the controller RAM")
	// ErrTFTArgument is returned for an out-of-range argument.
	ErrTFTArgument = errors.New("mipi dcs tft: invalid argument")
)

// mipiTFTConfig holds the constants of one controller.
type mipiTFTConfig struct {
	ramWidth, ramHeight int
	format              connection.PixelFormat
	colmod              byte
	resetWait           time.Duration
	swresetWait         time.Duration
	slpoutWait          time.Duration
	slpinWait           time.Duration
}

// mipiTFTPanel is the panel geometry and initial settings at rotation 0.
type mipiTFTPanel struct {
	width, height    int
	xOffset, yOffset int
	rotation         int
	invert, bgr      bool
	// mirrorX flips the MX bit in every rotation; only for panels centred on the RAM width.
	mirrorX bool
}

// MIPITFTMinimal is the minimal interface shared by the colour TFT controllers
// of the MIPI DCS command family (see specs/display/mipi_dcs_tft.md). Chip
// drivers embed it; it is not used on its own.
//
// There is no framebuffer: every drawing call writes straight to display RAM
// through an address window.
type MIPITFTMinimal struct {
	conn          connection.DisplayConn
	config        mipiTFTConfig
	panel         mipiTFTPanel
	width, height int
	col, row      int
	scrollTop     int
	scrollRows    int
}

// newMIPITFT validates the geometry and runs the initialisation sequence;
// initExtra sends the chip's vendor commands.
func newMIPITFT(conn connection.DisplayConn, config mipiTFTConfig, panel mipiTFTPanel, initExtra func(connection.DisplayConn) error) (*MIPITFTMinimal, error) {
	if panel.width < 1 || panel.height < 1 || panel.xOffset < 0 || panel.yOffset < 0 ||
		panel.xOffset+panel.width > config.ramWidth || panel.yOffset+panel.height > config.ramHeight {
		return nil, ErrTFTSize
	}
	if panel.mirrorX && 2*panel.xOffset+panel.width != config.ramWidth {
		return nil, ErrTFTSize
	}
	if panel.rotation < 0 || panel.rotation > 3 {
		return nil, ErrTFTArgument
	}
	d := &MIPITFTMinimal{conn: conn, config: config, panel: panel}
	d.applyRotation(panel.rotation)
	inversion := dcsINVOFF
	if panel.invert {
		inversion = dcsINVON
	}
	steps := []func() error{
		func() error { return conn.SetBacklight(false) },
		conn.Reset,
		func() error { conn.Delay(config.resetWait); return nil },
		func() error { return conn.SendCommand(dcsSWRESET, nil) },
		func() error { conn.Delay(config.swresetWait); return nil },
		func() error { return conn.SendCommand(dcsSLPOUT, nil) },
		func() error { conn.Delay(config.slpoutWait); return nil },
		func() error { return conn.SendCommand(dcsCOLMOD, []byte{config.colmod}) },
		d.sendMADCTL,
		func() error { return conn.SendCommand(inversion, nil) },
		func() error { return initExtra(conn) },
		func() error { return conn.SendCommand(dcsNORON, nil) },
		func() error { return d.Fill(TFTBlack) },
		func() error { return conn.SendCommand(dcsDISPON, nil) },
		func() error { return conn.SetBacklight(true) },
	}
	for _, step := range steps {
		if err := step(); err != nil {
			return nil, err
		}
	}
	return d, nil
}

func (d *MIPITFTMinimal) applyRotation(rotation int) {
	p := d.panel
	restX := d.config.ramWidth - p.width - p.xOffset
	restY := d.config.ramHeight - p.height - p.yOffset
	d.panel.rotation = rotation
	switch rotation {
	case 0:
		d.width, d.height, d.col, d.row = p.width, p.height, p.xOffset, p.yOffset
	case 1:
		d.width, d.height, d.col, d.row = p.height, p.width, p.yOffset, restX
	case 2:
		d.width, d.height, d.col, d.row = p.width, p.height, restX, restY
	default:
		d.width, d.height, d.col, d.row = p.height, p.width, restY, p.xOffset
	}
}

func (d *MIPITFTMinimal) sendMADCTL() error {
	value := dcsRotationBits[d.panel.rotation]
	if d.panel.mirrorX {
		value ^= 0x40
	}
	if d.panel.bgr {
		value |= 0x08
	}
	return d.conn.SendCommand(dcsMADCTL, []byte{value})
}

// command16 sends a command with 16-bit big-endian parameters.
func (d *MIPITFTMinimal) command16(cmd uint8, values ...int) error {
	params := make([]byte, 0, 6)
	for _, v := range values {
		params = append(params, byte(v>>8), byte(v))
	}
	return d.conn.SendCommand(cmd, params)
}

func (d *MIPITFTMinimal) setWindow(x, y, w, h int) error {
	if err := d.command16(dcsCASET, x+d.col, x+d.col+w-1); err != nil {
		return err
	}
	return d.command16(dcsRASET, y+d.row, y+d.row+h-1)
}

// clip intersects a rectangle with the screen; ok is false when nothing is left.
func (d *MIPITFTMinimal) clip(x, y, w, h int) (cx, cy, cw, ch int, ok bool) {
	if w <= 0 || h <= 0 {
		return 0, 0, 0, 0, false
	}
	x1, y1 := min(x+w, d.width), min(y+h, d.height)
	cx, cy = max(x, 0), max(y, 0)
	return cx, cy, x1 - cx, y1 - cy, x1 > cx && y1 > cy
}

// memoryWrite runs send inside a RAMWR write window and always closes it.
func (d *MIPITFTMinimal) memoryWrite(send func() error) error {
	if err := d.conn.BeginWrite(dcsRAMWR); err != nil {
		return err
	}
	err := send()
	if endErr := d.conn.EndWrite(); err == nil {
		err = endErr
	}
	return err
}

// Width returns the logical width at the current rotation.
func (d *MIPITFTMinimal) Width() int { return d.width }

// Height returns the logical height at the current rotation.
func (d *MIPITFTMinimal) Height() int { return d.height }

// Fill fills the whole screen with one RGB565 colour.
func (d *MIPITFTMinimal) Fill(color uint16) error { return d.FillRect(0, 0, d.width, d.height, color) }

// FillRect fills a rectangle, clipped to the screen; nothing is sent if it is off screen.
func (d *MIPITFTMinimal) FillRect(x, y, w, h int, color uint16) error {
	x, y, w, h, ok := d.clip(x, y, w, h)
	if !ok {
		return nil
	}
	if err := d.setWindow(x, y, w, h); err != nil {
		return err
	}
	return d.memoryWrite(func() error { return d.conn.SendFill(color, w*h, d.config.format) })
}

// DrawPixel sets one pixel; ignored outside the screen.
func (d *MIPITFTMinimal) DrawPixel(x, y int, color uint16) error {
	return d.FillRect(x, y, 1, 1, color)
}

// Blit copies an RGB565 big-endian byte bitmap of w x h pixels to the screen,
// clipped to the screen. It returns ErrTFTArgument if data is too short.
func (d *MIPITFTMinimal) Blit(x, y, w, h int, data []byte) error {
	return d.blit(x, y, w, h, len(data)/2, func(from, to int) error {
		return d.conn.SendPixels(data[2*from:2*to], d.config.format)
	})
}

// Blit16 is Blit for a bitmap of 16-bit RGB565 values.
func (d *MIPITFTMinimal) Blit16(x, y, w, h int, pixels []uint16) error {
	return d.blit(x, y, w, h, len(pixels), func(from, to int) error {
		return d.conn.SendPixels16(pixels[from:to], d.config.format)
	})
}

func (d *MIPITFTMinimal) blit(x, y, w, h, pixels int, send func(from, to int) error) error {
	if w <= 0 || h <= 0 {
		return nil
	}
	if int64(pixels) < int64(w)*int64(h) {
		return ErrTFTArgument
	}
	cx, cy, cw, ch, ok := d.clip(x, y, w, h)
	if !ok {
		return nil
	}
	if err := d.setWindow(cx, cy, cw, ch); err != nil {
		return err
	}
	skipX, skipY := cx-x, cy-y
	return d.memoryWrite(func() error {
		if cw == w {
			return send(skipY*w, (skipY+ch)*w)
		}
		for row := skipY; row < skipY+ch; row++ {
			start := row*w + skipX
			if err := send(start, start+cw); err != nil {
				return err
			}
		}
		return nil
	})
}

// DisplayOn switches the display on (DISPON).
func (d *MIPITFTMinimal) DisplayOn() error { return d.conn.SendCommand(dcsDISPON, nil) }

// DisplayOff blanks the display (DISPOFF); the RAM content is kept.
func (d *MIPITFTMinimal) DisplayOff() error { return d.conn.SendCommand(dcsDISPOFF, nil) }

// SetBacklight switches the module backlight (no effect without a BL pin on the connection).
func (d *MIPITFTMinimal) SetBacklight(on bool) error { return d.conn.SetBacklight(on) }

// MIPITFTFull holds the generic Full operations of a MIPI DCS TFT. Chip Full
// drivers embed it next to their Minimal type.
type MIPITFTFull struct {
	t *MIPITFTMinimal
}

// SetRotation changes the orientation, 0..3 clockwise quarter turns. The screen is not redrawn.
func (f MIPITFTFull) SetRotation(rotation int) error {
	if rotation < 0 || rotation > 3 {
		return ErrTFTArgument
	}
	f.t.applyRotation(rotation)
	return f.t.sendMADCTL()
}

// SetColorOrder selects a blue-green-red (true) or red-green-blue colour filter.
func (f MIPITFTFull) SetColorOrder(bgr bool) error {
	f.t.panel.bgr = bgr
	return f.t.sendMADCTL()
}

// SetInversion sets the raw controller inversion state (INVON or INVOFF).
func (f MIPITFTFull) SetInversion(on bool) error {
	if on {
		return f.SendCommand(dcsINVON, nil)
	}
	return f.SendCommand(dcsINVOFF, nil)
}

// DrawHLine draws a horizontal line of length pixels starting at (x, y).
func (f MIPITFTFull) DrawHLine(x, y, length int, color uint16) error {
	return f.t.FillRect(x, y, length, 1, color)
}

// DrawVLine draws a vertical line of length pixels starting at (x, y).
func (f MIPITFTFull) DrawVLine(x, y, length int, color uint16) error {
	return f.t.FillRect(x, y, 1, length, color)
}

// DrawLine draws a Bresenham line; horizontal and vertical runs are sent as one window.
func (f MIPITFTFull) DrawLine(x0, y0, x1, y1 int, color uint16) error {
	abs := func(v int) int { return max(v, -v) }
	dx, dy := abs(x1-x0), -abs(y1-y0)
	sx, sy := -1, -1
	if x0 < x1 {
		sx = 1
	}
	if y0 < y1 {
		sy = 1
	}
	xMajor := dx >= -dy
	err := dx + dy
	x, y, runX, runY := x0, y0, x0, y0
	for {
		done := x == x1 && y == y1
		nx, ny := x, y
		if !done {
			e2 := 2 * err
			if e2 >= dy {
				err += dy
				nx += sx
			}
			if e2 <= dx {
				err += dx
				ny += sy
			}
		}
		if done || (xMajor && ny != y) || (!xMajor && nx != x) {
			if e := f.t.FillRect(min(runX, x), min(runY, y), abs(x-runX)+1, abs(y-runY)+1, color); e != nil {
				return e
			}
			runX, runY = nx, ny
		}
		if done {
			return nil
		}
		x, y = nx, ny
	}
}

// DrawRect draws a one-pixel rectangle outline, or a filled rectangle when fill is true.
func (f MIPITFTFull) DrawRect(x, y, w, h int, color uint16, fill bool) error {
	if fill {
		return f.t.FillRect(x, y, w, h, color)
	}
	if w <= 0 || h <= 0 {
		return nil
	}
	if err := f.t.FillRect(x, y, w, 1, color); err != nil {
		return err
	}
	if h > 1 {
		if err := f.t.FillRect(x, y+h-1, w, 1, color); err != nil {
			return err
		}
	}
	if h > 2 {
		if err := f.t.FillRect(x, y+1, 1, h-2, color); err != nil {
			return err
		}
		if w > 1 {
			return f.t.FillRect(x+w-1, y+1, 1, h-2, color)
		}
	}
	return nil
}

// BeginPixels sets the window and opens a memory write; no other driver call
// is allowed until EndPixels. The window must lie inside the screen.
func (f MIPITFTFull) BeginPixels(x, y, w, h int) error {
	if x < 0 || y < 0 || w < 1 || h < 1 || x > f.t.width-w || y > f.t.height-h {
		return ErrTFTArgument
	}
	if err := f.t.setWindow(x, y, w, h); err != nil {
		return err
	}
	return f.t.conn.BeginWrite(dcsRAMWR)
}

// WritePixels appends big-endian RGB565 bytes to the open memory write.
func (f MIPITFTFull) WritePixels(data []byte) error {
	return f.t.conn.SendPixels(data, f.t.config.format)
}

// WritePixels16 appends 16-bit RGB565 values to the open memory write.
func (f MIPITFTFull) WritePixels16(pixels []uint16) error {
	return f.t.conn.SendPixels16(pixels, f.t.config.format)
}

// EndPixels closes the memory write opened by BeginPixels.
func (f MIPITFTFull) EndPixels() error { return f.t.conn.EndWrite() }

// SetScrollArea defines top and bottom fixed rows; the rows between them
// scroll. Only in rotation 0.
func (f MIPITFTFull) SetScrollArea(top, bottom int) error {
	t := f.t
	if t.panel.rotation != 0 || top < 0 || bottom < 0 || top+bottom >= t.height {
		return ErrTFTArgument
	}
	t.scrollTop, t.scrollRows = top, t.height-top-bottom
	tfa := t.panel.yOffset + top
	return t.command16(dcsVSCRDEF, tfa, t.scrollRows, t.config.ramHeight-tfa-t.scrollRows)
}

// Scroll scrolls the scroll area by offset rows (wraps). Only in rotation 0.
func (f MIPITFTFull) Scroll(offset int) error {
	t := f.t
	if t.panel.rotation != 0 {
		return ErrTFTArgument
	}
	rows := t.scrollRows
	if rows == 0 {
		rows = t.height
	}
	return t.command16(dcsVSCSAD, t.panel.yOffset+t.scrollTop+((offset%rows)+rows)%rows)
}

// ScrollOff leaves scroll mode.
func (f MIPITFTFull) ScrollOff() error {
	if err := f.SendCommand(dcsNORON, nil); err != nil {
		return err
	}
	return f.t.command16(dcsVSCSAD, 0)
}

// SetPartialArea shows only panel rows firstRow..lastRow. Only in rotation 0.
func (f MIPITFTFull) SetPartialArea(firstRow, lastRow int) error {
	t := f.t
	if t.panel.rotation != 0 || firstRow < 0 || firstRow > lastRow || lastRow >= t.height {
		return ErrTFTArgument
	}
	if err := t.command16(dcsPTLAR, t.panel.yOffset+firstRow, t.panel.yOffset+lastRow); err != nil {
		return err
	}
	return f.SendCommand(dcsPTLON, nil)
}

// PartialOff returns to normal display mode.
func (f MIPITFTFull) PartialOff() error { return f.SendCommand(dcsNORON, nil) }

// SetIdle switches idle mode (8 colours) on or off.
func (f MIPITFTFull) SetIdle(on bool) error {
	if on {
		return f.SendCommand(dcsIDMON, nil)
	}
	return f.SendCommand(dcsIDMOFF, nil)
}

// SetTearing controls the tearing-effect output; hblank also pulses on every H-blank.
func (f MIPITFTFull) SetTearing(on, hblank bool) error {
	if !on {
		return f.SendCommand(dcsTEOFF, nil)
	}
	mode := byte(0)
	if hblank {
		mode = 1
	}
	return f.SendCommand(dcsTEON, []byte{mode})
}

// SetGammaCurve selects built-in gamma curve 1..4.
func (f MIPITFTFull) SetGammaCurve(curve int) error {
	if curve < 1 || curve > 4 {
		return ErrTFTArgument
	}
	return f.SendCommand(dcsGAMSET, []byte{1 << (curve - 1)})
}

// Sleep switches the backlight and display off and enters sleep mode.
func (f MIPITFTFull) Sleep() error {
	if err := f.t.conn.SetBacklight(false); err != nil {
		return err
	}
	if err := f.SendCommand(dcsDISPOFF, nil); err != nil {
		return err
	}
	if err := f.SendCommand(dcsSLPIN, nil); err != nil {
		return err
	}
	f.t.conn.Delay(f.t.config.slpinWait)
	return nil
}

// Wake leaves sleep mode and switches display and backlight on.
func (f MIPITFTFull) Wake() error {
	if err := f.SendCommand(dcsSLPOUT, nil); err != nil {
		return err
	}
	f.t.conn.Delay(f.t.config.slpoutWait)
	if err := f.SendCommand(dcsDISPON, nil); err != nil {
		return err
	}
	return f.t.conn.SetBacklight(true)
}

// ReadID reads the identification bytes RDID1..RDID3 (needs a half-duplex wire mode).
func (f MIPITFTFull) ReadID() ([3]byte, error) {
	var id [3]byte
	for i := range id {
		if err := f.SendCommand(dcsRDID1+uint8(i), nil); err != nil {
			return id, err
		}
		b, err := f.t.conn.ReadData(1)
		if err != nil {
			return id, err
		}
		id[i] = b[0]
	}
	return id, nil
}

// SendCommand sends a raw command with parameter bytes (escape hatch).
func (f MIPITFTFull) SendCommand(cmd byte, params []byte) error {
	return f.t.conn.SendCommand(cmd, params)
}
