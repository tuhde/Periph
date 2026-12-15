package display

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ST7032 instruction prefixes (extension table 1 entries marked).
const (
	st7032CmdClear    uint8 = 0x01
	st7032CmdHome     uint8 = 0x02
	st7032CmdEntry    uint8 = 0x04
	st7032CmdDisplay  uint8 = 0x08
	st7032CmdShift    uint8 = 0x10
	st7032CmdFunction uint8 = 0x20
	st7032CmdCGRAM    uint8 = 0x40
	st7032CmdDDRAM    uint8 = 0x80
	st7032CmdBias     uint8 = 0x10 // table 1: 0x10 | BS << 3 | F2..F0
	st7032CmdIconAddr uint8 = 0x40 // table 1
	st7032CmdPower    uint8 = 0x50 // table 1: | Ion << 3 | Bon << 2 | C5 << 1 | C4
	st7032CmdFollower uint8 = 0x60 // table 1: | Fon << 3 | Rab2..0
	st7032CmdContrast uint8 = 0x70 // table 1: | C3..C0
)

// ST7032Supply selects the supply of the module (and with it the booster preset).
type ST7032Supply int

const (
	// ST7032Supply3V3 is 3.3 V with the booster on (needs the booster capacitors).
	ST7032Supply3V3 ST7032Supply = iota
	// ST7032Supply5V is 5 V with the booster off.
	ST7032Supply5V
)

// ErrST7032InvalidArgument is returned for lines other than 1 or 2, columns other
// than 8 or 16, or an unknown supply.
var ErrST7032InvalidArgument = errors.New("st7032: lines must be 1 or 2, columns 8 or 16")

// ST7032Minimal is the ST7032 character LCD controller (I²C, 3.3 V) — minimal
// interface.
//
// Prints text on a 2 x 16 module such as the Newhaven NHD-C0216CiZ through an
// I2CCharLcdConnection (specs/transport_charlcd.md). The HD44780-compatible
// instruction set has an extension table (Function Set IS = 1) for bias /
// oscillator, booster, follower and contrast; the 3.3 V preset is sent at
// initialisation. The driver is write-only: every instruction and data byte is
// followed by a fixed wait (30 µs, 2 ms after Clear / Return Home).
type ST7032Minimal struct {
	connection connection.CharLcdConnection
	lines      int
	columns    int
	physN      uint8 // N of the module's line count
	n          uint8 // Function Set N
	dh         uint8 // Function Set DH
	bon        uint8 // booster on
	ion        uint8 // ICON display on
	contrast   uint8 // C5..C0
	fon        uint8 // follower on
	rab        uint8 // Rab2..0
	bs         uint8 // bias 1/4
	f          uint8 // oscillator F2..F0
	display    uint8 // Display ON/OFF byte
	entry      uint8 // Entry Mode byte
	addr       uint8 // cached DDRAM address
}

// NewST7032Minimal creates the driver and runs the 2 x 16, 3.3 V initialisation
// sequence: interface reset (50 ms), Function Set 0x39, Bias 0x14, Contrast
// 0x78, Power 0x56 (booster on), Follower 0x6C, 200 ms, Function Set 0x38,
// Display on 0x0C, Clear, Entry Mode 0x06.
func NewST7032Minimal(conn connection.CharLcdConnection) (*ST7032Minimal, error) {
	return newST7032(conn, 2, 16, ST7032Supply3V3, -1)
}

func newST7032(conn connection.CharLcdConnection, lines, columns int, supply ST7032Supply, contrast int) (*ST7032Minimal, error) {
	if (lines != 1 && lines != 2) || (columns != 8 && columns != 16) || (supply != ST7032Supply3V3 && supply != ST7032Supply5V) {
		return nil, ErrST7032InvalidArgument
	}
	l := &ST7032Minimal{connection: conn, lines: lines, columns: columns, fon: 1, rab: 4, f: 4,
		display: 0x0C, entry: 0x06}
	if lines == 2 {
		l.physN = 1
	}
	l.n = l.physN
	if supply == ST7032Supply3V3 {
		l.bon, l.contrast = 1, 40
	} else {
		l.bon, l.contrast = 0, 9
	}
	if contrast >= 0 {
		l.contrast = uint8(contrast) & 0x3F
	}
	if err := l.initSequence(); err != nil {
		return nil, err
	}
	return l, nil
}

