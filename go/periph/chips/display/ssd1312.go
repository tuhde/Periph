package display

import (
	"errors"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1312PumpVoltage is the charge pump output voltage of SSD1312Full.SetChargePump.
type SSD1312PumpVoltage byte

// Charge pump output voltages.
const (
	SSD1312Pump7V5 SSD1312PumpVoltage = iota
	SSD1312Pump8V0
	SSD1312Pump9V0
	SSD1312Pump10V0
)

// SSD1312AddressingMode is the RAM addressing mode of the SSD1312 (there is no horizontal mode).
type SSD1312AddressingMode byte

// RAM addressing modes.
const (
	// SSD1312AddrPage is page addressing (0x20 0x02, reset default, used by Show).
	SSD1312AddrPage SSD1312AddressingMode = iota
	// SSD1312AddrVertical is COM-Page H-mode (0x20 0x01), the SSD1306's vertical addressing.
	SSD1312AddrVertical
	// SSD1312AddrSegPage is SEG-Page H-mode (0x20 0x09): raw data only, Show is refused until another mode is selected.
	SSD1312AddrSegPage
)

// ErrSSD1312Unsupported is returned by the scroll methods (the commands are not documented for the SSD1312) and by
// Show / ShowPage in SEG-Page mode. Nothing is sent.
var ErrSSD1312Unsupported = errors.New("ssd1312: operation not supported")

// ssd1312Profile is the initialization profile of the SSD1312: charge pump byte 0x12 (the SSD1306's 0x14 is invalid
// here), a 20 ms wait before the reset (t0) and the optional internal IREF selection (0xAD 0x50).
func ssd1312Profile(internalIref bool) ssd1306Profile {
	p := ssd1306DefaultProfile
	p.pumpOn = 0x12
	p.preResetMs = 20
	if internalIref {
		p.extra = []byte{0xAD, 0x50}
	}
	return p
}

// ssd1312Precharge is the pre-charge nibble of the SSD1312: units of 2 DCLK, 1..15.
func ssd1312Precharge(dclk uint8) byte {
	c := (int(dclk) + 1) / 2
	if c < 1 {
		c = 1
	}
	if c > 15 {
		c = 15
	}
	return byte(c)
}

// SSD1312Minimal is the SSD1312 128 x 64 OLED controller-driver — minimal interface.
//
// A thin wrapper of SSD1306Minimal: the framebuffer, drawing and transport are inherited. The initialization
// differs: a 20 ms wait (t0) before the reset pulse, the charge pump byte 0x8D 0x12, 0xD9 0x22 in units of 2 DCLK
// and an optional internal IREF (0xAD 0x50). Show always uses page addressing.
type SSD1312Minimal struct {
	*SSD1306Minimal
}

// NewSSD1312Minimal creates the driver on an I2C connection at 0x3C or 0x3D and runs the initialisation sequence
// (about 120 ms). width is 1..128 and height a multiple of 8, 16..64 (0 selects the defaults 128 and 64).
// externalVCC keeps the charge pump off; internalIref selects the internal IREF. It returns ErrSSD1306Argument for
// bad arguments.
func NewSSD1312Minimal(conn connection.Connection, width, height int, externalVCC, internalIref bool) (*SSD1312Minimal, error) {
	m, err := newSSD1306(&monoOLEDI2C{conn: conn}, width, height, externalVCC, ssd1312Profile(internalIref))
	if err != nil {
		return nil, err
	}
	return &SSD1312Minimal{m}, nil
}

// NewSSD1312SpiMinimal creates the driver on a 4-wire SPI display connection (arguments as for
// NewSSD1312Minimal; SPI mode 0, up to 20 MHz, 4 MHz recommended).
func NewSSD1312SpiMinimal(conn connection.DisplayConn, width, height int, externalVCC, internalIref bool) (*SSD1312Minimal, error) {
	m, err := newSSD1306(&monoOLEDSPI{conn: conn}, width, height, externalVCC, ssd1312Profile(internalIref))
	if err != nil {
		return nil, err
	}
	return &SSD1312Minimal{m}, nil
}

// SSD1312Full is the SSD1312 OLED controller-driver — full interface.
//
// It embeds SSD1306Full (inherited unchanged: drawing, display control, flip, start line, offset, multiplex, clock,
// raw commands) and overrides what differs on the SSD1312: contrast range, pre-charge units, VCOMH mask, charge
// pump voltages, the SEG pin configuration (SetComConfig) and the addressing modes. The scroll methods return
// ErrSSD1312Unsupported. New: internal IREF and command lock.
type SSD1312Full struct {
	*SSD1306Full
	segPage bool
}

// NewSSD1312Full creates the driver on an I2C connection (arguments as for NewSSD1312Minimal).
func NewSSD1312Full(conn connection.Connection, width, height int, externalVCC, internalIref bool) (*SSD1312Full, error) {
	f, err := newSSD1306Full(&monoOLEDI2C{conn: conn}, width, height, externalVCC, ssd1312Profile(internalIref))
	if err != nil {
		return nil, err
	}
	return &SSD1312Full{SSD1306Full: f}, nil
}

// NewSSD1312SpiFull creates the full driver on a 4-wire SPI display connection (see NewSSD1312SpiMinimal).
func NewSSD1312SpiFull(conn connection.DisplayConn, width, height int, externalVCC, internalIref bool) (*SSD1312Full, error) {
	f, err := newSSD1306Full(&monoOLEDSPI{conn: conn}, width, height, externalVCC, ssd1312Profile(internalIref))
	if err != nil {
		return nil, err
	}
	return &SSD1312Full{SSD1306Full: f}, nil
}

// Show writes the whole framebuffer to the display RAM (page or COM-Page H addressing). It returns
// ErrSSD1312Unsupported in SEG-Page mode, which is for raw data only.
func (d *SSD1312Full) Show() error {
	if d.segPage {
		return ErrSSD1312Unsupported
	}
	return d.SSD1306Full.Show()
}

// ShowPage writes one framebuffer page to the display RAM; ErrSSD1312Unsupported in SEG-Page mode.
func (d *SSD1312Full) ShowPage(page int) error {
	if d.segPage {
		return ErrSSD1312Unsupported
	}
	return d.SSD1306Full.ShowPage(page)
}

// SetContrast sets the segment output current; 0x00 is invalid on this chip and is raised to 1 (1..255, reset 0x7F).
func (d *SSD1312Full) SetContrast(value uint8) error {
	if value < 1 {
		value = 1
	}
	return d.command(ssd1306CmdContrast, value)
}

// SetPrecharge sets the pre-charge phase periods in DCLK (units of 2 DCLK; odd values round up), 2..30 each (reset 4 + 4).
func (d *SSD1312Full) SetPrecharge(phase1, phase2 uint8) error {
	return d.command(ssd1306CmdPrecharge, ssd1312Precharge(phase2)<<4|ssd1312Precharge(phase1))
}

// SetVcomh sets the VCOMH deselect level (only bits 5:4 used; 0x20 reset).
func (d *SSD1312Full) SetVcomh(value uint8) error { return d.command(ssd1306CmdVcomh, value&0x30) }

// SetChargePump enables or disables the internal charge pump; it takes effect with the display on (send before
// SetDisplay(true)). voltage selects 7.5, 8.0, 9.0 or 10.0 V.
func (d *SSD1312Full) SetChargePump(enabled bool, voltage SSD1312PumpVoltage) error {
	codes := [4]byte{0x12, 0x52, 0x72, 0x92}
	if voltage > SSD1312Pump10V0 {
		return ErrSSD1306Argument
	}
	if !enabled {
		return d.command(ssd1306CmdChargePump, 0x10)
	}
	return d.command(ssd1306CmdChargePump, codes[voltage])
}

// SetComConfig selects the SEG pin configuration (0xDA; the name is kept for API compatibility): alternative =
// odd / even (reset), otherwise sequential; swap swaps SEG left / right.
func (d *SSD1312Full) SetComConfig(alternative, swap bool) error {
	v := byte(0)
	if alternative {
		v |= 0x10
	}
	if swap {
		v |= 0x20
	}
	return d.command(ssd1306CmdCom, v)
}

// SetAddressingMode selects the RAM addressing mode: page (reset), COM-Page H-mode or SEG-Page H-mode (raw data only).
func (d *SSD1312Full) SetAddressingMode(mode SSD1312AddressingMode) error {
	var code byte
	switch mode {
	case SSD1312AddrPage:
		code = 0x02
	case SSD1312AddrVertical:
		code = 0x01
	case SSD1312AddrSegPage:
		code = 0x09
	default:
		return ErrSSD1306Argument
	}
	if err := d.command(ssd1306CmdAddrMode, code); err != nil {
		return err
	}
	d.segPage = mode == SSD1312AddrSegPage
	if mode == SSD1312AddrPage {
		d.mode = SSD1306AddrPage
	} else {
		d.mode = SSD1306AddrVertical
	}
	return nil
}

// SetScrollHorizontal is not supported (the scrolling commands are not documented for the SSD1312); nothing is sent.
func (d *SSD1312Full) SetScrollHorizontal(right bool, startPage, endPage, interval uint8) error {
	return ErrSSD1312Unsupported
}

// SetScrollVertical is not supported; nothing is sent.
func (d *SSD1312Full) SetScrollVertical(right bool, startPage, endPage, interval, rows uint8) error {
	return ErrSSD1312Unsupported
}

// SetScrollArea is not supported; nothing is sent.
func (d *SSD1312Full) SetScrollArea(topFixed, scrollRows uint8) error { return ErrSSD1312Unsupported }

// ScrollStart is not supported; nothing is sent.
func (d *SSD1312Full) ScrollStart() error { return ErrSSD1312Unsupported }

// ScrollStop is not supported; nothing is sent.
func (d *SSD1312Full) ScrollStop() error { return ErrSSD1312Unsupported }

// SetInternalIref selects the internal (0xAD 0x50) or the external (0xAD 0x40) IREF. Send with the display off.
func (d *SSD1312Full) SetInternalIref(enabled bool) error {
	if enabled {
		return d.command(0xAD, 0x50)
	}
	return d.command(0xAD, 0x40)
}

// SetCommandLock locks (0xFD 0x16) or unlocks (0xFD 0x12) the command interface; while locked the chip ignores
// everything but the unlock.
func (d *SSD1312Full) SetCommandLock(lock bool) error {
	if lock {
		return d.command(0xFD, 0x16)
	}
	return d.command(0xFD, 0x12)
}
