package display

import (
	"errors"
	"math"
	"strings"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCF2119 control bytes and instruction prefixes. Every I²C transaction starts with a
// control byte (Co RS 000000); the driver uses Co = 0.
const (
	pcf2119CtrlInstr uint8 = 0x00
	pcf2119CtrlData  uint8 = 0x40

	pcf2119CmdClear    uint8 = 0x01
	pcf2119CmdHome     uint8 = 0x02
	pcf2119CmdEntry    uint8 = 0x04
	pcf2119CmdDisplay  uint8 = 0x08
	pcf2119CmdShift    uint8 = 0x10
	pcf2119CmdFunction uint8 = 0x20
	pcf2119CmdCGRAM    uint8 = 0x40
	pcf2119CmdDDRAM    uint8 = 0x80

	pcf2119Chunk = 96 // data bytes per transaction
)

// PCF2119 chip variants for NewPCF2119Minimal and NewPCF2119Full.
const (
	// PCF2119Variant2119 is the PCF2119x: 2 x 16 characters, 160 icons.
	PCF2119Variant2119 = 2119
	// PCF2119Variant2113 is the PCF2113x: 2 x 12 characters, 120 icons.
	PCF2119Variant2113 = 2113
)

// PCF2119 layouts for Configure.
const (
	// PCF2119Layout2Lines is 2 lines (default).
	PCF2119Layout2Lines = 0
	// PCF2119Layout1Line is 1 line of twice the columns.
	PCF2119Layout1Line = 1
	// PCF2119Layout1LineMux9 is 1 line, MUX 1:9 (only line 1 is shown).
	PCF2119Layout1LineMux9 = 2
)

// PCF2119Rows is the number of lines of the default layout.
const PCF2119Rows = 2

// ErrPCF2119InvalidArgument is returned for an unknown variant, a character set not available
// for the variant, an LCD voltage outside 2.2 .. 6.5 V, or an out-of-range layout, index or
// pattern.
var ErrPCF2119InvalidArgument = errors.New("pcf2119: invalid argument")

var pcf2119TCCode = [4]uint8{0, 2, 1, 3}

func pcf2119VlcdCode(volts float64) (uint8, error) {
	if volts < 2.2 || volts > 6.5 {
		return 0, ErrPCF2119InvalidArgument
	}
	code := int(math.Floor((volts-1.82)/0.08 + 0.5))
	if code > 58 {
		code = 58
	}
	return uint8(code), nil
}

// PCF2119Minimal is the PCF2119x / PCF2113x character LCD controller/driver — minimal interface.
//
// Drives a 2 x 16 (PCF2119x) or 2 x 12 (PCF2113x) character LCD with icons. The chip is the
// successor of the PCF2116 (HD44780-style instructions, control-byte framing) with an extended
// instruction table (H = 1) for icons, software-set LCD voltage, temperature compensation and
// display mirroring. The driver uses the plain Connection.Write with Co = 0: 0x00 followed by an
// instruction byte, or 0x40 followed by data bytes. It never reads the busy flag; every
// instruction is followed by a fixed wait (40 µs, 2 ms after Clear / Return Home).
//
// The I²C address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the chip supports 400 kHz at most.
// The PCF2119 needs an external reset on its POR pin, which the driver does not drive.
type PCF2119Minimal struct {
	connection connection.Connection
	variant    int
	charset    byte
	offset     uint8
	fullcols   int
	nicons     int
	iaddr      int
	layout     int
	columns    int
	starts     []uint8
	va, vb     uint8
	stages     uint8
	tc         uint8
	screen     uint8
	dispCfg    uint8
	iconCtl    uint8
	display    uint8
	entry      uint8
	ddram      uint8
	icons      [32]uint8
	iblink     [32]uint8
}

// NewPCF2119Minimal creates the driver and runs the initialisation by instruction (works with
// and without the external reset), zeroes the CGRAM (it also holds the icons), clears the
// display and switches it on.
//
// variant is PCF2119Variant2119 or PCF2119Variant2113; charset is the character ROM of the type
// number ("A", "D", "F", "I", "R", "S" for the PCF2119, "A", "D", "E", "W" for the PCF2113).
// vlcd is the internal LCD voltage in volts (2.2 .. 6.5), or 0 to leave the generator off: that
// is right for modules with an external VLCD supply, because switching the generator on against
// an external supply damages the chip. A module without an external supply shows nothing until
// vlcd is given.
//
// connection must be bound to the chip's 7-bit address (400 kHz maximum).
func NewPCF2119Minimal(t connection.Connection, variant int, charset string, vlcd float64) (*PCF2119Minimal, error) {
	return newPCF2119(t, variant, charset, vlcd)
}

func newPCF2119(t connection.Connection, variant int, charset string, vlcd float64) (*PCF2119Minimal, error) {
	allowed := "ADFIRS"
	d := &PCF2119Minimal{connection: t, variant: variant, display: 0x0C, entry: 0x06, stages: 4}
	switch variant {
	case PCF2119Variant2119:
		d.fullcols, d.nicons = 16, 160
	case PCF2119Variant2113:
		allowed = "ADEW"
		d.fullcols, d.nicons = 12, 120
	default:
		return nil, ErrPCF2119InvalidArgument
	}
	cs := strings.ToUpper(charset)
	if len(cs) != 1 || !strings.Contains(allowed, cs) {
		return nil, ErrPCF2119InvalidArgument
	}
	d.charset = cs[0]
	if strings.Contains("EFRS", cs) {
		d.offset = 0x80
	}
	d.iaddr = d.nicons / 5
	d.applyLayout()
	if vlcd != 0 {
		code, err := pcf2119VlcdCode(vlcd)
		if err != nil {
			return nil, err
		}
		d.va = code
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *PCF2119Minimal) applyLayout() {
	switch d.layout {
	case PCF2119Layout1Line:
		d.columns, d.starts = 2*d.fullcols, []uint8{0x00}
	case PCF2119Layout1LineMux9:
		d.columns, d.starts = d.fullcols, []uint8{0x00}
	default:
		d.columns, d.starts = d.fullcols, []uint8{0x00, 0x40}
	}
}

func (d *PCF2119Minimal) functionByte(h uint8) uint8 {
	var m, sl uint8 = 1, 0
	if d.layout == PCF2119Layout1Line {
		m = 0
	}
	if d.layout == PCF2119Layout1LineMux9 {
		sl = 1
	}
	return pcf2119CmdFunction | 0x10 | m<<2 | sl<<1 | h
}

func (d *PCF2119Minimal) instr(b uint8, wait time.Duration) error {
	if err := d.connection.Write([]byte{pcf2119CtrlInstr, b}); err != nil {
		return err
	}
	time.Sleep(wait)
	return nil
}

func (d *PCF2119Minimal) data(codes []byte) error {
	for len(codes) > 0 {
		n := len(codes)
		if n > pcf2119Chunk {
			n = pcf2119Chunk
		}
		buf := make([]byte, 0, 1+n)
		buf = append(buf, pcf2119CtrlData)
		buf = append(buf, codes[:n]...)
		if err := d.connection.Write(buf); err != nil {
			return err
		}
		time.Sleep(40 * time.Microsecond)
		codes = codes[n:]
	}
	return nil
}

func (d *PCF2119Minimal) instrs(wait time.Duration, bytes ...uint8) error {
	for _, b := range bytes {
		if err := d.instr(b, wait); err != nil {
			return err
		}
	}
	return nil
}

func (d *PCF2119Minimal) initSequence() error {
	const short = 40 * time.Microsecond
	time.Sleep(2 * time.Millisecond) // reset busy time
	if err := d.instr(0x30, 2*time.Millisecond); err != nil {
		return err
	}
	if err := d.instr(0x30, 2*time.Millisecond); err != nil {
		return err
	}
	if err := d.instr(0x30, short); err != nil {
		return err
	}
	if err := d.instr(d.functionByte(1), short); err != nil {
		return err
	}
	if err := d.instrs(short, 0x02|d.screen, 0x04|d.dispCfg, 0x08|d.iconCtl,
		0x10|pcf2119TCCode[d.tc], 0x40|(d.stages-2), 0x80|d.va, 0xC0|d.vb); err != nil {
		return err
	}
	if err := d.instrs(short, d.functionByte(0), pcf2119CmdDisplay, pcf2119CmdDDRAM, pcf2119CmdCGRAM); err != nil {
		return err
	}
	if err := d.data(make([]byte, 128)); err != nil {
		return err
	}
	d.entry = 0x06
	if err := d.clearDisplay(); err != nil {
		return err
	}
	if err := d.instr(d.entry, short); err != nil {
		return err
	}
	d.display = 0x0C
	return d.instr(d.display, short)
}

func (d *PCF2119Minimal) clearDisplay() error {
	const short = 40 * time.Microsecond
	if d.charset == 'R' {
		// Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
		blanks := make([]byte, 80)
		for i := range blanks {
			blanks[i] = 0xA0
		}
		if err := d.instrs(short, 0x06, pcf2119CmdDDRAM); err != nil {
			return err
		}
		if err := d.data(blanks); err != nil {
			return err
		}
		if err := d.instr(pcf2119CmdHome, 2*time.Millisecond); err != nil {
			return err
		}
		d.entry = 0x06 | (d.entry & 1)
		if err := d.instr(d.entry, short); err != nil {
			return err
		}
	} else if err := d.instr(pcf2119CmdClear, 2*time.Millisecond); err != nil {
		return err
	}
	d.ddram = 0
	return nil
}

func (d *PCF2119Minimal) advance(n int) {
	if d.entry&2 != 0 {
		d.ddram = uint8(int(d.ddram)+n) & 0x7F
	} else {
		d.ddram = uint8(int(d.ddram)-n) & 0x7F
	}
}

// Rows returns the number of display rows of the current layout.
func (d *PCF2119Minimal) Rows() int { return len(d.starts) }

// Columns returns the number of characters per line of the current layout.
func (d *PCF2119Minimal) Columns() int { return d.columns }

// Clear clears the display (2 ms); the cursor goes to the top left. Character set R shows the
// 0x20 glyph after Clear display, so the driver fills the DDRAM with the blank 0xA0 instead.
func (d *PCF2119Minimal) Clear() error { return d.clearDisplay() }

// Home returns the cursor (and a shifted display) to the home position (waits 2 ms).
func (d *PCF2119Minimal) Home() error {
	d.ddram = 0
	return d.instr(pcf2119CmdHome, 2*time.Millisecond)
}

// SetCursor moves the cursor to (col, row). Out-of-range positions are ignored.
func (d *PCF2119Minimal) SetCursor(col, row int) error {
	if col < 0 || row < 0 || col >= d.columns || row >= len(d.starts) {
		return nil
	}
	d.ddram = d.starts[row] + uint8(col)
	return d.instr(pcf2119CmdDDRAM|d.ddram, 40*time.Microsecond)
}

// Write writes text at the cursor in one data transaction per 96 characters. ASCII 0x20 .. 0x7E
// is written as is (offset by 0x80 for the character sets E, F, R and S, whose ROM holds ASCII at
// 0xA0 .. 0xFF); any other character becomes '?'. The cursor does not wrap to the next line.
func (d *PCF2119Minimal) Write(text string) error {
	codes := make([]byte, 0, len(text))
	for _, r := range text {
		c := byte('?')
		if r >= 0x20 && r <= 0x7E {
			c = byte(r)
		}
		codes = append(codes, c|d.offset)
	}
	if len(codes) == 0 {
		return nil
	}
	if err := d.data(codes); err != nil {
		return err
	}
	d.advance(len(codes))
	return nil
}

// WriteChar writes one raw character code (including the CGRAM codes 0..15) at the cursor.
func (d *PCF2119Minimal) WriteChar(code uint8) error {
	if err := d.data([]byte{code}); err != nil {
		return err
	}
	d.advance(1)
	return nil
}

// PrintAt moves the cursor to (col, row) and writes text.
func (d *PCF2119Minimal) PrintAt(col, row int, text string) error {
	if err := d.SetCursor(col, row); err != nil {
		return err
	}
	return d.Write(text)
}

// PCF2119Full is the PCF2119x / PCF2113x character LCD controller/driver — full interface.
//
// It extends PCF2119Minimal with the display layouts, display control (on/off, cursor, blink,
// entry mode, shifts), the LCD voltage generator (character and icon voltage, stages,
// temperature coefficient), 160 / 120 icons with blink, mirroring, 16 user characters (CGRAM),
// raw character writes, re-initialisation and the optional busy-flag read-back.
//
// Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink
// phase of the icons; CreateChar on these codes overwrites icons.
type PCF2119Full struct {
	*PCF2119Minimal
}

// NewPCF2119Full creates the full driver and runs the initialisation sequence; the arguments are
// those of NewPCF2119Minimal.
func NewPCF2119Full(t connection.Connection, variant int, charset string, vlcd float64) (*PCF2119Full, error) {
	m, err := newPCF2119(t, variant, charset, vlcd)
	if err != nil {
		return nil, err
	}
	return &PCF2119Full{m}, nil
}

// Configure selects the display layout (Function set): PCF2119Layout2Lines, PCF2119Layout1Line or
// PCF2119Layout1LineMux9. Rows and Columns follow.
func (d *PCF2119Full) Configure(layout int) error {
	if layout < PCF2119Layout2Lines || layout > PCF2119Layout1LineMux9 {
		return ErrPCF2119InvalidArgument
	}
	d.layout = layout
	d.applyLayout()
	return d.instr(d.functionByte(0), 40*time.Microsecond)
}

// ResetByInstruction runs the initialisation sequence again with the current layout and voltage
// settings. It clears the text, the CGRAM and the icons.
func (d *PCF2119Full) ResetByInstruction() error {
	d.icons = [32]uint8{}
	d.iblink = [32]uint8{}
	return d.initSequence()
}

func (d *PCF2119Full) setDisplayBit(mask uint8, on bool) error {
	if on {
		d.display |= mask
	} else {
		d.display &^= mask
	}
	d.display = d.display&0x07 | pcf2119CmdDisplay
	return d.instr(d.display, 40*time.Microsecond)
}

// Display turns the display on or off (the DDRAM content is kept; the voltage generator stops).
func (d *PCF2119Full) Display(on bool) error { return d.setDisplayBit(0x04, on) }

// Cursor shows or hides the cursor (underline) and its blinking.
func (d *PCF2119Full) Cursor(on, blink bool) error {
	if err := d.setDisplayBit(0x02, on); err != nil {
		return err
	}
	return d.setDisplayBit(0x01, blink)
}

// SetEntryMode sets the cursor direction (increment: address + 1 after a write) and whether the
// display shifts on every write.
func (d *PCF2119Full) SetEntryMode(increment, shift bool) error {
	d.entry = pcf2119CmdEntry
	if increment {
		d.entry |= 2
	}
	if shift {
		d.entry |= 1
	}
	return d.instr(d.entry, 40*time.Microsecond)
}

// ShiftDisplay shifts the whole display one position (the cursor follows).
func (d *PCF2119Full) ShiftDisplay(right bool) error {
	b := pcf2119CmdShift | 0x08
	if right {
		b |= 0x04
	}
	return d.instr(b, 40*time.Microsecond)
}

// ShiftCursor shifts the cursor one position.
func (d *PCF2119Full) ShiftCursor(right bool) error {
	b := pcf2119CmdShift
	if right {
		b |= 0x04
		d.ddram = (d.ddram + 1) & 0x7F
	} else {
		d.ddram = (d.ddram - 1) & 0x7F
	}
	return d.instr(b, 40*time.Microsecond)
}

// ext sends Function set H = 1, the instructions, then Function set H = 0.
func (d *PCF2119Full) ext(instructions ...uint8) error {
	const short = 40 * time.Microsecond
	if err := d.instr(d.functionByte(1), short); err != nil {
		return err
	}
	if err := d.instrs(short, instructions...); err != nil {
		return err
	}
	return d.instr(d.functionByte(0), short)
}

// SetVlcd sets the LCD voltage VA of the character mode: 2.2 .. 6.5 V (never above 6.5 V), or 0
// to switch the generator off (external VLCD supply).
func (d *PCF2119Full) SetVlcd(volts float64) error {
	var code uint8
	if volts != 0 {
		c, err := pcf2119VlcdCode(volts)
		if err != nil {
			return err
		}
		code = c
	}
	d.va = code
	return d.ext(0x80 | d.va)
}

// SetIconVlcd sets the LCD voltage VB used in the icon mode: 2.2 .. 6.5 V, or 0 for generator off.
func (d *PCF2119Full) SetIconVlcd(volts float64) error {
	var code uint8
	if volts != 0 {
		c, err := pcf2119VlcdCode(volts)
		if err != nil {
			return err
		}
		code = c
	}
	d.vb = code
	return d.ext(0xC0 | d.vb)
}

// SetVoltageMultiplier sets the number of stages of the high-voltage generator: 2, 3 or 4 (reset
// value 4).
func (d *PCF2119Full) SetVoltageMultiplier(stages int) error {
	if stages < 2 || stages > 4 {
		return ErrPCF2119InvalidArgument
	}
	d.stages = uint8(stages)
	return d.ext(0x40 | (d.stages - 2))
}

// SetTemperatureCoefficient sets the temperature coefficient of the LCD voltage: level 0..3 =
// -0.16, -0.18, -0.21, -0.24 %/K.
func (d *PCF2119Full) SetTemperatureCoefficient(level int) error {
	if level < 0 || level > 3 {
		return ErrPCF2119InvalidArgument
	}
	d.tc = uint8(level)
	return d.ext(0x10 | pcf2119TCCode[level])
}

// SetOrientation mirrors the display columns (P) and/or rows (Q); both = rotate by 180 degrees.
func (d *PCF2119Full) SetOrientation(mirrorColumns, mirrorRows bool) error {
	d.dispCfg = 0
	if mirrorColumns {
		d.dispCfg |= 2
	}
	if mirrorRows {
		d.dispCfg |= 1
	}
	return d.ext(0x04 | d.dispCfg)
}

// SetScreen selects the split-screen column connection (L bit).
func (d *PCF2119Full) SetScreen(mirrored bool) error {
	d.screen = 0
	if mirrored {
		d.screen = 1
	}
	return d.ext(0x02 | d.screen)
}

// cgramWrite writes data into the CGRAM from address (0..127) and restores the DDRAM address.
func (d *PCF2119Full) cgramWrite(address uint8, data []byte) error {
	const short = 40 * time.Microsecond
	fix := d.entry&3 != 2
	if fix {
		if err := d.instr(0x06, short); err != nil {
			return err
		}
	}
	if err := d.instrs(short, pcf2119CmdDDRAM|(address&0x40), pcf2119CmdCGRAM|(address&0x3F)); err != nil {
		return err
	}
	if err := d.data(data); err != nil {
		return err
	}
	if err := d.instr(pcf2119CmdDDRAM|d.ddram, short); err != nil {
		return err
	}
	if fix {
		return d.instr(d.entry, short)
	}
	return nil
}

func (d *PCF2119Full) writeOddPhase(start, count int) error {
	buf := make([]byte, count)
	for i := 0; i < count; i++ {
		buf[i] = d.icons[start+i] &^ d.iblink[start+i] & 0x1F
	}
	return d.cgramWrite(uint8(32+start), buf)
}

// CreateChar defines a user character (CGRAM) and restores the DDRAM address. index is 0..15
// (0..3 / 4..7 double as icon patterns); rows holds 8 row patterns of 5 bits (bit 4 = leftmost
// pixel), the 8th row is ORed with the cursor.
func (d *PCF2119Full) CreateChar(index int, rows []byte) error {
	if index < 0 || index > 15 || len(rows) != 8 {
		return ErrPCF2119InvalidArgument
	}
	buf := make([]byte, 8)
	for i, r := range rows {
		buf[i] = r & 0x1F
	}
	return d.cgramWrite(uint8(index*8), buf)
}

// SetIconMode sets the icon control bits IM (iconsOnly), IB (blink) and DM (direct). Switching
// the blink on writes the blink-phase icon bytes. direct sets VLCD = VDD2 and must NOT be used
// with an external VLCD supply.
func (d *PCF2119Full) SetIconMode(iconsOnly, blink, direct bool) error {
	wasBlinking := d.iconCtl&2 != 0
	d.iconCtl = 0
	if iconsOnly {
		d.iconCtl |= 4
	}
	if blink {
		d.iconCtl |= 2
	}
	if direct {
		d.iconCtl |= 1
	}
	if err := d.ext(0x08 | d.iconCtl); err != nil {
		return err
	}
	if blink && !wasBlinking {
		return d.writeOddPhase(0, d.iaddr)
	}
	return nil
}

// SetIcon switches one icon on or off. index is 0..159 (PCF2113: 0..119); with blink the icon
// blinks while the icon blink is enabled (SetIconMode).
func (d *PCF2119Full) SetIcon(index int, on, blink bool) error {
	if index < 0 || index >= d.nicons {
		return ErrPCF2119InvalidArgument
	}
	a := index / 5
	bit := uint8(1) << uint(4-index%5)
	if on {
		d.icons[a] |= bit
	} else {
		d.icons[a] &^= bit
	}
	if on && blink {
		d.iblink[a] |= bit
	} else {
		d.iblink[a] &^= bit
	}
	if err := d.cgramWrite(uint8(a), []byte{d.icons[a]}); err != nil {
		return err
	}
	if d.iconCtl&2 != 0 {
		return d.writeOddPhase(a, 1)
	}
	return nil
}

// ClearIcons switches all icons off.
func (d *PCF2119Full) ClearIcons() error {
	d.icons = [32]uint8{}
	d.iblink = [32]uint8{}
	if err := d.cgramWrite(0, make([]byte, d.iaddr)); err != nil {
		return err
	}
	if d.iconCtl&2 != 0 {
		return d.writeOddPhase(0, d.iaddr)
	}
	return nil
}

// WriteChars writes raw character codes at the cursor (one data transaction per 96 codes).
func (d *PCF2119Full) WriteChars(codes []byte) error {
	if len(codes) == 0 {
		return nil
	}
	if err := d.data(codes); err != nil {
		return err
	}
	d.advance(len(codes))
	return nil
}

// ReadBusy reads the busy flag and the 7-bit address counter: it writes the control byte 0x00,
// then reads one byte without releasing the bus. It needs a connection that can read.
func (d *PCF2119Full) ReadBusy() (busy bool, address uint8, err error) {
	b, err := d.connection.WriteRead([]byte{0x00}, 1)
	if err != nil {
		return false, 0, err
	}
	return b[0]&0x80 != 0, b[0] & 0x7F, nil
}
