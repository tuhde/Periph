package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// SSD1315IrefExternal keeps the external IREF resistor (reset state) as the internalIref argument of the SSD1315
// constructors; SSD1315Iref19uA and SSD1315Iref30uA select the internal IREF.
const (
	SSD1315IrefExternal = -1
	SSD1315Iref19uA     = 0
	SSD1315Iref30uA     = 1
)

// SSD1315PumpVoltage is the charge pump output voltage of SSD1315Full.SetChargePump.
type SSD1315PumpVoltage byte

// Charge pump output voltages (8.5 V needs VBAT >= 3.6 V, 9.0 V needs VBAT >= 3.8 V).
const (
	SSD1315Pump7V5 SSD1315PumpVoltage = iota
	SSD1315Pump8V5
	SSD1315Pump9V0
)

// SSD1315FadeMode is the mode of SSD1315Full.SetFade.
type SSD1315FadeMode byte

// Fade / blink modes.
const (
	// SSD1315FadeOff restores the RAM output.
	SSD1315FadeOff SSD1315FadeMode = iota
	// SSD1315FadeFade fades the display out to all pixels off.
	SSD1315FadeFade
	// SSD1315FadeBlink fades out, then in, repeating.
	SSD1315FadeBlink
)

// ErrSSD1315ZoomNeedsAlternativeCom is returned by SetZoom(true) while the sequential COM configuration is active.
var ErrSSD1315ZoomNeedsAlternativeCom = errors.New("ssd1315: zoom needs the alternative COM configuration")

// ssd1315Profile is the initialization profile of the SSD1315: a 20 ms wait before the reset (t0) and the optional
// internal IREF selection.
func ssd1315Profile(internalIref int) (ssd1306Profile, error) {
	p := ssd1306DefaultProfile
	p.preResetMs = 20
	switch internalIref {
	case SSD1315IrefExternal:
	case SSD1315Iref19uA:
		p.extra = []byte{0xAD, 0x10}
	case SSD1315Iref30uA:
		p.extra = []byte{0xAD, 0x30}
	default:
		return p, ErrSSD1306Argument
	}
	return p, nil
}

// ssd1315Precharge is the pre-charge nibble of the SSD1315: units of 2 DCLK, 1..15.
func ssd1315Precharge(dclk uint8) byte {
	c := (int(dclk) + 1) / 2
	if c < 1 {
		c = 1
	}
	if c > 15 {
		c = 15
	}
	return byte(c)
}

// SSD1315Minimal is the SSD1315 128 x 64 OLED controller-driver — minimal interface.
//
// A thin wrapper of SSD1306Minimal: the chip is command-compatible with the SSD1306, so the framebuffer, drawing
// and transport are inherited. The initialization differs in three places: a 20 ms wait (t0) before the reset
// pulse, the pre-charge byte 0xD9 0x22 meaning 4 + 4 DCLK (units of 2 DCLK), and an optional internal IREF (0xAD).
type SSD1315Minimal struct {
	*SSD1306Minimal
}

// NewSSD1315Minimal creates the driver on an I2C connection at 0x3C or 0x3D and runs the initialisation sequence
// (about 120 ms). width is 1..128 and height a multiple of 8, 16..64 (0 selects the defaults 128 and 64).
// externalVCC keeps the charge pump off. internalIref is SSD1315IrefExternal (external IREF resistor, reset state),
// SSD1315Iref19uA or SSD1315Iref30uA. It returns ErrSSD1306Argument for bad arguments.
func NewSSD1315Minimal(conn connection.Connection, width, height int, externalVCC bool, internalIref int) (*SSD1315Minimal, error) {
	p, err := ssd1315Profile(internalIref)
	if err != nil {
		return nil, err
	}
	m, err := newSSD1306(&monoOLEDI2C{conn: conn}, width, height, externalVCC, p)
	if err != nil {
		return nil, err
	}
	return &SSD1315Minimal{m}, nil
}

// NewSSD1315SpiMinimal creates the driver on a 4-wire SPI display connection (arguments as for
// NewSSD1315Minimal; SPI mode 0, up to 10 MHz, 4 MHz recommended).
func NewSSD1315SpiMinimal(conn connection.DisplayConn, width, height int, externalVCC bool, internalIref int) (*SSD1315Minimal, error) {
	p, err := ssd1315Profile(internalIref)
	if err != nil {
		return nil, err
	}
	m, err := newSSD1306(&monoOLEDSPI{conn: conn}, width, height, externalVCC, p)
	if err != nil {
		return nil, err
	}
	return &SSD1315Minimal{m}, nil
}

// SSD1315Full is the SSD1315 OLED controller-driver — full interface.
//
// It embeds SSD1306Full (inherited unchanged: drawing, display control, flip, start line, offset, multiplex, clock,
// addressing mode, scroll area, scroll start / stop, raw commands) and overrides what differs on the SSD1315:
// contrast range, pre-charge units, VCOMH mask, charge pump voltages and the two column-windowed scroll setups.
// New: internal IREF, content scroll, fade / blink and zoom.
type SSD1315Full struct {
	*SSD1306Full
	comAlternative bool
}

// NewSSD1315Full creates the driver on an I2C connection (arguments as for NewSSD1315Minimal).
func NewSSD1315Full(conn connection.Connection, width, height int, externalVCC bool, internalIref int) (*SSD1315Full, error) {
	p, err := ssd1315Profile(internalIref)
	if err != nil {
		return nil, err
	}
	f, err := newSSD1306Full(&monoOLEDI2C{conn: conn}, width, height, externalVCC, p)
	if err != nil {
		return nil, err
	}
	return &SSD1315Full{f, f.Height() > 32}, nil
}

