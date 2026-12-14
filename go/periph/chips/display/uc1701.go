package display

import "github.com/tuhde/Periph/go/periph/connection"

// ErrUC1701Argument is returned for a setting, position or buffer argument of the UC1701 / NT7534 drivers that
// is out of range. It is the same value as ErrST7565Argument, which the shared methods return.
var ErrUC1701Argument = ErrST7565Argument

// UC1701Config holds the constructor settings of the UC1701 / NT7534 drivers. Start from DefaultUC1701Config or
// DefaultNT7534Config and change fields. A 128 x 64 UC1701 module needs at least Width 128 and a matching
// ColumnOffset (commonly 0, unverified).
type UC1701Config struct {
	Width         int  // visible columns, 1..132
	Height        int  // rows, a multiple of 8, 8..64
	ColumnOffset  int  // first SEG output wired to the panel; ColumnOffset+Width at most 132
	Bias          int  // LCD bias, 7 (1/7) or 9 (1/9)
	ResistorRatio int  // voltage regulator resistor ratio code, 0..7
	Contrast      int  // electronic volume, 0..63 (UC1701: within the VLCD limit)
	SegReverse    bool // reverse the SEG direction
	ComReverse    bool // reverse the COM direction
}

// DefaultUC1701Config returns the defaults of the UC1701 (EA DOGS102, 6 o'clock view).
func DefaultUC1701Config() UC1701Config {
	return UC1701Config{
		Width: 102, Height: 64, ColumnOffset: 30, Bias: 9, ResistorRatio: 7, Contrast: 16, SegReverse: true,
	}
}

// DefaultNT7534Config returns the defaults of the NT7534 (128 x 64, not verified on a module).
func DefaultNT7534Config() UC1701Config {
	return UC1701Config{Width: 128, Height: 64, Bias: 9, ResistorRatio: 4, Contrast: 32, ComReverse: true}
}

func newUC1701Core(conn connection.DisplayConn, cfg UC1701Config, variant st756xVariant) (*st756xCore, error) {
	if cfg.ResistorRatio < 0 || cfg.ResistorRatio > 7 {
		return nil, ErrUC1701Argument
	}
	return newSt756xCore(&monoOLEDSPI{conn: conn, chunk: ST7565SPIChunk}, variant, st756xInit{
		width: cfg.Width, height: cfg.Height, columnOffset: cfg.ColumnOffset, bias: cfg.Bias,
		rr: byte(cfg.ResistorRatio), contrast: cfg.Contrast, segReverse: cfg.SegReverse, comReverse: cfg.ComReverse,
	})
}

// UC1701Minimal is the UC1701x 132 x 65 monochrome dot-matrix LCD controller-driver — minimal interface.
//
// Drives a monochrome LCD (by default the 102 x 64 EA DOGS102) over 4-wire SPI: mode 0, on a display connection
// (CS, D/C = CD, RES = RST, no BUSY). The chip cannot be read, so initialisation cannot detect a missing display.
// All drawing goes into a framebuffer of width * height / 8 bytes; Show sends it page by page.
//
// The LCD drive voltage is V = K[ratio] * (1 - (63 - contrast) / 162) * 1.68 V with K = 3.77..8.14. It must stay
// under 11.5 V, so ratio 5 allows contrast up to 62, ratio 6 up to 48 and ratio 7 up to 37.
type UC1701Minimal struct {
	*st756xCore
}

// NewUC1701Minimal creates the driver and initialises the panel (about 220 ms). cfg is usually
// DefaultUC1701Config(). It returns ErrUC1701Argument for a setting out of range or above the VLCD limit.
func NewUC1701Minimal(conn connection.DisplayConn, cfg UC1701Config) (*UC1701Minimal, error) {
	core, err := newUC1701Core(conn, cfg, st756xUC1701)
	if err != nil {
		return nil, err
	}
	return &UC1701Minimal{core}, nil
}

// UC1701Full is the UC1701x LCD controller-driver — full interface: the Full methods of the ST7565 family
// (without booster and float regulation ratio), SetResistorRatio and SetTempCompensation.
//
// Sleep enters power save; before cutting power call SendCommand(0xE2) and wait 3 ms so the LCD capacitors
// discharge.
type UC1701Full struct {
	st756xFull
}

// NewUC1701Full creates the full driver (see NewUC1701Minimal).
func NewUC1701Full(conn connection.DisplayConn, cfg UC1701Config) (*UC1701Full, error) {
	core, err := newUC1701Core(conn, cfg, st756xUC1701)
	if err != nil {
		return nil, err
	}
	return &UC1701Full{st756xFull{core}}, nil
}

// SetResistorRatio sets the regulator resistor ratio code 0..7 (coarse contrast). It is rejected if the current
// contrast exceeds the VLCD limit of the new ratio.
func (d *UC1701Full) SetResistorRatio(ratio int) error {
	if ratio < 0 || ratio > 7 {
		return ErrUC1701Argument
	}
	return d.setRatioCode(byte(ratio))
}

// SetTempCompensation sets the temperature compensation of the LCD voltage, -0.05 or -0.11 %/°C.
func (d *UC1701Full) SetTempCompensation(percentPerC float64) error {
	switch percentPerC {
	case -0.11:
		d.apc0 = 0x90
	case -0.05:
		d.apc0 = 0x10
	default:
		return ErrUC1701Argument
	}
	return d.command(st7565CmdAPC0, d.apc0)
}

// NT7534Minimal is the NT7534 132 x 65 monochrome dot-matrix LCD controller-driver — minimal interface.
//
// The LCD drive voltage is V = K[ratio] * (1 - (63 - contrast) / 162) * 2.1 V with K = 3.0..6.0 (codes 0..6) and
// 6.4 (code 7).
type NT7534Minimal struct {
	*st756xCore
}

// NewNT7534Minimal creates the driver on a 4-wire SPI display connection and initialises the panel (about
// 100 ms). cfg is usually DefaultNT7534Config().
func NewNT7534Minimal(conn connection.DisplayConn, cfg UC1701Config) (*NT7534Minimal, error) {
	core, err := newUC1701Core(conn, cfg, st756xNT7534)
	if err != nil {
		return nil, err
	}
	return &NT7534Minimal{core}, nil
}

// NT7534Full is the NT7534 LCD controller-driver — full interface: the Full methods of the ST7565 family
// (without booster and float regulation ratio), SetResistorRatio and SetNLine.
type NT7534Full struct {
	st756xFull
}

// NewNT7534Full creates the full driver (see NewNT7534Minimal).
func NewNT7534Full(conn connection.DisplayConn, cfg UC1701Config) (*NT7534Full, error) {
	core, err := newUC1701Core(conn, cfg, st756xNT7534)
	if err != nil {
		return nil, err
	}
	return &NT7534Full{st756xFull{core}}, nil
}

// SetResistorRatio sets the regulator resistor ratio code 0..7 (coarse contrast).
func (d *NT7534Full) SetResistorRatio(ratio int) error {
	if ratio < 0 || ratio > 7 {
		return ErrUC1701Argument
	}
	return d.setRatioCode(byte(ratio))
}

// SetNLine sets N-line inversion over 1..32 lines, 0 = frame inversion.
func (d *NT7534Full) SetNLine(lines int) error {
	if lines < 0 || lines > 32 {
		return ErrUC1701Argument
	}
	d.nLine = lines
	if lines > 0 {
		return d.command(0x85, byte(lines-1))
	}
	return d.command(0x84)
}
