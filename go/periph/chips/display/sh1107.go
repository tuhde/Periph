package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SH1107 geometry and transfer limits.
const (
	// SH1107Width and SH1107Height are the maximum dimensions of the SH1107 RAM (128 columns x 128 rows).
	SH1107Width  = 128
	SH1107Height = 128
	// SH1107I2CChunk is the largest I2C write in bytes including the control byte (the 32-byte limit of some I2C layers).
	SH1107I2CChunk = 32
	// SH1107SPIChunk is the largest data write in bytes on the SPI transport (one page).
	SH1107SPIChunk = 128
)

// ErrSH1107Argument is returned for a size, position or buffer argument that is out of range.
var ErrSH1107Argument = errors.New("sh1107: argument out of range")

// ErrSH1107Unsupported is returned by ReadStatus and ReadPage on the 4-wire SPI interface, which is write-only.
var ErrSH1107Unsupported = errors.New("sh1107: the SPI interface is write-only")

const (
	sh1107CmdColLo      = 0x00
	sh1107CmdColHi      = 0x10
	sh1107CmdAddressing = 0x20
	sh1107CmdStartLine  = 0xDC
	sh1107CmdContrast   = 0x81
	sh1107CmdSegRemap   = 0xA0
	sh1107CmdAllOn      = 0xA4
	sh1107CmdInvert     = 0xA6
	sh1107CmdMultiplex  = 0xA8
	sh1107CmdDCDC       = 0xAD
	sh1107CmdDisplay    = 0xAE
	sh1107CmdPage       = 0xB0
	sh1107CmdScan       = 0xC0
	sh1107CmdOffset     = 0xD3
	sh1107CmdClock      = 0xD5
	sh1107CmdPrecharge  = 0xD9
	sh1107CmdVcom       = 0xDB
)

// SH1107Minimal is the SH1107 128 x 128 OLED controller-driver — minimal interface.
//
// Drives a monochrome SH1107 OLED panel (typically a 1.5" 128 x 128 module) over I2C at 0x3C (SA0 = VSS)
// or 0x3D (SA0 = VDD1). The chip has 128 RAM columns and 16 pages, so there is no column offset.
//
// All drawing goes into a framebuffer of width * height / 8 bytes (page-major, bit 0 = top pixel of the
// page); Show sends it page by page (page addressing) or column by column (vertical addressing, see
// SH1107Full.SetAddressingMode). The initialisation follows the datasheet power-on flow: setup stream with
// the display off, DC-DC configured, RAM cleared, display on + 100 ms.
type SH1107Minimal struct {
	bus      monoOLEDBus
	width    int
	height   int
	pages    int
	vertical bool
	dcdc     bool
	adc      byte
	scan     byte
	canvas   *monoFramebuffer
}

// NewSH1107Minimal creates the driver on an I2C connection and runs the initialisation sequence (about 150 ms).
//
// conn is the connection at 0x3C or 0x3D. width is 1..128 and height a multiple of 8, 8..128 (pass 0 for the
// default 128). internalDCDC
// selects the internal charge pump (false: external VPP). It returns ErrSH1107Argument for bad arguments.
func NewSH1107Minimal(conn connection.Connection, width, height int, internalDCDC bool) (*SH1107Minimal, error) {
	return newSH1107(&monoOLEDI2C{conn: conn}, width, height, internalDCDC)
}

// NewSH1107SpiMinimal creates the driver on a 4-wire SPI display connection (CS, D/C = A0, RES optional, no
// BUSY; SPI mode 0, up to 2 MHz; chip strapped IM0 = IM1 = IM2 = 0). Every command byte, including
// arguments, is sent with D/C low; RAM data with D/C high. SPI cannot read: ReadStatus / ReadPage of the
// full driver return ErrSH1107Unsupported. Arguments as for NewSH1107Minimal.
func NewSH1107SpiMinimal(conn connection.DisplayConn, width, height int, internalDCDC bool) (*SH1107Minimal, error) {
	return newSH1107(&monoOLEDSPI{conn: conn, chunk: SH1107SPIChunk}, width, height, internalDCDC)
}

