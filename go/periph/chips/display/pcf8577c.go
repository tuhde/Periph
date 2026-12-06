package display

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCF8577CI2CAddress is the fixed 7-bit I²C address of the PCF8577C.
const PCF8577CI2CAddress uint8 = 0x3A

// PCF8577CSegments is the number of segments of one device.
const PCF8577CSegments = 32

const pcf8577cMode uint8 = 0x80

// Errors returned for out-of-range arguments.
var (
	ErrPCF8577CSegment    = errors.New("PCF8577C: segment must be 1..32")
	ErrPCF8577CData       = errors.New("PCF8577C: data must be 1..4 bytes")
	ErrPCF8577CBackplane  = errors.New("PCF8577C: backplane must be 1 or 2")
	ErrPCF8577CBank       = errors.New("PCF8577C: bank must be 0 or 1")
	ErrPCF8577CSubaddress = errors.New("PCF8577C: subaddress must be 0..7")
	ErrPCF8577CVector     = errors.New("PCF8577C: sbv must be 0..63")
)

func pcf8577cMaskBytes(bits uint32) []byte {
	return []byte{byte(bits), byte(bits >> 8), byte(bits >> 16), byte(bits >> 24)}
}

// PCF8577CMinimal is the PCF8577C 32/64-segment LCD direct/duplex driver
// (NXP) — minimal interface.
//
// It drives a 32-segment direct-drive LCD. The chip is write-only over I²C;
// every transaction is [control byte] [segment byte]…, where the control byte
// is MODE BANK V5..V0 (direct/duplex, displayed bank, segment byte vector).
type PCF8577CMinimal struct {
	conn connection.Connection
	mode uint8
	bank uint8
	sub  uint8
	// masks shadows the even (bank A / BP1) and odd (bank B / BP2) registers.
	masks [2]uint32
}

// NewPCF8577CMinimal creates a PCF8577CMinimal and blanks the display in one
// transaction: control byte 0x00 (direct drive, bank A, subaddress 0)
// followed by four zero bytes. Wait at least 1 ms after power-on before
// calling it.
func NewPCF8577CMinimal(conn connection.Connection) (*PCF8577CMinimal, error) {
	d := &PCF8577CMinimal{conn: conn}
	if err := d.writeDirect(0, 0); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *PCF8577CMinimal) control(register uint8) uint8 {
	return d.mode | d.bank<<6 | d.sub<<3 | register&0x07
}

func (d *PCF8577CMinimal) writeDirect(bank uint8, bits uint32) error {
	d.masks[bank] = bits
	return d.conn.Write(append([]byte{d.control(bank)}, pcf8577cMaskBytes(bits)...))
}

func (d *PCF8577CMinimal) writeDuplexRaw(bp1, bp2 uint32) error {
	d.masks = [2]uint32{bp1, bp2}
	a, b := pcf8577cMaskBytes(bp1), pcf8577cMaskBytes(bp2)
	return d.conn.Write([]byte{d.control(0), a[0], b[0], a[1], b[1], a[2], b[2], a[3], b[3]})
}

func (d *PCF8577CMinimal) current() uint32 {
	if d.mode != 0 {
		return d.masks[0]
	}
	return d.masks[d.bank]
}

// WriteSegments writes all 32 segments in one transaction; bit 0 = S1 … bit
// 31 = S32, 1 = on. In duplex mode (Full interface) it loads backplane 1 and
// keeps backplane 2.
func (d *PCF8577CMinimal) WriteSegments(bits uint32) error {
	if d.mode != 0 {
		return d.writeDuplexRaw(bits, d.masks[1])
	}
	return d.writeDirect(d.bank, bits)
}

// Clear switches all segments off (one transaction).
func (d *PCF8577CMinimal) Clear() error {
	return d.WriteSegments(0)
}

// SetSegment switches one segment (1–32) on or off; the others keep their
// state. It updates the shadow copy and writes all four segment bytes.
func (d *PCF8577CMinimal) SetSegment(segment uint8, on bool) error {
	if segment < 1 || segment > PCF8577CSegments {
		return ErrPCF8577CSegment
	}
	bit := uint32(1) << (segment - 1)
	bits := d.current()
	if on {
		bits |= bit
	} else {
		bits &^= bit
	}
	return d.WriteSegments(bits)
}

// WriteRaw writes one to four raw segment bytes into bank A, starting at
// register 0 (S1–S8, S9–S16, S17–S24, S25–S32; bit 0 = lowest segment of the
// byte).
func (d *PCF8577CMinimal) WriteRaw(data []byte) error {
	if len(data) < 1 || len(data) > 4 {
		return ErrPCF8577CData
	}
	for i, v := range data {
		d.masks[0] = d.masks[0]&^(0xFF<<(8*uint(i))) | uint32(v)<<(8*uint(i))
	}
	return d.conn.Write(append([]byte{d.control(0)}, data...))
}

