package display

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// HD44780 instruction prefixes.
const (
	hd44780CmdClear    uint8 = 0x01
	hd44780CmdHome     uint8 = 0x02
	hd44780CmdEntry    uint8 = 0x04
	hd44780CmdDisplay  uint8 = 0x08
	hd44780CmdShift    uint8 = 0x10
	hd44780CmdFunction uint8 = 0x20
	hd44780CmdCGRAM    uint8 = 0x40
	hd44780CmdDDRAM    uint8 = 0x80
)

// HD44780Rom is the character ROM variant of a module.
type HD44780Rom uint8

// Character ROM variants.
const (
	// HD44780RomA00 is the Japanese character set (most backpack modules).
	HD44780RomA00 HD44780Rom = 0
	// HD44780RomA02 is the European character set.
	HD44780RomA02 HD44780Rom = 1
)

// ErrHD44780InvalidArgument is returned for an unsupported geometry or ROM, and
// for an out-of-range character index or row count.
var ErrHD44780InvalidArgument = errors.New("hd44780: invalid argument")

var hd44780A00 = map[rune]byte{
	'¥': 0x5C, '→': 0x7E, '←': 0x7F, '°': 0xDF, 'α': 0xE0, 'ä': 0xE1, 'β': 0xE2, 'ß': 0xE2, 'ε': 0xE3,
	'µ': 0xE4, 'μ': 0xE4, 'σ': 0xE5, 'ρ': 0xE6, '√': 0xE8, '¢': 0xEC, 'ñ': 0xEE, 'ö': 0xEF, 'θ': 0xF2,
	'∞': 0xF3, 'Ω': 0xF4, 'ü': 0xF5, 'Σ': 0xF6, 'π': 0xF7, '÷': 0xFD, '█': 0xFF,
}

var hd44780A02 = map[rune]byte{
	'⌂': 0x7F, '↑': 0x18, '↓': 0x19, '→': 0x1A, '←': 0x1B, '≤': 0x1C, '≥': 0x1D, 'α': 0x90, 'π': 0x93,
	'Σ': 0x94, 'σ': 0x95, 'τ': 0x97, 'Θ': 0x99, 'Ω': 0x9A, 'δ': 0x9B, '∞': 0x9C, '♥': 0x9D, 'ε': 0x9E,
	'ƒ': 0xA8, 'ω': 0xB8, 'μ': 0xB5,
}

func hd44780A02Latin1(c rune) bool {
	return (c >= 0xA1 && c <= 0xA7) || (c >= 0xA9 && c <= 0xAB) || c == 0xAE || (c >= 0xB0 && c <= 0xB3) ||
		(c >= 0xB5 && c <= 0xB7) || (c >= 0xB9 && c <= 0xFF)
}

// hd44780Code maps a code point to the character code of the ROM ('?' if unmapped).
func hd44780Code(c rune, rom HD44780Rom) byte {
	if c >= 0 && c <= 0x0F {
		return byte(c)
	}
	table := hd44780A00
	if rom == HD44780RomA00 {
		if c >= 0x20 && c <= 0x7D && c != '\\' {
			return byte(c)
		}
		if c >= 0xFF61 && c <= 0xFF9F {
			return byte(c - 0xFEC0)
		}
	} else {
		if (c >= 0x20 && c <= 0x7E) || hd44780A02Latin1(c) {
			return byte(c)
		}
		table = hd44780A02
	}
	if code, ok := table[c]; ok {
		return code
	}
	return '?'
}

// HD44780Minimal is the character LCD driver (HD44780, SPLC780D, AiP31068,
// RW1063) — minimal interface.
//
// Prints text on a 16 x 2 (or 20 x 4) module through any
// connection.CharLcdConnection. The driver is write-only; every instruction is
// followed by a fixed wait. Contrast is set by the module's V0 potentiometer,
// not by software: a blank or solid-block display is almost always contrast.
type HD44780Minimal struct {
	connection connection.CharLcdConnection
	columns    int
	rows       int
	rom        HD44780Rom
	tall       bool
	display    uint8 // Display ON/OFF byte: D, C, B
	address    int   // tracked DDRAM address counter
	increment  bool  // entry mode I/D
}

