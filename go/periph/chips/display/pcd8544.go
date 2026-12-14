package display

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCD8544 geometry.
const (
	// PCD8544Width and PCD8544Height are the display dimensions in pixels.
	PCD8544Width  = 84
	PCD8544Height = 48
	// pcd8544Pages is the number of 8-pixel banks.
	pcd8544Pages = 6
)

// ErrPCD8544Argument is returned for a setting or buffer argument that is out of range.
var ErrPCD8544Argument = errors.New("pcd8544: argument out of range")

const (
	pcd8544CmdFunction  = 0x20 // | PD<<2 | V<<1 | H
	pcd8544CmdExtended  = 0x21 // function set with H = 1
	pcd8544CmdPowerDown = 0x24 // function set with PD = 1
	pcd8544CmdBlank     = 0x08
	pcd8544CmdAllOn     = 0x09
	pcd8544CmdNormal    = 0x0C
	pcd8544CmdInverse   = 0x0D
	pcd8544CmdTemp      = 0x04 // | TC (H = 1)
	pcd8544CmdBias      = 0x10 // | BS (H = 1)
	pcd8544CmdVOP       = 0x80 // | VOP (H = 1)
	pcd8544CmdY         = 0x40 // | bank (H = 0)
	pcd8544CmdX         = 0x80 // | column (H = 0)
)

// PCD8544Config holds the constructor settings of the PCD8544 drivers. Start from
// DefaultPCD8544Config and change fields.
type PCD8544Config struct {
	Contrast        int // LCD voltage VOP, 0..90
	Bias            int // bias system BS, 0..7
	TempCoefficient int // VLCD temperature coefficient, 0..3
}

// DefaultPCD8544Config returns VOP 60 (about 6.7 V, common module practice), bias 3 (1/8) and
// temperature coefficient 0.
func DefaultPCD8544Config() PCD8544Config {
	return PCD8544Config{Contrast: 60, Bias: 3}
}

// PCD8544Minimal is the PCD8544 48 x 84 monochrome LCD controller-driver (Nokia 3310 / 5110 displays) —
// minimal interface.
//
// 4-wire SPI only: mode 0, at most 4 MHz, on a display connection (CS = SCE, D/C, RES). The chip cannot be
// read, so initialisation cannot detect a missing display.
//
// All drawing goes into a 504-byte framebuffer (6 banks of 84 columns, bit 0 = top pixel of the bank); Show
// sends it to the display RAM. A blank screen usually means that the contrast (LCD voltage VOP) is too low, a
// solid black one that it is too high; adjust the contrast first, then the bias. VLCD = 3.06 V + VOP * 0.06 V.
type PCD8544Minimal struct {
	bus       monoOLEDBus
	contrast  byte
	bias      byte
	tc        byte
	displayOn bool
	invert    bool
	allOn     bool
	canvas    *monoFramebuffer
}

// NewPCD8544Minimal creates the driver on a 4-wire SPI display connection and initialises the panel. cfg is
// usually DefaultPCD8544Config(). It returns ErrPCD8544Argument for a setting out of range.
func NewPCD8544Minimal(conn connection.DisplayConn, cfg PCD8544Config) (*PCD8544Minimal, error) {
	if cfg.Contrast < 0 || cfg.Contrast > 90 || cfg.Bias < 0 || cfg.Bias > 7 ||
		cfg.TempCoefficient < 0 || cfg.TempCoefficient > 3 {
		return nil, ErrPCD8544Argument
	}
	d := &PCD8544Minimal{
		bus: &monoOLEDSPI{conn: conn, chunk: PCD8544Width}, contrast: byte(cfg.Contrast), bias: byte(cfg.Bias),
		tc: byte(cfg.TempCoefficient), displayOn: true, canvas: newMonoFramebuffer(PCD8544Width, PCD8544Height),
	}
	if err := d.bus.hardwareReset(); err != nil {
		return nil, err
	}
	if err := d.sendSettings(); err != nil {
		return nil, err
	}
	if err := d.writeBlank(); err != nil {
		return nil, err
	}
	if err := d.command(pcd8544CmdNormal); err != nil {
		return nil, err
	}
	return d, nil
}

// Clear zeroes the framebuffer. Call Show to update the panel.
func (d *PCD8544Minimal) Clear() { d.canvas.fill(false) }

// SetPixel sets or clears one pixel in the framebuffer. Out-of-range coordinates are ignored.
func (d *PCD8544Minimal) SetPixel(x, y int, on bool) { d.canvas.setPixel(x, y, on) }

// Show writes the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes).
func (d *PCD8544Minimal) Show() error {
	if err := d.setAddress(0); err != nil {
		return err
	}
	return d.bus.writeData(d.canvas.data)
}

// ---- internals ------------------------------------------------------------------------------

func (d *PCD8544Minimal) command(b ...byte) error { return d.bus.writeCommands(b) }

func (d *PCD8544Minimal) sendSettings() error {
	return d.command(pcd8544CmdExtended, pcd8544CmdTemp|d.tc, pcd8544CmdBias|d.bias, pcd8544CmdVOP|d.contrast,
		pcd8544CmdFunction)
}

func (d *PCD8544Minimal) setAddress(page int) error {
	return d.command(byte(pcd8544CmdY|page), pcd8544CmdX)
}

func (d *PCD8544Minimal) writeBlank() error {
	if err := d.setAddress(0); err != nil {
		return err
	}
	return d.bus.writeData(make([]byte, PCD8544Width*pcd8544Pages))
}

// mode is the display control byte of the cached state: blank wins over all-on, which wins over inverse.
func (d *PCD8544Minimal) mode() byte {
	switch {
	case !d.displayOn:
		return pcd8544CmdBlank
	case d.allOn:
		return pcd8544CmdAllOn
	case d.invert:
		return pcd8544CmdInverse
	}
	return pcd8544CmdNormal
}