// PCF8577CFull extends PCF8577CMinimal with duplex drive (64 segments), the
// two display memories, cascade subaddressing, raw writes with an explicit
// segment byte vector and the output-expander use.
//
// The driver keeps a shadow of both memories (direct drive: bank A / B,
// duplex: BP1 / BP2 — the register layout is identical), so single-segment
// updates never read the chip. Switching MODE does not rewrite the data.
type PCF8577CFull struct {
	*PCF8577CMinimal
}

// NewPCF8577CFull creates a PCF8577CFull and blanks the display (see
// NewPCF8577CMinimal).
func NewPCF8577CFull(conn connection.Connection) (*PCF8577CFull, error) {
	m, err := NewPCF8577CMinimal(conn)
	if err != nil {
		return nil, err
	}
	return &PCF8577CFull{PCF8577CMinimal: m}, nil
}

// SetMode selects direct (32 segments) or duplex (64 segments) drive. It
// sends the control byte alone; the segment registers are unchanged.
func (d *PCF8577CFull) SetMode(duplex bool) error {
	d.mode = 0
	if duplex {
		d.mode = pcf8577cMode
	}
	return d.conn.Write([]byte{d.control(0)})
}

// WriteDuplex writes both backplane masks (bit 0 = S1). In duplex mode this
// is one eight-byte transaction [bp1_0, bp2_0, bp1_1, bp2_1, …]; in direct
// drive the data go to bank A (bp1) and bank B (bp2) in two transactions.
func (d *PCF8577CFull) WriteDuplex(bp1, bp2 uint32) error {
	if d.mode == 0 {
		if err := d.writeDirect(0, bp1); err != nil {
			return err
		}
		return d.writeDirect(1, bp2)
	}
	return d.writeDuplexRaw(bp1, bp2)
}

// SetSegmentDuplex switches one segment (1–32) of one backplane (1 or 2) on
// or off.
func (d *PCF8577CFull) SetSegmentDuplex(segment, backplane uint8, on bool) error {
	if segment < 1 || segment > PCF8577CSegments {
		return ErrPCF8577CSegment
	}
	if backplane != 1 && backplane != 2 {
		return ErrPCF8577CBackplane
	}
	bit := uint32(1) << (segment - 1)
	masks := d.masks
	if on {
		masks[backplane-1] |= bit
	} else {
		masks[backplane-1] &^= bit
	}
	return d.WriteDuplex(masks[0], masks[1])
}

// WriteBank loads one display memory (bank 0 = even registers / BP1, 1 = odd
// registers / BP2) without changing which one is displayed.
func (d *PCF8577CFull) WriteBank(bank uint8, bits uint32) error {
	if bank > 1 {
		return ErrPCF8577CBank
	}
	if d.mode != 0 {
		masks := d.masks
		masks[bank] = bits
		return d.WriteDuplex(masks[0], masks[1])
	}
	return d.writeDirect(bank, bits)
}

// ShowBank displays bank A (0) or B (1) in direct drive. It sends the
// control byte alone, so the segment data stay untouched.
func (d *PCF8577CFull) ShowBank(bank uint8) error {
	if bank > 1 {
		return ErrPCF8577CBank
	}
	d.bank = bank
	return d.conn.Write([]byte{d.control(0)})
}

// SetSubaddress selects the cascaded device (0–7) for the following writes
// (SBV bits V5:V3 of every control byte). It makes no bus access.
func (d *PCF8577CFull) SetSubaddress(subaddress uint8) error {
	if subaddress > 7 {
		return ErrPCF8577CSubaddress
	}
	d.sub = subaddress
	return nil
}

// WriteRawAt writes raw segment bytes starting at the explicit segment byte
// vector sbv (0–63: subaddress << 3 | register). The control byte carries the
// current MODE and BANK bits; the shadow copy is not updated. Empty data
// sends the control byte only.
func (d *PCF8577CFull) WriteRawAt(sbv uint8, data []byte) error {
	if sbv > 63 {
		return ErrPCF8577CVector
	}
	return d.conn.Write(append([]byte{d.mode | d.bank<<6 | sbv}, data...))
}

// OutputExpander uses the segment outputs as an I²C output expander;
// identical to WriteSegments (LCD bias levels apply, not logic levels).
func (d *PCF8577CFull) OutputExpander(bits uint32) error {
	return d.WriteSegments(bits)
}
