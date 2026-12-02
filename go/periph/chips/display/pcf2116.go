package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCF2116 control bytes and instruction prefixes. Every I²C transaction starts with a
// control byte (Co RS R/W 0 0 0 0 0); the driver uses Co = 0.
const (
	pcf2116CtrlInstr     uint8 = 0x00
	pcf2116CtrlData      uint8 = 0x40
	pcf2116CtrlReadInstr uint8 = 0x20

	pcf2116CmdClear    uint8 = 0x01
	pcf2116CmdHome     uint8 = 0x02
	pcf2116CmdEntry    uint8 = 0x04
	pcf2116CmdDisplay  uint8 = 0x08
	pcf2116CmdShift    uint8 = 0x10
	pcf2116CmdFunction uint8 = 0x20
	pcf2116CmdCGRAM    uint8 = 0x40
	pcf2116CmdDDRAM    uint8 = 0x80

	pcf2116Chunk = 96 // data bytes per transaction
)

// PCF2116 layouts for NewPCF2116Full and Configure.
const (
	// PCF2116Layout1x24 is 1 line x 24 characters, MUX 1:16 (PCF2116x).
	PCF2116Layout1x24 = 0
	// PCF2116Layout2x12 is 2 lines x 12 characters, MUX 1:16 (PCF2114x).
	PCF2116Layout2x12 = 1
	// PCF2116Layout2x24 is 2 lines x 24 characters, MUX 1:32 (default).
	PCF2116Layout2x24 = 2
	// PCF2116Layout4x12 is 4 lines x 12 characters, MUX 1:32.
	PCF2116Layout4x12 = 3
)

// Default size of PCF2116Minimal.
const (
	// PCF2116Columns is the number of characters per line of the default layout.
	PCF2116Columns = 24
	// PCF2116Rows is the number of lines of the default layout.
	PCF2116Rows = 2
)

// ErrPCF2116InvalidArgument is returned for an out-of-range layout, character index or pattern.
var ErrPCF2116InvalidArgument = errors.New("pcf2116: invalid argument")

// pcf2116Layout holds the Function set bits and the DDRAM geometry of one layout.
type pcf2116Layout struct {
	n, m    uint8
	columns int
	starts  []uint8
}

var pcf2116Layouts = [4]pcf2116Layout{
	{0, 0, 24, []uint8{0x00}},
	{0, 0, 12, []uint8{0x00, 0x40}},
	{1, 0, 24, []uint8{0x00, 0x40}},
	{1, 1, 12, []uint8{0x00, 0x20, 0x40, 0x60}},
}

// PCF2116Minimal is the character LCD controller/driver — minimal interface.
//
// Drives a 2 x 24 character LCD (PCF2116x, MUX 1:32, G = 0: the LCD voltage is set by the
// external V0 input) out of the box. The chip has an HD44780-style instruction set but no
// register map: every I²C transaction starts with a control byte. The driver uses the plain
// Connection.Write with Co = 0: 0x00 followed by an instruction byte, or 0x40 followed by data
// bytes. It never reads the busy flag; every instruction is followed by a fixed wait (40 µs,
// 2 ms after Clear / Return Home).
//
// The I²C address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the chip supports 100 kHz at most.
type PCF2116Minimal struct {
	connection connection.Connection
	n, m, g    uint8
	columns    int
	starts     []uint8
	display    uint8
	entry      uint8
}

// NewPCF2116Minimal creates a PCF2116Minimal: waits 2 ms for the internal power-up reset, then
// sends Function set (2 x 24), Display control (display on, cursor off), Clear display and
// Entry mode (increment, no shift).
//
// connection must be bound to the chip's 7-bit address (100 kHz maximum).
func NewPCF2116Minimal(t connection.Connection) (*PCF2116Minimal, error) {
	return newPCF2116(t, PCF2116Layout2x24, false)
}

