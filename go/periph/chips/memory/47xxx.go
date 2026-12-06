package memory

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// 47XXX constants.
const (
	eeram47xxxDefaultChunk = 30
	eeram47xxxRegStatus    = 0x00
	eeram47xxxRegCommand   = 0x55
	eeram47xxxCmdStore     = 0x33
	eeram47xxxCmdRecall    = 0xDD
	eeram47xxxAM           = 0x80
	eeram47xxxBPMask       = 0x1C
	eeram47xxxASE          = 0x02
	eeram47xxxEvent        = 0x01
)

// ErrEERAM47XXXRange is returned when an address or range lies outside the
// array (the hardware would silently wrap around).
var ErrEERAM47XXXRange = errors.New("47xxx: address range outside array")

// ErrEERAM47XXXSize is returned for a size other than 512 or 2048.
var ErrEERAM47XXXSize = errors.New("47xxx: size must be 512 or 2048")

// EERAM47XXXMinimal is the 47L04/47C04/47L16/47C16 4/16 Kbit I²C EERAM —
// minimal interface.
//
// An SRAM that is copied to a backup EEPROM automatically on power loss
// (Auto-Store, needs a VCAP capacitor) and back at power-up. SRAM accesses
// complete at bus speed: no write cycle, no ACK polling. This type only uses
// the SRAM address and never touches the control registers. The connection
// must be a RegisterConnection with a 2-byte register width
// (connection.NewI2CConnectionWithWidth(bus, addr, 2, nil, nil)) at address
// 0x50, 0x52, 0x54 or 0x56. A write to a block-protected address is NACKed by
// the chip and surfaces as the bus layer's error.
type EERAM47XXXMinimal struct {
	connection connection.RegisterConnection
	size       int
}

// NewEERAM47XXXMinimal creates a driver bound to conn for an array of size
// bytes (512 for 47X04, 2048 for 47X16). No bus traffic occurs.
func NewEERAM47XXXMinimal(conn connection.RegisterConnection, size int) (*EERAM47XXXMinimal, error) {
	if size != 512 && size != 2048 {
		return nil, ErrEERAM47XXXSize
	}
	return &EERAM47XXXMinimal{connection: conn, size: size}, nil
}

// ReadUserByte reads one byte (random read). Returns ErrEERAM47XXXRange for
// an out-of-range address.
func (d *EERAM47XXXMinimal) ReadUserByte(address int) (byte, error) {
	if address < 0 || address >= d.size {
		return 0, ErrEERAM47XXXRange
	}
	buf, err := d.connection.ReadReg(uint32(address), 1)
	if err != nil {
		return 0, err
	}
	return buf[0], nil
}

// WriteUserByte writes one byte (byte write); it returns when the transfer
// completes (no polling needed). Returns ErrEERAM47XXXRange for an
// out-of-range address.
func (d *EERAM47XXXMinimal) WriteUserByte(address int, value byte) error {
	if address < 0 || address >= d.size {
		return ErrEERAM47XXXRange
	}
	return d.connection.WriteReg(uint32(address), []byte{value})
}

// EERAM47XXXFull is the 47XXX full interface. Extends EERAM47XXXMinimal with
// chunked sequential read/write, fill, the STATUS register and the software
// Store / Recall commands.
type EERAM47XXXFull struct {
	*EERAM47XXXMinimal
	control  connection.RegisterConnection
	maxChunk int
}

// NewEERAM47XXXFull creates a full driver. conn is the SRAM connection
// (2-byte register width, 0x50–0x56); control is a RegisterConnection with a
// 1-byte register width at the control address (0x18–0x1E, SRAM address −
// 0x38). MaxChunk defaults to 30.
func NewEERAM47XXXFull(conn connection.RegisterConnection, size int, control connection.RegisterConnection) (*EERAM47XXXFull, error) {
	m, err := NewEERAM47XXXMinimal(conn, size)
	if err != nil {
		return nil, err
	}
	return &EERAM47XXXFull{EERAM47XXXMinimal: m, control: control, maxChunk: eeram47xxxDefaultChunk}, nil
}

// MaxChunk returns the maximum data bytes per bus transaction (default 30;
// Arduino Wire limits transfers to 32 bytes including the 2 address bytes).
func (d *EERAM47XXXFull) MaxChunk() int { return d.maxChunk }

// SetMaxChunk sets the maximum data bytes per bus transaction (must be ≥ 1).
func (d *EERAM47XXXFull) SetMaxChunk(n int) error {
	if n < 1 {
		return errors.New("47xxx: max chunk must be >= 1")
	}
	d.maxChunk = n
	return nil
}

// Size returns the array size in bytes (512 or 2048).
func (d *EERAM47XXXFull) Size() int { return d.size }

func (d *EERAM47XXXFull) checkRange(address, length int) error {
	if address < 0 || length < 0 || address+length > d.size {
		return ErrEERAM47XXXRange
	}
	return nil
}

// Read performs a sequential read of length bytes starting at address, split
// into transactions of at most MaxChunk bytes. The range must lie inside the
// array.
func (d *EERAM47XXXFull) Read(address, length int) ([]byte, error) {
	if err := d.checkRange(address, length); err != nil {
		return nil, err
	}
	out := make([]byte, 0, length)
	for length > 0 {
		n := length
		if n > d.maxChunk {
			n = d.maxChunk
		}
		buf, err := d.connection.ReadReg(uint32(address), n)
		if err != nil {
			return nil, err
		}
		out = append(out, buf...)
		address += n
		length -= n
	}
	return out, nil
}