// instr sends one instruction byte and waits waitUs microseconds.
func (l *ST7032Minimal) instr(value uint8, waitUs int) error {
	if err := l.connection.Write(value, false); err != nil {
		return err
	}
	if waitUs >= 1000 {
		l.connection.DelayMs((waitUs + 999) / 1000)
	} else {
		l.connection.DelayUs(waitUs)
	}
	return nil
}

func (l *ST7032Minimal) instr30(value uint8) error { return l.instr(value, 30) }

// data sends one data byte and waits 30 µs.
func (l *ST7032Minimal) data(value uint8) error {
	if err := l.connection.Write(value, true); err != nil {
		return err
	}
	l.connection.DelayUs(30)
	return nil
}

func (l *ST7032Minimal) setDDRAM(addr uint8) error {
	l.addr = addr & 0x7F
	return l.instr30(st7032CmdDDRAM | l.addr)
}

// function returns the Function Set byte (DL = 1) for the cached N / DH and
// instruction table 0 or 1.
func (l *ST7032Minimal) function(table uint8) uint8 {
	return st7032CmdFunction | 0x10 | l.n<<3 | l.dh<<2 | (table & 1)
}

// powerByte is the Power/ICON/Contrast high byte from the cached Ion, Bon and contrast.
func (l *ST7032Minimal) powerByte() uint8 {
	return st7032CmdPower | l.ion<<3 | l.bon<<2 | (l.contrast>>4)&3
}

func (l *ST7032Minimal) biasByte() uint8 { return st7032CmdBias | l.bs<<3 | l.f }

// initSequence runs the interface reset and the initialisation sequence of the spec.
func (l *ST7032Minimal) initSequence() error {
	if err := l.connection.ResetInterface(); err != nil {
		return err
	}
	steps := []uint8{l.function(1), l.biasByte(), st7032CmdContrast | l.contrast&0x0F, l.powerByte(),
		st7032CmdFollower | l.fon<<3 | l.rab}
	for _, b := range steps {
		if err := l.instr30(b); err != nil {
			return err
		}
	}
	l.connection.DelayMs(200) // booster / V0 settle
	if err := l.instr30(l.function(0)); err != nil {
		return err
	}
	if err := l.instr30(l.display); err != nil {
		return err
	}
	if err := l.instr(st7032CmdClear, 2000); err != nil {
		return err
	}
	l.addr = 0
	return l.instr30(l.entry)
}

// Columns is the number of characters per line.
func (l *ST7032Minimal) Columns() int { return l.columns }

// Rows is the number of lines.
func (l *ST7032Minimal) Rows() int { return l.lines }

// Clear clears the display (Clear Display, 2 ms); the cursor goes to the top left.
func (l *ST7032Minimal) Clear() error {
	if err := l.instr(st7032CmdClear, 2000); err != nil {
		return err
	}
	l.addr = 0
	return nil
}

// Home returns the cursor (and a shifted display) to the home position (Return Home, 2 ms).
func (l *ST7032Minimal) Home() error {
	if err := l.instr(st7032CmdHome, 2000); err != nil {
		return err
	}
	l.addr = 0
	return nil
}

// SetCursor moves the cursor to (col, row). Out-of-range positions are ignored.
func (l *ST7032Minimal) SetCursor(col, row int) error {
	rows := l.lines
	if l.dh == 1 {
		rows = 1
	}
	if col < 0 || row < 0 || col >= l.columns || row >= rows {
		return nil
	}
	return l.setDDRAM(uint8(row*0x40 + col))
}

