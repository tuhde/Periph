package display

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCF8566 command opcodes (bits 6:0; bit 7 is the continuation bit C).
const (
	pcf8566CmdModeSet      uint8 = 0x40
	pcf8566CmdLoadPtr      uint8 = 0x00
	pcf8566CmdDeviceSelect uint8 = 0x60
	pcf8566CmdBlink        uint8 = 0x70
	pcf8566CmdBankSelect   uint8 = 0x78
	pcf8566Continue        uint8 = 0x80

	pcf8566ModeLP uint8 = 0x10
	pcf8566ModeE  uint8 = 0x08
	pcf8566ModeB  uint8 = 0x04

	pcf8566Columns = 24
)

// M1:M0 and display RAM columns per data byte, indexed by backplanes (1–4).
var (
	pcf8566ModeCodes      = [5]uint8{0, 0x01, 0x02, 0x03, 0x00}
	pcf8566ColumnsPerByte = [5]uint8{0, 8, 4, 3, 2}
)

// PCF8566I2CAddress is the 7-bit I²C address with SA0 = VSS; SA0 = VDD gives 0x3F.
const PCF8566I2CAddress uint8 = 0x3E

// PCF8566 blink frequencies for SetBlink (at fclk = 200 kHz).
const (
	PCF8566BlinkOff   uint8 = 0
	PCF8566Blink2Hz   uint8 = 1
	PCF8566Blink1Hz   uint8 = 2
	PCF8566Blink0_5Hz uint8 = 3
)

// PCF8566 bias values for SetMode.
const (
	PCF8566Bias1_3 uint8 = 0
	PCF8566Bias1_2 uint8 = 1
)

// PCF8566SegDP is the decimal point bit; OR it into a PCF8566SevenSeg byte.
const PCF8566SegDP uint8 = 0x10

// PCF8566SegBlank is a blank digit.
const PCF8566SegBlank uint8 = 0x00

// PCF8566SevenSeg holds the 7-segment bytes for digits 0–9 in the default 1:4
// wiring (bits a c b DP f e g d, MSB first).
var PCF8566SevenSeg = [10]uint8{0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB}

// Errors returned for out-of-range arguments.
var (
	ErrPCF8566Address    = errors.New("PCF8566: address must be 0..23")
	ErrPCF8566Position   = errors.New("PCF8566: position must be 0..11")
	ErrPCF8566Backplanes = errors.New("PCF8566: backplanes must be 1..4")
	ErrPCF8566Bias       = errors.New("PCF8566: bias must be 0 or 1")
	ErrPCF8566Frequency  = errors.New("PCF8566: frequency must be 0..3")
	ErrPCF8566Bank       = errors.New("PCF8566: bank must be 0 or 1")
	ErrPCF8566Subaddress = errors.New("PCF8566: subaddress must be 0..7")
)

func pcf8566ClearBytes(backplanes uint8) int {
	cpb := int(pcf8566ColumnsPerByte[backplanes])
	return (pcf8566Columns + cpb - 1) / cpb
}

// PCF8566Minimal is the PCF8566 24 × 4 universal LCD segment driver (NXP) —
// minimal interface.
//
// It drives an LCD with up to four backplanes and 24 segments (up to twelve
// 7-segment digits). The chip is write-only over I²C; every transaction is
// [command byte]… [data byte]…, where bit 7 of a command byte (C) marks
// whether another command follows.
type PCF8566Minimal struct {
	conn       connection.Connection
	backplanes uint8
}

// NewPCF8566Minimal creates a PCF8566Minimal and runs the initialization
// sequence in one transaction: mode set 0xC8 (1:4 multiplex, 1/3 bias,
// display enabled, normal power, continued) and load data pointer 0 followed
// by 12 zero bytes that clear all 24 columns. Wait at least 1 ms after
// power-on before calling it.
func NewPCF8566Minimal(conn connection.Connection) (*PCF8566Minimal, error) {
	d := &PCF8566Minimal{conn: conn, backplanes: 4}
	buf := make([]byte, 2+pcf8566ClearBytes(4))
	buf[0] = pcf8566Continue | pcf8566CmdModeSet | pcf8566ModeE | pcf8566ModeCodes[4]
	buf[1] = pcf8566CmdLoadPtr
	if err := conn.Write(buf); err != nil {
		return nil, err
	}
	return d, nil
}

// Clear zeroes the display RAM (all segments off) with enough zero bytes to
// cover all 24 columns in the current drive mode.
func (d *PCF8566Minimal) Clear() error {
	buf := make([]byte, 1+pcf8566ClearBytes(d.backplanes))
	buf[0] = pcf8566CmdLoadPtr
	return d.conn.Write(buf)
}