func newSH1107(bus monoOLEDBus, width, height int, internalDCDC bool) (*SH1107Minimal, error) {
	if width == 0 {
		width = 128
	}
	if height == 0 {
		height = SH1107Height
	}
	if width < 1 || width > SH1107Width || height < 8 || height > SH1107Height || height%8 != 0 {
		return nil, ErrSH1107Argument
	}
	d := &SH1107Minimal{
		bus: bus, width: width, height: height, pages: height / 8,
		dcdc: internalDCDC, canvas: newMonoFramebuffer(width, height),
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the visible columns of the framebuffer.
func (d *SH1107Minimal) Width() int { return d.width }

// Height returns the rows of the framebuffer.
func (d *SH1107Minimal) Height() int { return d.height }

// Clear zeroes the framebuffer. Call Show to update the panel.
func (d *SH1107Minimal) Clear() {
	d.canvas.fill(false)
}

// SetPixel sets or clears one pixel in the framebuffer. Out-of-range coordinates are ignored.
func (d *SH1107Minimal) SetPixel(x, y int, on bool) {
	d.canvas.setPixel(x, y, on)
}

// Show writes the whole framebuffer to the display RAM (page addressing: page + column command, then width
// data bytes per page; vertical addressing: a column command per column, then that column's height / 8 bytes).
func (d *SH1107Minimal) Show() error {
	if d.vertical {
		return d.showVertical()
	}
	for page := 0; page < d.pages; page++ {
		if err := d.showPage(page); err != nil {
			return err
		}
	}
	return nil
}

// ---- internals ------------------------------------------------------------------------------

func (d *SH1107Minimal) command(b ...byte) error { return d.bus.writeCommands(b) }

func sh1107Address(page, column int) []byte {
	return []byte{byte(sh1107CmdPage | page&0x0F), byte(sh1107CmdColLo | column&0x0F), byte(sh1107CmdColHi | (column>>4)&0x0F)}
}

func (d *SH1107Minimal) showVertical() error {
	cols := d.canvas.transposed()
	for x := 0; x < d.width; x++ {
		if err := d.bus.writeCommands(sh1107Address(0, x)); err != nil {
			return err
		}
		if err := d.bus.writeData(cols[x*d.pages : (x+1)*d.pages]); err != nil {
			return err
		}
	}
	return nil
}

func (d *SH1107Minimal) showPage(page int) error {
	if err := d.bus.writeCommands(sh1107Address(page, 0)); err != nil {
		return err
	}
	return d.bus.writeData(d.canvas.page(page))
}

// initSequence is the datasheet power-on flow: setup stream, DC-DC, RAM clear, display on.
func (d *SH1107Minimal) initSequence() error {
	if err := d.bus.hardwareReset(); err != nil {
		return err
	}
	time.Sleep(time.Millisecond)
	if err := d.command(sh1107CmdDisplay,
		sh1107CmdClock, 0x50,
		sh1107CmdMultiplex, byte(d.height-1),
		sh1107CmdOffset, 0x00,
		sh1107CmdStartLine, 0x00,
		sh1107CmdSegRemap|d.adc,
		sh1107CmdScan|d.scan<<3,
		sh1107CmdContrast, 0x80,
		sh1107CmdPrecharge, 0x22,
		sh1107CmdVcom, 0x35,
		sh1107CmdAddressing,
		sh1107CmdAllOn,
		sh1107CmdInvert); err != nil {
		return err
	}
	dcdc := byte(0x80)
	if d.dcdc {
		dcdc = 0x81
	}
	if err := d.command(sh1107CmdDCDC, dcdc); err != nil {
		return err
	}
	blank := make([]byte, SH1107Width)
	for page := 0; page < SH1107Height/8; page++ {
		if err := d.bus.writeCommands(sh1107Address(page, 0)); err != nil {
			return err
		}
		if err := d.bus.writeData(blank); err != nil {
			return err
		}
	}
	if err := d.command(sh1107CmdDisplay | 1); err != nil {
		return err
	}
	time.Sleep(100 * time.Millisecond)
	return nil
}

// SH1107Full is the SH1107 OLED controller-driver — full interface.
//
// It extends SH1107Minimal with drawing primitives, contrast, sleep, invert, all-on test, flip, hardware
// scroll (display start line), display offset, multiplex ratio, clock / oscillator, pre-charge, COM
// configuration, VCOM level, pump voltage, DC-DC control, status and RAM reads (I2C only) and raw commands.
type SH1107Full struct {
	*SH1107Minimal
}

// NewSH1107Full creates the driver on an I2C connection and runs the initialisation sequence (arguments as
// for NewSH1107Minimal).
func NewSH1107Full(conn connection.Connection, width, height int, internalDCDC bool) (*SH1107Full, error) {
	m, err := newSH1107(&monoOLEDI2C{conn: conn}, width, height, internalDCDC)
	if err != nil {
		return nil, err
	}
	return &SH1107Full{m}, nil
}

// NewSH1107SpiFull creates the full driver on a 4-wire SPI display connection (see NewSH1107SpiMinimal).
func NewSH1107SpiFull(conn connection.DisplayConn, width, height int, internalDCDC bool) (*SH1107Full, error) {
	m, err := newSH1107(&monoOLEDSPI{conn: conn, chunk: SH1107SPIChunk}, width, height, internalDCDC)
	if err != nil {
		return nil, err
	}
	return &SH1107Full{m}, nil
}

// GetPixel returns a framebuffer pixel; out-of-range coordinates read as false.
func (d *SH1107Full) GetPixel(x, y int) bool {
	return d.canvas.getPixel(x, y)
}

// Fill sets (or clears) the whole framebuffer.
func (d *SH1107Full) Fill(on bool) {
	d.canvas.fill(on)
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *SH1107Full) DrawLine(x0, y0, x1, y1 int, on bool) {
	d.canvas.drawLine(x0, y0, x1, y1, on)
}

// DrawRect draws a rectangle outline or a filled rectangle into the framebuffer.
func (d *SH1107Full) DrawRect(x, y, w, h int, on, fill bool) {
	d.canvas.drawRect(x, y, w, h, on, fill)
}

// Blit copies a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer. columns holds
// heightPages groups of columns, page by page: byte p*n+c is column c of page row p (n = len(columns) /
// heightPages). The bitmap is clipped to the framebuffer; y must be a multiple of 8, else ErrSH1107Argument.
func (d *SH1107Full) Blit(x, y int, columns []byte, heightPages int) error {
	if d.canvas.blit(x, y, columns, heightPages) != nil {
		return ErrSH1107Argument
	}
	return nil
}

// ShowPage writes one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
func (d *SH1107Full) ShowPage(page int) error {
	if page < 0 || page >= d.pages || d.vertical {
		return nil
	}
	return d.showPage(page)
}

// SetContrast sets the segment output current (contrast), 0..255 (reset 0x80).
func (d *SH1107Full) SetContrast(value uint8) error { return d.command(sh1107CmdContrast, value) }

func sh1107Bit(b bool) byte {
	if b {
		return 1
	}
	return 0
}

// SetDisplay switches the display on or off (RAM and settings are kept).
func (d *SH1107Full) SetDisplay(on bool) error { return d.command(sh1107CmdDisplay | sh1107Bit(on)) }

// Sleep turns the display off; the DC-DC stops, RAM and settings are kept and stay writable.
func (d *SH1107Full) Sleep() error { return d.SetDisplay(false) }

// Wake turns the display on and waits 100 ms for VPP when the internal DC-DC is used.
func (d *SH1107Full) Wake() error {
	if err := d.SetDisplay(true); err != nil {
		return err
	}
	if d.dcdc {
		time.Sleep(100 * time.Millisecond)
	} else {
		time.Sleep(50 * time.Millisecond)
	}
	return nil
}

// SetInvert inverts the displayed image without changing RAM.
func (d *SH1107Full) SetInvert(on bool) error { return d.command(sh1107CmdInvert | sh1107Bit(on)) }

// SetAllOn forces all pixels on (test mode, RAM unchanged).
func (d *SH1107Full) SetAllOn(on bool) error { return d.command(sh1107CmdAllOn | sh1107Bit(on)) }

// SetFlip mirrors the columns (segment re-map, ADC) and/or rows (COM scan direction); the framebuffer is unchanged.
func (d *SH1107Full) SetFlip(horizontal, vertical bool) error {
	d.adc = sh1107Bit(horizontal)
	d.scan = sh1107Bit(vertical)
	return d.command(sh1107CmdSegRemap|d.adc, sh1107CmdScan|d.scan<<3)
}

// SetStartLine sets the RAM line shown at COM0 (hardware vertical scroll), 0..127.
func (d *SH1107Full) SetStartLine(line uint8) error { return d.command(sh1107CmdStartLine, line&0x7F) }

// SetDisplayOffset shifts the COM mapping, 0..127.
func (d *SH1107Full) SetDisplayOffset(offset uint8) error {
	return d.command(sh1107CmdOffset, offset&0x7F)
}

// SetMultiplex sets the multiplex ratio, 1..128.
func (d *SH1107Full) SetMultiplex(ratio uint8) error {
	return d.command(sh1107CmdMultiplex, (ratio-1)&0x7F)
}

// SetClock sets the clock divide ratio (1..16) and the oscillator setting (0..15, 5 = nominal).
func (d *SH1107Full) SetClock(divide, osc uint8) error {
	return d.command(sh1107CmdClock, (osc&0x0F)<<4|(divide-1)&0x0F)
}

// SetPrecharge sets the pre-charge (0..15, 0 = none) and discharge (1..15) periods in display clocks.
func (d *SH1107Full) SetPrecharge(precharge, discharge uint8) error {
	return d.command(sh1107CmdPrecharge, (discharge&0x0F)<<4|precharge&0x0F)
}

// SetVcomDeselect sets the VCOM deselect level, 0..255 (reset 0x35; beta = 0.430 + 0.006415 x value up to 0x3F).
func (d *SH1107Full) SetVcomDeselect(value uint8) error { return d.command(sh1107CmdVcom, value) }

// SH1107Addressing is the memory addressing mode of the SH1107.
type SH1107Addressing byte

// Memory addressing modes.
const (
	// SH1107AddrPage is page addressing (reset default).
	SH1107AddrPage SH1107Addressing = iota
	// SH1107AddrVertical is vertical addressing: the page pointer auto-increments after every data byte.
	SH1107AddrVertical
)

// SetDCDC switches the internal DC-DC on or off (external VPP) and sets its switching frequency (freq 0..7,
// 0.6 .. 1.3 x SF); call with the display off. It returns ErrSH1107Argument if freq is above 7.
func (d *SH1107Full) SetDCDC(on bool, freq uint8) error {
	if freq > 7 {
		return ErrSH1107Argument
	}
	d.dcdc = on
	return d.command(sh1107CmdDCDC, 0x80|freq<<1|sh1107Bit(on))
}

// SetAddressingMode selects page or vertical addressing; Show then uses the matching write procedure.
func (d *SH1107Full) SetAddressingMode(mode SH1107Addressing) error {
	if mode > SH1107AddrVertical {
		return ErrSH1107Argument
	}
	d.vertical = mode == SH1107AddrVertical
	return d.command(sh1107CmdAddressing | byte(mode))
}

// ReadStatus reads the status byte (I2C only): bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 the chip ID 0x07.
// It returns ErrSH1107Unsupported on SPI.
func (d *SH1107Full) ReadStatus() (byte, error) {
	if !d.bus.canRead() {
		return 0, ErrSH1107Unsupported
	}
	return d.bus.readStatus()
}

// ReadPage reads n bytes (1..30) of display RAM from the given page and RAM column (I2C only); the dummy
// byte after the address change is discarded. It returns ErrSH1107Unsupported on SPI.
func (d *SH1107Full) ReadPage(page, column, n int) ([]byte, error) {
	if !d.bus.canRead() {
		return nil, ErrSH1107Unsupported
	}
	if n < 1 || n > SH1107I2CChunk-2 || page < 0 || page > 15 {
		return nil, ErrSH1107Argument
	}
	if err := d.bus.writeCommands(sh1107Address(page, column)); err != nil {
		return nil, err
	}
	return d.bus.readRAM(n)
}

// SendCommand sends raw bytes as one command stream.
func (d *SH1107Full) SendCommand(b ...byte) error { return d.command(b...) }