// Write writes text at the cursor, one data byte per character with a 30 µs
// gap. ASCII 0x20..0x7D is written as is; any other character becomes '?'. The
// cursor does not wrap to the next line.
func (l *ST7032Minimal) Write(text string) error {
	for _, c := range text {
		code := byte('?')
		if c >= 0x20 && c <= 0x7D {
			code = byte(c)
		}
		if err := l.WriteChar(code); err != nil {
			return err
		}
	}
	return nil
}

// WriteChar writes one raw character code (including the CGRAM codes 0..7) at the cursor.
func (l *ST7032Minimal) WriteChar(code byte) error {
	if err := l.data(code); err != nil {
		return err
	}
	l.addr = (l.addr + 1) & 0x7F
	return nil
}

// PrintAt moves the cursor to (col, row) and writes text.
func (l *ST7032Minimal) PrintAt(col, row int, text string) error {
	if err := l.SetCursor(col, row); err != nil {
		return err
	}
	return l.Write(text)
}

// ST7032Full is the full interface: 1 or 2 lines of 8 or 16 columns at 3.3 V or
// 5 V, display control (on/off, cursor, blink, entry mode, shift), contrast,
// booster, follower, bias, oscillator frequency, custom characters (CGRAM),
// double height, ICON RAM and raw instructions.
type ST7032Full struct {
	ST7032Minimal
}

// NewST7032Full creates the full driver and runs the initialisation sequence of
// the preset. lines is 1 or 2, columns 8 or 16, supply ST7032Supply3V3 (booster
// on) or ST7032Supply5V (booster off), contrast C5..C0 0..63 or -1 for the
// preset of the supply. Unsupported values return ErrST7032InvalidArgument.
func NewST7032Full(conn connection.CharLcdConnection, lines, columns int, supply ST7032Supply, contrast int) (*ST7032Full, error) {
	m, err := newST7032(conn, lines, columns, supply, contrast)
	if err != nil {
		return nil, err
	}
	return &ST7032Full{ST7032Minimal: *m}, nil
}

func (l *ST7032Full) setDisplayBit(mask uint8, on bool) error {
	if on {
		l.display |= mask
	} else {
		l.display &^= mask
	}
	l.display = l.display&0x07 | st7032CmdDisplay
	return l.instr30(l.display)
}

// Display turns the display on or off (the DDRAM content is kept).
func (l *ST7032Full) Display(on bool) error { return l.setDisplayBit(0x04, on) }

// Cursor shows or hides the underline cursor and the blinking block.
func (l *ST7032Full) Cursor(on, blink bool) error {
	if err := l.setDisplayBit(0x02, on); err != nil {
		return err
	}
	return l.setDisplayBit(0x01, blink)
}

// SetEntryMode sets the cursor direction (increment) and the display shift on write.
func (l *ST7032Full) SetEntryMode(increment, shift bool) error {
	l.entry = st7032CmdEntry
	if increment {
		l.entry |= 2
	}
	if shift {
		l.entry |= 1
	}
	return l.instr30(l.entry)
}

func st7032Dir(right bool) uint8 {
	if right {
		return 0x04
	}
	return 0
}

// ShiftCursor shifts the cursor one position.
func (l *ST7032Full) ShiftCursor(right bool) error {
	return l.instr30(st7032CmdShift | st7032Dir(right))
}

// ShiftDisplay shifts the whole display one position (the cursor follows).
func (l *ST7032Full) ShiftDisplay(right bool) error {
	return l.instr30(st7032CmdShift | 0x08 | st7032Dir(right))
}

// ReturnHome is Home: Return Home, 2 ms.
func (l *ST7032Full) ReturnHome() error { return l.Home() }

// SetDDRAMAddress sets a raw DDRAM address 0x00..0x7F (for use with display shift).
func (l *ST7032Full) SetDDRAMAddress(address uint8) error { return l.setDDRAM(address) }

func (l *ST7032Full) extBegin() error { return l.instr30(l.function(1)) }
func (l *ST7032Full) extEnd() error   { return l.instr30(l.function(0)) }