// WriteRaw loads the data pointer with address (0–23) and writes raw display
// data bytes. One byte covers 2 columns in 1:4 mode (8 / 4 / 3 in static /
// 1:2 / 1:3 mode). Empty data sends nothing.
func (d *PCF8566Minimal) WriteRaw(address uint8, data []byte) error {
	if address >= pcf8566Columns {
		return ErrPCF8566Address
	}
	if len(data) == 0 {
		return nil
	}
	buf := make([]byte, 1+len(data))
	buf[0] = pcf8566CmdLoadPtr | address
	copy(buf[1:], data)
	return d.conn.Write(buf)
}

// SetDigit7seg writes one 7-segment byte (bits a c b DP f e g d; see
// PCF8566SevenSeg and PCF8566SegDP) at RAM column position × 2 (1:4 mode).
// position is 0–11.
func (d *PCF8566Minimal) SetDigit7seg(position, segments uint8) error {
	if position >= pcf8566Columns/2 {
		return ErrPCF8566Position
	}
	return d.WriteRaw(position*2, []byte{segments})
}

// PCF8566Full extends PCF8566Minimal with display enable, drive mode and bias,
// power-saving mode, blinking, RAM bank selection and device select for
// cascaded drivers. Every mode-set command is rebuilt from the driver's copy
// of E, LP, bias and drive mode, so changing one field keeps the others.
type PCF8566Full struct {
	*PCF8566Minimal
	enabled     bool
	powerSaving bool
	bias        uint8
}

// NewPCF8566Full creates a PCF8566Full and runs the initialization sequence
// (see NewPCF8566Minimal).
func NewPCF8566Full(conn connection.Connection) (*PCF8566Full, error) {
	m, err := NewPCF8566Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &PCF8566Full{PCF8566Minimal: m, enabled: true, bias: PCF8566Bias1_3}, nil
}

func (d *PCF8566Full) sendMode() error {
	mode := pcf8566CmdModeSet | pcf8566ModeCodes[d.backplanes]
	if d.powerSaving {
		mode |= pcf8566ModeLP
	}
	if d.enabled {
		mode |= pcf8566ModeE
	}
	if d.bias == PCF8566Bias1_2 {
		mode |= pcf8566ModeB
	}
	return d.conn.Write([]byte{mode})
}

// Enable enables the display (mode set with E = 1).
func (d *PCF8566Full) Enable() error {
	d.enabled = true
	return d.sendMode()
}

// Disable blanks the display (E = 0); the RAM contents are kept.
func (d *PCF8566Full) Disable() error {
	d.enabled = false
	return d.sendMode()
}

// SetMode sets the drive mode — backplanes 1 (static), 2 (1:2), 3 (1:3) or
// 4 (1:4 multiplex) — and the bias (PCF8566Bias1_3 or PCF8566Bias1_2).
// Display enable and power-saving are kept.
func (d *PCF8566Full) SetMode(backplanes, bias uint8) error {
	if backplanes < 1 || backplanes > 4 {
		return ErrPCF8566Backplanes
	}
	if bias > 1 {
		return ErrPCF8566Bias
	}
	d.backplanes = backplanes
	d.bias = bias
	return d.sendMode()
}

// SetPowerSaving switches power-saving mode (LP bit) on or off.
func (d *PCF8566Full) SetPowerSaving(on bool) error {
	d.powerSaving = on
	return d.sendMode()
}

// SetBlink sets blinking: frequency 0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz
// (at 200 kHz); alternateBank selects alternate-RAM-bank blinking (static and
// 1:2 only).
func (d *PCF8566Full) SetBlink(frequency uint8, alternateBank bool) error {
	if frequency > 3 {
		return ErrPCF8566Frequency
	}
	cmd := pcf8566CmdBlink | frequency
	if alternateBank {
		cmd |= 0x04
	}
	return d.conn.Write([]byte{cmd})
}

// SetBank selects the RAM bank that stores arriving data (inputBank) and the
// bank that is displayed (outputBank), each 0 or 1 (static and 1:2 only).
func (d *PCF8566Full) SetBank(inputBank, outputBank uint8) error {
	if inputBank > 1 || outputBank > 1 {
		return ErrPCF8566Bank
	}
	return d.conn.Write([]byte{pcf8566CmdBankSelect | inputBank<<1 | outputBank})
}

// DeviceSelect sets the subaddress counter (0–7) for cascaded drivers; it must
// match the A0–A2 pins of the target device.
func (d *PCF8566Full) DeviceSelect(subaddress uint8) error {
	if subaddress > 7 {
		return ErrPCF8566Subaddress
	}
	return d.conn.Write([]byte{pcf8566CmdDeviceSelect | subaddress})
}

// ColumnsPerByte returns the RAM columns one data byte covers in the current
// mode: 8 (static), 4 (1:2), 3 (1:3) or 2 (1:4).
func (d *PCF8566Full) ColumnsPerByte() uint8 {
	return pcf8566ColumnsPerByte[d.backplanes]
}