// Write performs a sequential write of data starting at address, split into
// transactions of at most MaxChunk bytes. The range must lie inside the array.
func (d *EERAM47XXXFull) Write(address int, data []byte) error {
	if err := d.checkRange(address, len(data)); err != nil {
		return err
	}
	for off := 0; off < len(data); {
		n := len(data) - off
		if n > d.maxChunk {
			n = d.maxChunk
		}
		if err := d.connection.WriteReg(uint32(address+off), data[off:off+n]); err != nil {
			return err
		}
		off += n
	}
	return nil
}

// Fill writes value over length bytes starting at address (chunked).
func (d *EERAM47XXXFull) Fill(address, length int, value byte) error {
	if err := d.checkRange(address, length); err != nil {
		return err
	}
	for length > 0 {
		n := length
		if n > d.maxChunk {
			n = d.maxChunk
		}
		buf := make([]byte, n)
		for i := range buf {
			buf[i] = value
		}
		if err := d.connection.WriteReg(uint32(address), buf); err != nil {
			return err
		}
		address += n
		length -= n
	}
	return nil
}

// ReadStatus reads the STATUS register (bit 7 AM, bits 4:2 BP, bit 1 ASE,
// bit 0 EVENT).
func (d *EERAM47XXXFull) ReadStatus() (byte, error) {
	buf, err := d.control.ReadReg(eeram47xxxRegStatus, 1)
	if err != nil {
		return 0, err
	}
	return buf[0], nil
}

func (d *EERAM47XXXFull) writeStatus(value byte) error {
	if err := d.control.WriteReg(eeram47xxxRegStatus, []byte{value}); err != nil {
		return err
	}
	time.Sleep(time.Millisecond) // TWC ≤ 1 ms
	return nil
}

func (d *EERAM47XXXFull) statusFlag(mask byte) (bool, error) {
	s, err := d.ReadStatus()
	return s&mask != 0, err
}

// ArrayModified reports whether the SRAM was written since the last
// Store/Recall (AM bit).
func (d *EERAM47XXXFull) ArrayModified() (bool, error) { return d.statusFlag(eeram47xxxAM) }

// AutoStoreEnabled reports whether Auto-Store on power-down is enabled (ASE bit).
func (d *EERAM47XXXFull) AutoStoreEnabled() (bool, error) { return d.statusFlag(eeram47xxxASE) }

// SetAutoStore enables or disables Auto-Store (read-modify-write of STATUS)
// and waits the STATUS write cycle (TWC, 1 ms).
func (d *EERAM47XXXFull) SetAutoStore(enable bool) error {
	s, err := d.ReadStatus()
	if err != nil {
		return err
	}
	s &= eeram47xxxBPMask | eeram47xxxASE | eeram47xxxEvent
	if enable {
		s |= eeram47xxxASE
	} else {
		s &^= eeram47xxxASE
	}
	return d.writeStatus(s)
}

// Event reports whether a Hardware Store pulse was detected on HS (EVENT bit).
func (d *EERAM47XXXFull) Event() (bool, error) { return d.statusFlag(eeram47xxxEvent) }

// ClearEvent clears the EVENT flag (read-modify-write of STATUS, waits TWC).
func (d *EERAM47XXXFull) ClearEvent() error {
	s, err := d.ReadStatus()
	if err != nil {
		return err
	}
	return d.writeStatus(s & (eeram47xxxBPMask | eeram47xxxASE))
}

// BlockProtect returns BP2:BP0 (0 none … 7 whole array).
func (d *EERAM47XXXFull) BlockProtect() (int, error) {
	s, err := d.ReadStatus()
	return int(s&eeram47xxxBPMask) >> 2, err
}

// SetBlockProtect writes BP2:BP0 (0–7) and waits TWC. 1 = upper 1/64 … 6 =
// upper 1/2, 7 = whole array.
func (d *EERAM47XXXFull) SetBlockProtect(bp int) error {
	if bp < 0 || bp > 7 {
		return errors.New("47xxx: bp must be 0-7")
	}
	s, err := d.ReadStatus()
	if err != nil {
		return err
	}
	return d.writeStatus(s&(eeram47xxxASE|eeram47xxxEvent) | byte(bp)<<2)
}

// Store performs a software Store (SRAM → EEPROM) and waits TSTORE (8 ms for
// 512 bytes, 25 ms for 2048 bytes).
func (d *EERAM47XXXFull) Store() error {
	if err := d.control.WriteReg(eeram47xxxRegCommand, []byte{eeram47xxxCmdStore}); err != nil {
		return err
	}
	if d.size == 512 {
		time.Sleep(8 * time.Millisecond)
	} else {
		time.Sleep(25 * time.Millisecond)
	}
	return nil
}

// Recall performs a software Recall (EEPROM → SRAM) and waits TRECALL (2 ms
// for 512 bytes, 5 ms for 2048 bytes).
func (d *EERAM47XXXFull) Recall() error {
	if err := d.control.WriteReg(eeram47xxxRegCommand, []byte{eeram47xxxCmdRecall}); err != nil {
		return err
	}
	if d.size == 512 {
		time.Sleep(2 * time.Millisecond)
	} else {
		time.Sleep(5 * time.Millisecond)
	}
	return nil
}