// NewSSD1315SpiFull creates the full driver on a 4-wire SPI display connection (see NewSSD1315SpiMinimal).
func NewSSD1315SpiFull(conn connection.DisplayConn, width, height int, externalVCC bool, internalIref int) (*SSD1315Full, error) {
	p, err := ssd1315Profile(internalIref)
	if err != nil {
		return nil, err
	}
	f, err := newSSD1306Full(&monoOLEDSPI{conn: conn}, width, height, externalVCC, p)
	if err != nil {
		return nil, err
	}
	return &SSD1315Full{f, f.Height() > 32}, nil
}

// SetContrast sets the segment output current; 0x00 is invalid on this chip and is raised to 1 (1..255, reset 0x7F).
func (d *SSD1315Full) SetContrast(value uint8) error {
	if value < 1 {
		value = 1
	}
	return d.command(ssd1306CmdContrast, value)
}

// SetPrecharge sets the pre-charge phase periods in DCLK (the chip counts units of 2 DCLK; odd values round up),
// 2..30 each (reset 4 + 4).
func (d *SSD1315Full) SetPrecharge(phase1, phase2 uint8) error {
	return d.command(ssd1306CmdPrecharge, ssd1315Precharge(phase2)<<4|ssd1315Precharge(phase1))
}

// SetVcomh sets the VCOMH deselect level (only bits 5:4 used; 0x20 reset).
func (d *SSD1315Full) SetVcomh(value uint8) error { return d.command(ssd1306CmdVcomh, value&0x30) }

// SetChargePump enables or disables the internal charge pump; it takes effect with the display on (send before
// SetDisplay(true)). voltage selects 7.5, 8.5 or 9.0 V.
func (d *SSD1315Full) SetChargePump(enabled bool, voltage SSD1315PumpVoltage) error {
	codes := [3]byte{0x14, 0x94, 0x95}
	if voltage > SSD1315Pump9V0 {
		return ErrSSD1306Argument
	}
	if !enabled {
		return d.command(ssd1306CmdChargePump, 0x10)
	}
	return d.command(ssd1306CmdChargePump, codes[voltage])
}

// SetComConfig selects the COM pin configuration: alternative (reset) or sequential; remap enables the COM left /
// right remap. Zoom needs the alternative configuration; the choice is remembered.
func (d *SSD1315Full) SetComConfig(alternative, remap bool) error {
	d.comAlternative = alternative
	return d.SSD1306Full.SetComConfig(alternative, remap)
}

// SetScrollHorizontal sets up a horizontal scroll, one column per step (start with ScrollStart). interval is a
// table index 0..7 = 6, 32, 64, 128, 3, 4, 5, 2 frames per step; startCol..endCol (0..127) is the scrolled window.
func (d *SSD1315Full) SetScrollHorizontal(right bool, startPage, endPage, interval, startCol, endCol uint8) error {
	cmd := byte(0x27)
	if right {
		cmd = 0x26
	}
	return d.command(cmd, 0x00, startPage&7, interval&7, endPage&7, startCol&0x7F, endCol&0x7F)
}

// SetScrollVertical sets up a vertical + horizontal scroll: rows 0..63 per step (0 = pure horizontal), columns 1 =
// also one column per step, startCol..endCol (0..127) is the scrolled window.
func (d *SSD1315Full) SetScrollVertical(right bool, startPage, endPage, interval, rows, columns, startCol, endCol uint8) error {
	cmd := byte(0x2A)
	if right {
		cmd = 0x29
	}
	col := byte(0)
	if columns != 0 {
		col = 1
	}
	return d.command(cmd, col, startPage&7, interval&7, endPage&7, rows&0x3F, startCol&0x7F, endCol&0x7F)
}

// SetInternalIref selects the internal (enabled) or the external IREF; microamps is 19 or 30. Send with the display off.
func (d *SSD1315Full) SetInternalIref(enabled bool, microamps uint8) error {
	v := byte(0)
	if enabled {
		v |= 0x10
	}
	if microamps == 30 {
		v |= 0x20
	}
	return d.command(0xAD, v)
}

// ScrollContent scrolls the RAM content of a window by exactly one column; the host then writes the new column at
// the window edge. It waits 20 ms (two frame periods) before returning, so consecutive calls are safe.
func (d *SSD1315Full) ScrollContent(right bool, startPage, endPage, startCol, endCol uint8) error {
	cmd := byte(0x2D)
	if right {
		cmd = 0x2C
	}
	if err := d.command(cmd, 0x00, startPage&7, 0x01, endPage&7, startCol&0x7F, endCol&0x7F); err != nil {
		return err
	}
	time.Sleep(20 * time.Millisecond)
	return nil
}

// SetFade selects fade out / blinking of the whole display; interval 0..15 (one step takes 8 * (interval + 1) frames).
func (d *SSD1315Full) SetFade(mode SSD1315FadeMode, interval uint8) error {
	codes := [3]byte{0x00, 0x20, 0x30}
	if mode > SSD1315FadeBlink {
		return ErrSSD1306Argument
	}
	return d.command(0x23, codes[mode]|interval&0x0F)
}

// SetZoom zooms in (rows 0..31 are shown on two display rows each). It returns ErrSSD1315ZoomNeedsAlternativeCom
// when zooming in while the sequential COM configuration is active.
func (d *SSD1315Full) SetZoom(on bool) error {
	if on && !d.comAlternative {
		return ErrSSD1315ZoomNeedsAlternativeCom
	}
	return d.command(0xD6, ssd1306Bit(on))
}
