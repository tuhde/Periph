package display

import (
	"errors"
	"math"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ST7565 geometry and transfer limits.
const (
	// ST7565Width and ST7565Height are the maximum dimensions of the driven RAM (132 columns x 64 rows).
	ST7565Width  = 132
	ST7565Height = 64
	// ST7565SPIChunk is the largest data write in bytes on the SPI transport (one page).
	ST7565SPIChunk = 132
	// st7565IconPage is the RAM page of the icon line.
	st7565IconPage = 8
)

// ErrST7565Argument is returned for a setting, position or buffer argument that is out of range.
var ErrST7565Argument = errors.New("st7565: argument out of range")

const (
	st7565CmdColLo     = 0x00 // | column[3:0]
	st7565CmdColHi     = 0x10 // | column[7:4]
	st7565CmdRatio     = 0x20 // | RR
	st7565CmdPower     = 0x28 // | booster<<2 | regulator<<1 | follower
	st7565CmdStartLine = 0x40 // | line
	st7565CmdVolume    = 0x81 // + EV
	st7565CmdSeg       = 0xA0 // | reversed
	st7565CmdBias      = 0xA2 // | (1 for 1/7)
	st7565CmdAllOn     = 0xA4 // | on
	st7565CmdInvert    = 0xA6 // | on
	st7565CmdDisplay   = 0xAE // | on
	st7565CmdPage      = 0xB0 // | page
	st7565CmdCom       = 0xC0 // | reversed<<3
	st7565CmdReset     = 0xE2
	st7565CmdBooster   = 0xF8 // + level
)

// ST7565Config holds the constructor settings of the ST7565 / ST7567 drivers. Start from
// DefaultST7565Config or DefaultST7567Config and change fields.
type ST7565Config struct {
	Width           int     // visible columns, 1..132
	Height          int     // rows, a multiple of 8, 8..64
	ColumnOffset    int     // first SEG output wired to the panel; ColumnOffset+Width at most 132
	Bias            int     // LCD bias, 7 (1/7) or 9 (1/9)
	RegulationRatio float64 // voltage regulator resistor ratio, 3.0..6.5 in steps of 0.5
	Contrast        int     // electronic volume, 0..63
	Booster         int     // booster level: 4, 5 or 6 (ST7565), 4 or 5 (ST7567)
	SegReverse      bool    // reverse the SEG direction
	ComReverse      bool    // reverse the COM direction
}

// DefaultST7565Config returns the defaults of the ST7565 (DOGM128, top view).
func DefaultST7565Config() ST7565Config {
	return ST7565Config{
		Width: 128, Height: 64, ColumnOffset: 4, Bias: 9, RegulationRatio: 6.5, Contrast: 22, Booster: 4,
		ComReverse: true,
	}
}

// DefaultST7567Config returns the defaults of the ST7567.
func DefaultST7567Config() ST7565Config {
	c := DefaultST7565Config()
	c.ColumnOffset, c.RegulationRatio, c.Contrast = 0, 5.0, 32
	return c
}

// st7565RatioCode converts a regulation ratio to RR.
func st7565RatioCode(ratio float64) (byte, bool) {
	steps := (ratio - 3.0) * 2
	whole := math.Round(steps)
	if !(ratio >= 3.0 && ratio <= 6.5) || math.Abs(steps-whole) > 0.001 {
		return 0, false
	}
	return byte(whole), true
}

func st7565BoosterCode(level int, st7567 bool) (byte, bool) {
	switch {
	case level == 4:
		return 0x00, true
	case level == 5:
		return 0x01, true
	case level == 6 && !st7567:
		return 0x03, true
	}
	return 0, false
}

// ST7565Minimal is the ST7565 132 x 65 monochrome dot-matrix LCD controller-driver — minimal interface.
//
// Drives a monochrome LCD (typically 128 x 64, e.g. EA DOGM128 or Mini12864) over 4-wire SPI: mode 0, up to
// 4 MHz is safe at every supply voltage, on a display connection (CS, D/C = A0, RES = RSTB, no BUSY). The chip
// cannot be read, so initialisation cannot detect a missing display.
//
// All drawing goes into a framebuffer of width * height / 8 bytes (page-major, bit 0 = top pixel of the page);
// Show sends it page by page. The LCD drive voltage is V0 = ratio * (99 + contrast) / 162 * 2.1 V; a blank or
// solid black screen usually means that these two values or the bias do not suit the panel.
type ST7565Minimal struct {
	bus        monoOLEDBus
	st7567     bool
	width      int
	height     int
	pages      int
	offset     int
	bias       int
	rr         byte
	contrast   byte
	booster    byte
	segReverse bool
	comReverse bool
	mx         bool
	my         bool
	startLine  byte
	invert     bool
	allOn      bool
	displayOn  bool
	sleeping   bool
	power      byte
	nLine      int
	highPower  bool
	canvas     *monoFramebuffer
}

// NewST7565Minimal creates the driver on a 4-wire SPI display connection and initialises the panel (about
// 100 ms). cfg is usually DefaultST7565Config(). It returns ErrST7565Argument for a setting out of range.
func NewST7565Minimal(conn connection.DisplayConn, cfg ST7565Config) (*ST7565Minimal, error) {
	return newST7565(&monoOLEDSPI{conn: conn, chunk: ST7565SPIChunk}, cfg, false)
}

func newST7565(bus monoOLEDBus, cfg ST7565Config, st7567 bool) (*ST7565Minimal, error) {
	rr, ratioOK := st7565RatioCode(cfg.RegulationRatio)
	booster, boosterOK := st7565BoosterCode(cfg.Booster, st7567)
	if !ratioOK || !boosterOK ||
		cfg.Width < 1 || cfg.Width > ST7565Width ||
		cfg.Height < 8 || cfg.Height > ST7565Height || cfg.Height%8 != 0 ||
		cfg.ColumnOffset < 0 || cfg.ColumnOffset+cfg.Width > ST7565Width ||
		(cfg.Bias != 7 && cfg.Bias != 9) ||
		cfg.Contrast < 0 || cfg.Contrast > 63 {
		return nil, ErrST7565Argument
	}
	d := &ST7565Minimal{
		bus: bus, st7567: st7567, width: cfg.Width, height: cfg.Height, pages: cfg.Height / 8,
		offset: cfg.ColumnOffset, bias: cfg.Bias, rr: rr, contrast: byte(cfg.Contrast), booster: booster,
		segReverse: cfg.SegReverse, comReverse: cfg.ComReverse, mx: cfg.SegReverse, my: cfg.ComReverse,
		power: 0x07, canvas: newMonoFramebuffer(cfg.Width, cfg.Height),
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the visible columns of the framebuffer.
func (d *ST7565Minimal) Width() int { return d.width }

// Height returns the rows of the framebuffer.
func (d *ST7565Minimal) Height() int { return d.height }

// Clear zeroes the framebuffer. Call Show to update the panel.
func (d *ST7565Minimal) Clear() { d.canvas.fill(false) }

// SetPixel sets or clears one pixel in the framebuffer. Out-of-range coordinates are ignored.
func (d *ST7565Minimal) SetPixel(x, y int, on bool) { d.canvas.setPixel(x, y, on) }

// Show writes the whole framebuffer to the display RAM (page + column command, then width data bytes per page).
func (d *ST7565Minimal) Show() error {
	for page := 0; page < d.pages; page++ {
		if err := d.showPage(page); err != nil {
			return err
		}
	}
	return nil
}

// ---- internals ------------------------------------------------------------------------------

func (d *ST7565Minimal) command(b ...byte) error { return d.bus.writeCommands(b) }

func st7565Bit(b bool) byte {
	if b {
		return 1
	}
	return 0
}

func (d *ST7565Minimal) ramColumn() int {
	if d.mx {
		return ST7565Width - d.width - d.offset
	}
	return d.offset
}

func (d *ST7565Minimal) writePage(page, column int, data []byte) error {
	if err := d.command(byte(st7565CmdPage|page), byte(st7565CmdColHi|column>>4), byte(st7565CmdColLo|column&0x0F)); err != nil {
		return err
	}
	return d.bus.writeData(data)
}

func (d *ST7565Minimal) showPage(page int) error {
	return d.writePage(page, d.ramColumn(), d.canvas.page(page))
}

// settings returns the cached settings as one command stream, without display on/off and power control.
func (d *ST7565Minimal) settings() []byte {
	return []byte{
		st7565CmdBias | st7565Bit(d.bias == 7),
		st7565CmdSeg | st7565Bit(d.mx),
		st7565CmdCom | st7565Bit(d.my)<<3,
		st7565CmdStartLine | d.startLine,
		st7565CmdInvert | st7565Bit(d.invert),
		st7565CmdAllOn | st7565Bit(d.allOn || d.sleeping),
		st7565CmdBooster, d.booster,
		st7565CmdRatio | d.rr,
		st7565CmdVolume, d.contrast,
	}
}

// initSequence is reset, setup stream, power circuits, 100 ms, RAM clear, display on.
func (d *ST7565Minimal) initSequence() error {
	if d.bus.canRead() { // I2C: no reset line
		if err := d.command(st7565CmdReset); err != nil {
			return err
		}
	} else {
		if err := d.bus.hardwareReset(); err != nil {
			return err
		}
		time.Sleep(time.Millisecond)
	}
	if err := d.command(append([]byte{st7565CmdDisplay}, d.settings()...)...); err != nil {
		return err
	}
	if err := d.command(st7565CmdPower|0x04, st7565CmdPower|0x06, st7565CmdPower|0x07); err != nil {
		return err
	}
	time.Sleep(100 * time.Millisecond)
	blank := make([]byte, ST7565Width)
	for page := 0; page <= st7565IconPage; page++ {
		if err := d.writePage(page, 0, blank); err != nil {
			return err
		}
	}
	d.displayOn = true
	return d.command(st7565CmdDisplay | 1)
}

// ST7565Full is the ST7565 LCD controller-driver — full interface.
//
// It extends ST7565Minimal with drawing primitives, the icon line, contrast and drive settings, power control,
// sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting sent is
// cached, because nothing can be read back.
type ST7565Full struct {
	*ST7565Minimal
}

// NewST7565Full creates the full driver on a 4-wire SPI display connection (see NewST7565Minimal).
func NewST7565Full(conn connection.DisplayConn, cfg ST7565Config) (*ST7565Full, error) {
	m, err := NewST7565Minimal(conn, cfg)
	if err != nil {
		return nil, err
	}
	return &ST7565Full{m}, nil
}

// GetPixel returns a framebuffer pixel; out-of-range coordinates read as false.
func (d *ST7565Full) GetPixel(x, y int) bool { return d.canvas.getPixel(x, y) }

// Fill sets (or clears) the whole framebuffer.
func (d *ST7565Full) Fill(on bool) { d.canvas.fill(on) }

// DrawLine draws a Bresenham line into the framebuffer.
func (d *ST7565Full) DrawLine(x0, y0, x1, y1 int, on bool) { d.canvas.drawLine(x0, y0, x1, y1, on) }

// DrawRect draws a rectangle outline or a filled rectangle into the framebuffer.
func (d *ST7565Full) DrawRect(x, y, w, h int, on, fill bool) { d.canvas.drawRect(x, y, w, h, on, fill) }

// Blit copies a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer. columns holds
// heightPages groups of columns, page by page. The bitmap is clipped to the framebuffer; y must be a multiple
// of 8, else ErrST7565Argument.
func (d *ST7565Full) Blit(x, y int, columns []byte, heightPages int) error {
	if d.canvas.blit(x, y, columns, heightPages) != nil {
		return ErrST7565Argument
	}
	return nil
}

// ShowPage writes one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
func (d *ST7565Full) ShowPage(page int) error {
	if page < 0 || page >= d.pages {
		return nil
	}
	return d.showPage(page)
}

// WriteIcons writes the icon line (RAM page 8) at the same column mapping as Show. columns must hold Width
// bytes; bit 0 of each is used.
func (d *ST7565Full) WriteIcons(columns []byte) error {
	if len(columns) != d.width {
		return ErrST7565Argument
	}
	line := make([]byte, len(columns))
	for i, b := range columns {
		line[i] = b & 0x01
	}
	return d.writePage(st7565IconPage, d.ramColumn(), line)
}

// SetContrast sets the electronic volume (fine contrast), 0..63. Note that the OLED drivers use 0..255.
func (d *ST7565Full) SetContrast(value uint8) error {
	if value > 63 {
		return ErrST7565Argument
	}
	d.contrast = value
	return d.command(st7565CmdVolume, value)
}

// SetRegulationRatio sets the regulator resistor ratio (coarse contrast), 3.0..6.5 in steps of 0.5.
func (d *ST7565Full) SetRegulationRatio(ratio float64) error {
	rr, ok := st7565RatioCode(ratio)
	if !ok {
		return ErrST7565Argument
	}
	d.rr = rr
	return d.command(st7565CmdRatio | rr)
}

// SetBias sets the LCD bias, 7 (1/7) or 9 (1/9).
func (d *ST7565Full) SetBias(bias int) error {
	if bias != 7 && bias != 9 {
		return ErrST7565Argument
	}
	d.bias = bias
	return d.command(st7565CmdBias | st7565Bit(bias == 7))
}

// SetBooster sets the booster level: ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5.
func (d *ST7565Full) SetBooster(level int) error {
	code, ok := st7565BoosterCode(level, d.st7567)
	if !ok {
		return ErrST7565Argument
	}
	d.booster = code
	return d.command(st7565CmdBooster, code)
}

// SetPower switches the internal booster, regulator and follower, for external LCD supplies.
func (d *ST7565Full) SetPower(booster, regulator, follower bool) error {
	d.power = st7565Bit(booster)<<2 | st7565Bit(regulator)<<1 | st7565Bit(follower)
	return d.command(st7565CmdPower | d.power)
}

// SetDisplay switches the display on or off (RAM and settings are kept).
func (d *ST7565Full) SetDisplay(on bool) error {
	d.displayOn = on
	return d.command(st7565CmdDisplay | st7565Bit(on))
}

// Sleep enters power save (display off, then all pixels on). Allow 250 ms before removing power.
func (d *ST7565Full) Sleep() error {
	d.displayOn, d.sleeping = false, true
	return d.command(st7565CmdDisplay, st7565CmdAllOn|1)
}

// Wake leaves power save, switches the display on and waits 100 ms for the LCD voltage.
func (d *ST7565Full) Wake() error {
	d.displayOn, d.sleeping = true, false
	if err := d.command(st7565CmdAllOn|st7565Bit(d.allOn), st7565CmdDisplay|1); err != nil {
		return err
	}
	time.Sleep(100 * time.Millisecond)
	return nil
}

// SetInvert inverts the displayed image without changing RAM.
func (d *ST7565Full) SetInvert(on bool) error {
	d.invert = on
	return d.command(st7565CmdInvert | st7565Bit(on))
}

// SetAllOn forces all pixels on (RAM unchanged).
func (d *ST7565Full) SetAllOn(on bool) error {
	d.allOn = on
	return d.command(st7565CmdAllOn | st7565Bit(on))
}

// SetFlip mirrors columns and/or rows relative to the constructor orientation, then rewrites the picture
// (changing the SEG direction only affects data written afterwards). The icon line is not rewritten.
func (d *ST7565Full) SetFlip(horizontal, vertical bool) error {
	d.mx = d.segReverse != horizontal
	d.my = d.comReverse != vertical
	if err := d.command(st7565CmdSeg|st7565Bit(d.mx), st7565CmdCom|st7565Bit(d.my)<<3); err != nil {
		return err
	}
	return d.Show()
}

// SetStartLine sets the RAM line shown at COM0 (hardware vertical scroll), 0..63.
func (d *ST7565Full) SetStartLine(line uint8) error {
	d.startLine = line & 0x3F
	return d.command(st7565CmdStartLine | d.startLine)
}

// Refresh is the datasheet-recommended periodic refresh: software reset, every cached setting and power
// control, then the picture.
func (d *ST7565Full) Refresh() error {
	if err := d.command(st7565CmdReset); err != nil {
		return err
	}
	if err := d.command(d.settings()...); err != nil {
		return err
	}
	if d.nLine != 0 {
		if err := d.command(0x85, byte(d.nLine-1)); err != nil {
			return err
		}
	}
	if d.highPower {
		if err := d.command(0xFF, 0x6B, 0xFE); err != nil {
			return err
		}
	}
	if err := d.command(st7565CmdPower | d.power); err != nil {
		return err
	}
	if err := d.Show(); err != nil {
		return err
	}
	return d.command(st7565CmdDisplay | st7565Bit(d.displayOn))
}

// SendCommand sends raw bytes as one command stream.
func (d *ST7565Full) SendCommand(b ...byte) error { return d.command(b...) }

// ST7567Minimal is the ST7567 LCD controller-driver — minimal interface: ST7565Minimal with the ST7567
// booster levels, over I2C (ST7567A / ST7567S only, address 0x3C..0x3F, modules usually 0x3F) or SPI.
// I2C has no reset line: initialisation starts with a software reset.
type ST7567Minimal struct {
	*ST7565Minimal
}

// NewST7567Minimal creates the driver on an I2C connection and initialises the panel (about 100 ms). cfg is
// usually DefaultST7567Config().
func NewST7567Minimal(conn connection.Connection, cfg ST7565Config) (*ST7567Minimal, error) {
	return newST7567Minimal(&monoOLEDI2C{conn: conn}, cfg)
}

// NewST7567SpiMinimal creates the driver on a 4-wire SPI display connection (see NewST7565Minimal).
func NewST7567SpiMinimal(conn connection.DisplayConn, cfg ST7565Config) (*ST7567Minimal, error) {
	return newST7567Minimal(&monoOLEDSPI{conn: conn, chunk: ST7565SPIChunk}, cfg)
}

func newST7567Minimal(bus monoOLEDBus, cfg ST7565Config) (*ST7567Minimal, error) {
	m, err := newST7565(bus, cfg, true)
	if err != nil {
		return nil, err
	}
	return &ST7567Minimal{m}, nil
}

// ST7567Full is the ST7567 LCD controller-driver — full interface: every ST7565Full method plus SetNLine and
// SetHighPower, which only the ST7567A silicon has.
type ST7567Full struct {
	*ST7565Full
}

// NewST7567Full creates the full driver on an I2C connection (see NewST7567Minimal).
func NewST7567Full(conn connection.Connection, cfg ST7565Config) (*ST7567Full, error) {
	return newST7567Full(&monoOLEDI2C{conn: conn}, cfg)
}

// NewST7567SpiFull creates the full driver on a 4-wire SPI display connection (see NewST7565Minimal).
func NewST7567SpiFull(conn connection.DisplayConn, cfg ST7565Config) (*ST7567Full, error) {
	return newST7567Full(&monoOLEDSPI{conn: conn, chunk: ST7565SPIChunk}, cfg)
}

func newST7567Full(bus monoOLEDBus, cfg ST7565Config) (*ST7567Full, error) {
	m, err := newST7565(bus, cfg, true)
	if err != nil {
		return nil, err
	}
	return &ST7567Full{&ST7565Full{m}}, nil
}

// SetNLine sets N-line inversion over 1..32 lines, 0 = frame inversion (ST7567A only).
func (d *ST7567Full) SetNLine(lines int) error {
	if lines < 0 || lines > 32 {
		return ErrST7565Argument
	}
	d.nLine = lines
	if lines > 0 {
		return d.command(0x85, byte(lines-1))
	}
	return d.command(0x84)
}

// SetHighPower switches the high-power mode through the extension command set (ST7567A only).
func (d *ST7567Full) SetHighPower(on bool) error {
	d.highPower = on
	if on {
		return d.command(0xFF, 0x6B, 0xFE)
	}
	return d.command(0xFF, 0x64, 0xFE)
}