// PCD8544Full is the full PCD8544 driver: PCD8544Minimal plus drawing primitives, contrast and drive
// settings, display modes, power-down, refresh and raw commands. Every setting sent is cached, because
// nothing can be read back.
type PCD8544Full struct {
	*PCD8544Minimal
}

// NewPCD8544Full creates the driver; see NewPCD8544Minimal.
func NewPCD8544Full(conn connection.DisplayConn, cfg PCD8544Config) (*PCD8544Full, error) {
	m, err := NewPCD8544Minimal(conn, cfg)
	if err != nil {
		return nil, err
	}
	return &PCD8544Full{m}, nil
}

// ---- framebuffer ----------------------------------------------------------------------------

// GetPixel returns a framebuffer pixel; out-of-range coordinates read as false.
func (d *PCD8544Full) GetPixel(x, y int) bool { return d.canvas.getPixel(x, y) }

// Fill sets (or clears) the whole framebuffer.
func (d *PCD8544Full) Fill(on bool) { d.canvas.fill(on) }

// DrawLine draws a Bresenham line into the framebuffer.
func (d *PCD8544Full) DrawLine(x0, y0, x1, y1 int, on bool) { d.canvas.drawLine(x0, y0, x1, y1, on) }

// DrawRect draws a rectangle outline or a filled rectangle into the framebuffer.
func (d *PCD8544Full) DrawRect(x, y, w, h int, on, fill bool) {
	d.canvas.drawRect(x, y, w, h, on, fill)
}

// Blit copies a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, bank row by bank
// row. y must be a multiple of 8, otherwise ErrPCD8544Argument is returned.
func (d *PCD8544Full) Blit(x, y int, columns []byte, heightPages int) error {
	if d.canvas.blit(x, y, columns, heightPages) != nil {
		return ErrPCD8544Argument
	}
	return nil
}

// ShowPage writes one framebuffer bank (0..5) to the display RAM; other values are ignored.
func (d *PCD8544Full) ShowPage(page int) error {
	if page < 0 || page >= pcd8544Pages {
		return nil
	}
	if err := d.setAddress(page); err != nil {
		return err
	}
	return d.bus.writeData(d.canvas.page(page))
}

// ---- LCD drive ------------------------------------------------------------------------------

func (d *PCD8544Full) extended(value byte) error {
	return d.command(pcd8544CmdExtended, value, pcd8544CmdFunction)
}

// SetContrast sets the LCD voltage VOP, 0..90 (90 gives 8.46 V; 0 switches the generator off).
func (d *PCD8544Full) SetContrast(value int) error {
	if value < 0 || value > 90 {
		return ErrPCD8544Argument
	}
	d.contrast = byte(value)
	return d.extended(pcd8544CmdVOP | d.contrast)
}

// SetBias sets the bias system BS, 0..7, giving 1/(11 - BS) bias.
func (d *PCD8544Full) SetBias(bias int) error {
	if bias < 0 || bias > 7 {
		return ErrPCD8544Argument
	}
	d.bias = byte(bias)
	return d.extended(pcd8544CmdBias | d.bias)
}

// SetTempCoefficient sets the VLCD temperature coefficient, 0..3 (about 1, 9, 17 and 24 mV/K).
func (d *PCD8544Full) SetTempCoefficient(tc int) error {
	if tc < 0 || tc > 3 {
		return ErrPCD8544Argument
	}
	d.tc = byte(tc)
	return d.extended(pcd8544CmdTemp | d.tc)
}

// ---- display control ------------------------------------------------------------------------

// SetDisplay blanks the display, or restores the normal, inverse or all-on mode (RAM is kept).
func (d *PCD8544Full) SetDisplay(on bool) error {
	d.displayOn = on
	return d.command(d.mode())
}

// SetInvert inverts the image without changing RAM. While off or all-on only the cached state changes.
func (d *PCD8544Full) SetInvert(on bool) error {
	d.invert = on
	if d.displayOn && !d.allOn {
		return d.command(d.mode())
	}
	return nil
}

// SetAllOn forces all segments on (RAM unchanged). While the display is off only the cached state changes.
func (d *PCD8544Full) SetAllOn(on bool) error {
	d.allOn = on
	if d.displayOn {
		return d.command(d.mode())
	}
	return nil
}

// ---- power, maintenance and raw commands ----------------------------------------------------

// Sleep blanks the display, zeroes the RAM (the framebuffer is kept) and enters power-down.
func (d *PCD8544Full) Sleep() error {
	if err := d.command(pcd8544CmdBlank); err != nil {
		return err
	}
	if err := d.writeBlank(); err != nil {
		return err
	}
	return d.command(pcd8544CmdPowerDown)
}

// Wake leaves power-down, rewrites the RAM from the framebuffer and restores the display mode.
func (d *PCD8544Full) Wake() error {
	if err := d.command(pcd8544CmdFunction); err != nil {
		return err
	}
	if err := d.Show(); err != nil {
		return err
	}
	return d.command(d.mode())
}

// Refresh resets the chip and resends every cached setting, the picture and the display mode.
func (d *PCD8544Full) Refresh() error {
	if err := d.bus.hardwareReset(); err != nil {
		return err
	}
	if err := d.sendSettings(); err != nil {
		return err
	}
	if err := d.Show(); err != nil {
		return err
	}
	return d.command(d.mode())
}

// SendCommand sends raw command bytes. The caller must leave the basic instruction set (H = 0) selected.
func (d *PCD8544Full) SendCommand(b ...byte) error { return d.command(b...) }