// NewHD44780Minimal creates the driver and runs the initialisation sequence:
// interface reset, backlight on, function set, display off, clear, entry mode
// (increment, no shift), display on. rows is 1, 2 or 4 and columns*rows at most
// 80; the usual module is 16, 2, HD44780RomA00.
func NewHD44780Minimal(conn connection.CharLcdConnection, columns, rows int, rom HD44780Rom) (*HD44780Minimal, error) {
	return newHD44780(conn, columns, rows, rom, false)
}

func newHD44780(conn connection.CharLcdConnection, columns, rows int, rom HD44780Rom, tallFont bool) (*HD44780Minimal, error) {
	if (rows != 1 && rows != 2 && rows != 4) || columns < 1 || columns*rows > 80 || rom > HD44780RomA02 {
		return nil, ErrHD44780InvalidArgument
	}
	l := &HD44780Minimal{connection: conn, columns: columns, rows: rows, rom: rom, tall: tallFont && rows == 1,
		display: 0x0C, increment: true}
	if err := conn.ResetInterface(); err != nil {
		return nil, err
	}
	if err := conn.SetBacklight(true); err != nil {
		return nil, err
	}
	function := hd44780CmdFunction
	if conn.InterfaceBits() == 8 {
		function |= 0x10
	}
	if rows > 1 {
		function |= 0x08
	}
	if l.tall {
		function |= 0x04
	}
	if err := l.command(function); err != nil {
		return nil, err
	}
	if err := l.command(hd44780CmdDisplay); err != nil {
		return nil, err
	}
	if err := conn.Write(hd44780CmdClear, false); err != nil {
		return nil, err
	}
	conn.DelayMs(10)
	if err := l.command(hd44780CmdEntry | 0x02); err != nil {
		return nil, err
	}
	if err := l.command(l.display); err != nil {
		return nil, err
	}
	return l, nil
}

// command sends one instruction and waits 100 µs (5 ms for Clear / Return Home).
func (l *HD44780Minimal) command(value uint8) error {
	if err := l.connection.Write(value, false); err != nil {
		return err
	}
	if value <= 0x03 {
		l.connection.DelayMs(5)
	} else {
		l.connection.DelayUs(100)
	}
	return nil
}

func (l *HD44780Minimal) data(value uint8) error {
	if err := l.connection.Write(value, true); err != nil {
		return err
	}
	l.connection.DelayUs(100)
	return nil
}

// step moves the tracked address counter one cell, wrapping as the controller does.
func (l *HD44780Minimal) step(forward bool) {
	address := l.address - 1
	if forward {
		address = l.address + 1
	}
	if l.rows > 1 {
		switch {
		case address == 0x28:
			address = 0x40
		case address == 0x68 || address < 0:
			if forward {
				address = 0x00
			} else {
				address = 0x67
			}
		case address == 0x3F:
			address = 0x27
		}
	} else if address >= 0x50 {
		address = 0x00
	} else if address < 0 {
		address = 0x4F
	}
	l.address = address
}

// Clear fills the display with spaces, sets address 0, undoes a display shift and
// sets the entry direction to increment.
func (l *HD44780Minimal) Clear() error {
	if err := l.command(hd44780CmdClear); err != nil {
		return err
	}
	l.address, l.increment = 0, true
	return nil
}

// Home returns the cursor to address 0 and undoes a display shift; DDRAM is kept.
func (l *HD44780Minimal) Home() error {
	if err := l.command(hd44780CmdHome); err != nil {
		return err
	}
	l.address = 0
	return nil
}

// SetCursor moves the cursor to (col, row). Out-of-range positions are ignored.
func (l *HD44780Minimal) SetCursor(col, row int) error {
	if col < 0 || row < 0 || col >= l.columns || row >= l.rows {
		return nil
	}
	start := (row & 1) * 0x40
	if row >= 2 {
		start += l.columns
	}
	l.address = start + col
	return l.command(hd44780CmdDDRAM | uint8(l.address))
}

// Write writes text at the cursor, one cell per code point, mapped to the ROM
// variant. Code points 0x00..0x0F pass through (CGRAM characters; newline and
// tab are not interpreted); characters the ROM does not have become '?'.
func (l *HD44780Minimal) Write(text string) error {
	for _, c := range text {
		if err := l.WriteChar(hd44780Code(c, l.rom)); err != nil {
			return err
		}
	}
	return nil
}

// WriteChar writes one raw character code at the cursor.
func (l *HD44780Minimal) WriteChar(code byte) error {
	if err := l.data(code); err != nil {
		return err
	}
	l.step(l.increment)
	return nil
}