// extWrite selects table 1, sends the given instruction bytes and returns to table 0.
func (l *ST7032Full) extWrite(bytes ...uint8) error {
	if err := l.extBegin(); err != nil {
		return err
	}
	for _, b := range bytes {
		if err := l.instr30(b); err != nil {
			return err
		}
	}
	return l.extEnd()
}

// SetContrast sets the contrast C5..C0 (0..63).
func (l *ST7032Full) SetContrast(value uint8) error {
	l.contrast = value & 0x3F
	return l.extWrite(l.powerByte(), st7032CmdContrast|l.contrast&0x0F)
}

// SetBooster switches the voltage booster on or off (needed at 3.3 V).
func (l *ST7032Full) SetBooster(on bool) error {
	l.bon = b2u(on)
	return l.extWrite(l.powerByte())
}

// SetFollower sets the voltage follower and the V0 amplification ratio
// (Rab2..Rab0 0..7: 1 + Rb/Ra = 1, 1.25, 1.5, 1.8, 2, 2.5, 3, 3.75).
func (l *ST7032Full) SetFollower(on bool, ratio uint8) error {
	l.fon = b2u(on)
	l.rab = ratio & 7
	return l.extWrite(st7032CmdFollower | l.fon<<3 | l.rab)
}

// SetBias sets the LCD bias: 1/5 (default) or 1/4 (quarter). The oscillator
// frequency is kept.
func (l *ST7032Full) SetBias(quarter bool) error {
	l.bs = b2u(quarter)
	return l.extWrite(l.biasByte())
}

// SetOscFrequency sets the internal oscillator frequency F2..F0 (0..7, 4 = 183
// Hz); the bias is kept.
func (l *ST7032Full) SetOscFrequency(value uint8) error {
	l.f = value & 7
	return l.extWrite(l.biasByte())
}

// CreateChar defines a user character (CGRAM index 0..7, 8 rows of 5 bits, bit
// 4 = leftmost pixel) and restores the DDRAM address.
func (l *ST7032Full) CreateChar(index uint8, rows [8]uint8) error {
	saved := l.addr
	if err := l.instr30(st7032CmdCGRAM | (index&7)<<3); err != nil {
		return err
	}
	for _, r := range rows {
		if err := l.data(r & 0x1F); err != nil {
			return err
		}
	}
	return l.setDDRAM(saved)
}

// SetDoubleHeight switches the double-height font: one line of columns
// characters, only row 0 addressable. On switches to 1-line mode (N = 0, DH = 1);
// off restores N for the line count and DH = 0. The cursor goes to (0, 0); DDRAM
// is not cleared.
func (l *ST7032Full) SetDoubleHeight(on bool) error {
	if on {
		l.n, l.dh = 0, 1
	} else {
		l.n, l.dh = l.physN, 0
	}
	if err := l.instr30(l.function(0)); err != nil {
		return err
	}
	return l.setDDRAM(0)
}

// Icon turns the ICON display on or off (the reference module has no icons).
func (l *ST7032Full) Icon(on bool) error {
	l.ion = b2u(on)
	return l.extWrite(l.powerByte())
}

// WriteIcon writes one ICON RAM byte (address 0..15) and restores the DDRAM address.
func (l *ST7032Full) WriteIcon(address, value uint8) error {
	saved := l.addr
	if err := l.extBegin(); err != nil {
		return err
	}
	if err := l.instr30(st7032CmdIconAddr | address&0x0F); err != nil {
		return err
	}
	if err := l.data(value); err != nil {
		return err
	}
	if err := l.extEnd(); err != nil {
		return err
	}
	return l.setDDRAM(saved)
}

// SendCommand sends a raw instruction; it waits 2 ms for 0x01..0x03, else 30 µs.
func (l *ST7032Full) SendCommand(value uint8) error {
	wait := 30
	if value >= 1 && value <= 3 {
		wait = 2000
	}
	return l.instr(value, wait)
}

// SendData sends a raw data byte and waits 30 µs.
func (l *ST7032Full) SendData(value uint8) error { return l.WriteChar(value) }