func newPCF2116(t connection.Connection, layout int, generator bool) (*PCF2116Minimal, error) {
	d := &PCF2116Minimal{connection: t, display: 0x0C, entry: 0x06}
	if err := d.setLayout(layout, generator); err != nil {
		return nil, err
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *PCF2116Minimal) setLayout(layout int, generator bool) error {
	if layout < 0 || layout >= len(pcf2116Layouts) {
		return ErrPCF2116InvalidArgument
	}
	l := pcf2116Layouts[layout]
	d.n, d.m, d.columns, d.starts = l.n, l.m, l.columns, l.starts
	d.g = 0
	if generator {
		d.g = 1
	}
	return nil
}

func (d *PCF2116Minimal) functionByte() uint8 {
	return pcf2116CmdFunction | d.n<<3 | d.m<<2 | d.g<<1
}

func (d *PCF2116Minimal) instr(b uint8, wait time.Duration) error {
	if err := d.connection.Write([]byte{pcf2116CtrlInstr, b}); err != nil {
		return err
	}
	time.Sleep(wait)
	return nil
}

func (d *PCF2116Minimal) data(codes []byte) error {
	for len(codes) > 0 {
		n := len(codes)
		if n > pcf2116Chunk {
			n = pcf2116Chunk
		}
		buf := make([]byte, 0, 1+n)
		buf = append(buf, pcf2116CtrlData)
		buf = append(buf, codes[:n]...)
		if err := d.connection.Write(buf); err != nil {
			return err
		}
		time.Sleep(40 * time.Microsecond)
		codes = codes[n:]
	}
	return nil
}

func (d *PCF2116Minimal) initSequence() error {
	time.Sleep(2 * time.Millisecond) // internal power-up reset
	if err := d.instr(d.functionByte(), 40*time.Microsecond); err != nil {
		return err
	}
	if err := d.instr(d.display, 40*time.Microsecond); err != nil {
		return err
	}
	if err := d.instr(pcf2116CmdClear, 2*time.Millisecond); err != nil {
		return err
	}
	return d.instr(d.entry, 40*time.Microsecond)
}

// Clear clears the display (Clear display, 2 ms); the cursor goes to the top left.
func (d *PCF2116Minimal) Clear() error {
	return d.instr(pcf2116CmdClear, 2*time.Millisecond)
}

// Home returns the cursor (and a shifted display) to the home position (waits 2 ms).
func (d *PCF2116Minimal) Home() error {
	return d.instr(pcf2116CmdHome, 2*time.Millisecond)
}

// SetCursor moves the cursor to (col, row). Out-of-range positions are ignored.
func (d *PCF2116Minimal) SetCursor(col, row int) error {
	if col < 0 || row < 0 || col >= d.columns || row >= len(d.starts) {
		return nil
	}
	return d.instr(pcf2116CmdDDRAM|(d.starts[row]+uint8(col)), 40*time.Microsecond)
}

// Write writes text at the cursor, one data transaction per 96 characters.
//
// ASCII 0x20 .. 0x7E is written as is; any other character becomes '?'. The cursor does not
// wrap to the next line (the DDRAM lines are not consecutive).
func (d *PCF2116Minimal) Write(text string) error {
	codes := make([]byte, 0, len(text))
	for _, r := range text {
		if r >= 0x20 && r <= 0x7E {
			codes = append(codes, byte(r))
		} else {
			codes = append(codes, '?')
		}
	}
	return d.data(codes)
}

// WriteChar writes one raw character code (including the CGRAM codes 0..15) at the cursor.
func (d *PCF2116Minimal) WriteChar(code uint8) error {
	return d.data([]byte{code})
}

// PrintAt moves the cursor to (col, row) and writes text.
func (d *PCF2116Minimal) PrintAt(col, row int, text string) error {
	if err := d.SetCursor(col, row); err != nil {
		return err
	}
	return d.Write(text)
}

// PCF2116Full is the character LCD controller/driver — full interface.
//
// Extends PCF2116Minimal with the four layouts of the PCF2116x / PCF2114x family, the voltage
// generator bit, display control (on/off, cursor, blink, entry mode, shifts), 16 user
// characters (CGRAM), raw character writes, the initialisation-by-instruction sequence and the
// optional busy-flag read-back.
type PCF2116Full struct {
	*PCF2116Minimal
	cgram [128]byte
}

// NewPCF2116Full creates a PCF2116Full (see NewPCF2116Minimal) for the given layout
// (PCF2116Layout1x24, PCF2116Layout2x12, PCF2116Layout2x24 or PCF2116Layout4x12) and voltage
// generator bit (VLCD = V0 - 0.8 VDD when set).
func NewPCF2116Full(t connection.Connection, layout int, generator bool) (*PCF2116Full, error) {
	m, err := newPCF2116(t, layout, generator)
	if err != nil {
		return nil, err
	}
	return &PCF2116Full{PCF2116Minimal: m}, nil
}

// Configure selects the display layout and the voltage generator (Function set).
func (d *PCF2116Full) Configure(layout int, generator bool) error {
	if err := d.setLayout(layout, generator); err != nil {
		return err
	}
	return d.instr(d.functionByte(), 40*time.Microsecond)
}

// Lines returns the number of display lines of the current layout.
func (d *PCF2116Full) Lines() int { return len(d.starts) }

// Columns returns the number of characters per line of the current layout.
func (d *PCF2116Full) Columns() int { return d.columns }

// ResetByInstruction initialises by instruction (datasheet Table 9) for a supply that misses
// the reset: three function sets with the required waits, then the configured function set,
// display control, clear and entry mode.
func (d *PCF2116Full) ResetByInstruction() error {
	time.Sleep(2 * time.Millisecond)
	if err := d.instr(0x30, 2*time.Millisecond); err != nil {
		return err
	}
	if err := d.instr(0x30, 40*time.Microsecond); err != nil {
		return err
	}
	if err := d.instr(0x30, 40*time.Microsecond); err != nil {
		return err
	}
	return d.initSequence()
}

func (d *PCF2116Full) setDisplayBit(mask uint8, on bool) error {
	if on {
		d.display |= mask
	} else {
		d.display &^= mask
	}
	d.display = d.display&0x07 | pcf2116CmdDisplay
	return d.instr(d.display, 40*time.Microsecond)
}

// Display turns the display on or off (the DDRAM content is kept).
func (d *PCF2116Full) Display(on bool) error { return d.setDisplayBit(0x04, on) }

// Cursor shows or hides the cursor (underline) and its blinking.
func (d *PCF2116Full) Cursor(on, blink bool) error {
	if err := d.setDisplayBit(0x02, on); err != nil {
		return err
	}
	return d.setDisplayBit(0x01, blink)
}

// SetEntryMode sets the entry mode: increment (address + 1 after a write, else − 1) and shift
// (shift the display on every write).
func (d *PCF2116Full) SetEntryMode(increment, shift bool) error {
	d.entry = pcf2116CmdEntry
	if increment {
		d.entry |= 2
	}
	if shift {
		d.entry |= 1
	}
	return d.instr(d.entry, 40*time.Microsecond)
}

// ShiftDisplay shifts the whole display one position (the cursor follows).
func (d *PCF2116Full) ShiftDisplay(right bool) error {
	b := pcf2116CmdShift | 0x08
	if right {
		b |= 0x04
	}
	return d.instr(b, 40*time.Microsecond)
}

// ShiftCursor shifts the cursor one position.
func (d *PCF2116Full) ShiftCursor(right bool) error {
	b := pcf2116CmdShift
	if right {
		b |= 0x04
	}
	return d.instr(b, 40*time.Microsecond)
}

// CreateChar defines a user character (CGRAM) and sets the address counter back to DDRAM
// address 0. index is 0..15; rows holds 8 row patterns of 5 bits (bit 4 = leftmost pixel); the
// 8th row is ORed with the cursor.
//
// Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by writing the
// shadowed pattern of the characters below them first (the CGRAM address auto-increments past
// 0x3F).
func (d *PCF2116Full) CreateChar(index int, rows []byte) error {
	if index < 0 || index > 15 || len(rows) != 8 {
		return ErrPCF2116InvalidArgument
	}
	base := index * 8
	for i, r := range rows {
		d.cgram[base+i] = r & 0x1F
	}
	if index < 8 {
		if err := d.instr(pcf2116CmdCGRAM|uint8(base), 40*time.Microsecond); err != nil {
			return err
		}
		if err := d.data(d.cgram[base : base+8]); err != nil {
			return err
		}
	} else {
		if err := d.instr(pcf2116CmdCGRAM, 40*time.Microsecond); err != nil {
			return err
		}
		if err := d.data(d.cgram[:base+8]); err != nil {
			return err
		}
	}
	return d.instr(pcf2116CmdDDRAM, 40*time.Microsecond)
}

// WriteChars writes raw character codes at the cursor (one data transaction per 96 codes).
func (d *PCF2116Full) WriteChars(codes []byte) error { return d.data(codes) }

// ReadBusy reads the busy flag and the 7-bit address counter: it sends the control byte with
// R/W = 1, then reads one byte. It needs a connection that can read.
func (d *PCF2116Full) ReadBusy() (busy bool, address uint8, err error) {
	if err = d.connection.Write([]byte{pcf2116CtrlReadInstr}); err != nil {
		return false, 0, err
	}
	b, err := d.connection.Read(1)
	if err != nil {
		return false, 0, err
	}
	return b[0]&0x80 != 0, b[0] & 0x7F, nil
}