// PrintAt moves the cursor to (col, row) and writes text.
func (l *HD44780Minimal) PrintAt(col, row int, text string) error {
	if err := l.SetCursor(col, row); err != nil {
		return err
	}
	return l.Write(text)
}

// HD44780Full is the full interface: the 5 x 10 font, display / cursor / blink
// control, backlight, entry mode, shifts, raw DDRAM addressing, user characters
// (CGRAM) and raw instruction / data access.
type HD44780Full struct {
	HD44780Minimal
}

// NewHD44780Full creates the full driver; tallFont (5 x 10) is only used with
// rows == 1. The other arguments are those of NewHD44780Minimal.
func NewHD44780Full(conn connection.CharLcdConnection, columns, rows int, rom HD44780Rom, tallFont bool) (*HD44780Full, error) {
	m, err := newHD44780(conn, columns, rows, rom, tallFont)
	if err != nil {
		return nil, err
	}
	return &HD44780Full{HD44780Minimal: *m}, nil
}

// Display turns the display on or off (the DDRAM content is kept).
func (l *HD44780Full) Display(on bool) error {
	if on {
		l.display |= 0x04
	} else {
		l.display &^= 0x04
	}
	return l.command(l.display)
}

// Cursor shows or hides the underline cursor and the blinking block.
func (l *HD44780Full) Cursor(on, blink bool) error {
	l.display &= 0x0C
	if on {
		l.display |= 0x02
	}
	if blink {
		l.display |= 0x01
	}
	return l.command(l.display)
}

// Backlight switches the backlight; ignored where the link has none.
func (l *HD44780Full) Backlight(on bool) error {
	return l.connection.SetBacklight(on)
}

// SetEntryMode sets the cursor direction (increment) and the display shift on
// write (shift).
func (l *HD44780Full) SetEntryMode(increment, shift bool) error {
	l.increment = increment
	value := hd44780CmdEntry
	if increment {
		value |= 0x02
	}
	if shift {
		value |= 0x01
	}
	return l.command(value)
}

// ShiftCursor moves the cursor one position without writing.
func (l *HD44780Full) ShiftCursor(right bool) error {
	value := hd44780CmdShift
	if right {
		value |= 0x04
	}
	if err := l.command(value); err != nil {
		return err
	}
	l.step(right)
	return nil
}

// ShiftDisplay shifts every row of the display one position; DDRAM is unchanged.
func (l *HD44780Full) ShiftDisplay(right bool) error {
	value := hd44780CmdShift | 0x08
	if right {
		value |= 0x04
	}
	return l.command(value)
}

// SetDDRAMAddress sets the raw DDRAM address 0x00..0x7F, for text beyond the
// visible window.
func (l *HD44780Full) SetDDRAMAddress(address uint8) error {
	l.address = int(address & 0x7F)
	return l.command(hd44780CmdDDRAM | uint8(l.address))
}

// CreateChar defines a user character in CGRAM and restores the DDRAM address.
// index is 0..7 and rows has 8 row patterns of 5 bits (bit 4 = leftmost); with
// the tall font index is 0..3 and rows has 10 entries. The character is shown by
// code index (tall font: index*2).
func (l *HD44780Full) CreateChar(index int, rows []byte) error {
	count, chars, stride := 8, 8, 8
	if l.tall {
		count, chars, stride = 10, 4, 16
	}
	if index < 0 || index >= chars || len(rows) != count {
		return ErrHD44780InvalidArgument
	}
	base := index * stride
	// With a decrementing address counter the pattern is written from its last row.
	if !l.increment {
		base += count - 1
	}
	if err := l.command(hd44780CmdCGRAM | uint8(base)); err != nil {
		return err
	}
	for i := 0; i < count; i++ {
		row := rows[i]
		if !l.increment {
			row = rows[count-1-i]
		}
		if err := l.data(row & 0x1F); err != nil {
			return err
		}
	}
	return l.command(hd44780CmdDDRAM | uint8(l.address))
}

// SendCommand sends a raw instruction; waits 5 ms for 0x01..0x03, else 100 µs.
// It bypasses the address tracking: call SetCursor afterwards.
func (l *HD44780Full) SendCommand(value byte) error {
	return l.command(value)
}

// SendData sends a raw data byte. It bypasses the address tracking.
func (l *HD44780Full) SendData(value byte) error {
	return l.data(value)
}
