package display

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ErrSSD1309NoChargePump is returned by SetChargePump(true): the SSD1309 has no charge pump.
var ErrSSD1309NoChargePump = errors.New("ssd1309: the chip has no charge pump")

// ssd1309Profile is the initialization profile of the SSD1309: no charge pump (0x8D is never sent), oscillator 0x70
// and VCOMH 0x34 (the chip's reset values).
func ssd1309Profile() ssd1306Profile {
	p := ssd1306DefaultProfile
	p.pumpOn, p.pumpOff = -1, -1
	p.clock, p.vcomh = 0x70, 0x34
	return p
}

// SSD1309Minimal is the SSD1309 128 x 64 OLED controller-driver — minimal interface.
//
// A thin wrapper of SSD1306Minimal: the chip is command-compatible with the SSD1306, so the framebuffer, drawing and
// transport are inherited. The SSD1309 has no charge pump: the panel supply VCC (7..16 V) comes from the board, the
// 0x8D command is never sent and externalVCC must be true. The initialization writes the SSD1309 reset values
// (oscillator 0x70, VCOMH 0x34).
type SSD1309Minimal struct {
	*SSD1306Minimal
}

// NewSSD1309Minimal creates the driver on an I2C connection at 0x3C or 0x3D and runs the initialisation sequence
// (about 100 ms). width is 1..128 and height a multiple of 8, 16..64 (0 selects the defaults 128 and 64).
// externalVCC must be true; false returns ErrSSD1306Argument.
func NewSSD1309Minimal(conn connection.Connection, width, height int, externalVCC bool) (*SSD1309Minimal, error) {
	if !externalVCC {
		return nil, ErrSSD1306Argument
	}
	m, err := newSSD1306(&monoOLEDI2C{conn: conn}, width, height, externalVCC, ssd1309Profile())
	if err != nil {
		return nil, err
	}
	return &SSD1309Minimal{m}, nil
}

// NewSSD1309SpiMinimal creates the driver on a 4-wire SPI display connection (arguments as for NewSSD1309Minimal;
// SPI mode 0, up to 10 MHz, 4 MHz recommended).
func NewSSD1309SpiMinimal(conn connection.DisplayConn, width, height int, externalVCC bool) (*SSD1309Minimal, error) {
	if !externalVCC {
		return nil, ErrSSD1306Argument
	}
	m, err := newSSD1306(&monoOLEDSPI{conn: conn}, width, height, externalVCC, ssd1309Profile())
	if err != nil {
		return nil, err
	}
	return &SSD1309Minimal{m}, nil
}

// SSD1309Full is the SSD1309 OLED controller-driver — full interface.
//
// It embeds SSD1306Full (inherited unchanged: drawing, contrast, display control, flip, start line, offset,
// multiplex, clock, pre-charge, COM configuration, addressing mode, scroll area, scroll start / stop, raw commands)
// and overrides what differs on the SSD1309: VCOMH mask, no charge pump and the two column-windowed scroll setups
// with their own interval table. New: content scroll, GPIO and command lock.
type SSD1309Full struct {
	*SSD1306Full
}

// NewSSD1309Full creates the driver on an I2C connection (arguments as for NewSSD1309Minimal).
func NewSSD1309Full(conn connection.Connection, width, height int, externalVCC bool) (*SSD1309Full, error) {
	if !externalVCC {
		return nil, ErrSSD1306Argument
	}
	f, err := newSSD1306Full(&monoOLEDI2C{conn: conn}, width, height, externalVCC, ssd1309Profile())
	if err != nil {
		return nil, err
	}
	return &SSD1309Full{f}, nil
}

// NewSSD1309SpiFull creates the full driver on a 4-wire SPI display connection (see NewSSD1309SpiMinimal).
func NewSSD1309SpiFull(conn connection.DisplayConn, width, height int, externalVCC bool) (*SSD1309Full, error) {
	if !externalVCC {
		return nil, ErrSSD1306Argument
	}
	f, err := newSSD1306Full(&monoOLEDSPI{conn: conn}, width, height, externalVCC, ssd1309Profile())
	if err != nil {
		return nil, err
	}
	return &SSD1309Full{f}, nil
}

// SetVcomh sets the VCOMH deselect level (only bits 5:2 used; 0x34 reset).
func (d *SSD1309Full) SetVcomh(value uint8) error { return d.command(ssd1306CmdVcomh, value&0x3C) }

// SetChargePump does nothing for enabled == false (the chip has no charge pump) and returns ErrSSD1309NoChargePump
// for true; 0x8D is never sent.
func (d *SSD1309Full) SetChargePump(enabled bool) error {
	if enabled {
		return ErrSSD1309NoChargePump
	}
	return nil
}

// SetScrollHorizontal sets up a horizontal scroll, one column per step (start with ScrollStart). interval is a
// table index 0..7 = 5, 64, 128, 256, 2, 3, 4, 1 frames per step; startCol..endCol (0..127) is the scrolled window.
func (d *SSD1309Full) SetScrollHorizontal(right bool, startPage, endPage, interval, startCol, endCol uint8) error {
	cmd := byte(0x27)
	if right {
		cmd = 0x26
	}
	return d.command(cmd, 0x00, startPage&7, interval&7, endPage&7, 0x00, startCol&0x7F, endCol&0x7F)
}

// SetScrollVertical sets up a vertical + horizontal scroll: rows 0..63 per step (0 = pure horizontal), columns 1 =
// also one column per step, startCol..endCol (0..127) is the scrolled window.
func (d *SSD1309Full) SetScrollVertical(right bool, startPage, endPage, interval, rows, columns, startCol, endCol uint8) error {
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

// ScrollContent scrolls the RAM content of a window by exactly one column; the host then writes the new column at
// the window edge. It waits 20 ms (two frame periods) before returning, so consecutive calls are safe.
func (d *SSD1309Full) ScrollContent(right bool, startPage, endPage, startCol, endCol uint8) error {
	cmd := byte(0x2D)
	if right {
		cmd = 0x2C
	}
	if err := d.command(cmd, 0x00, startPage&7, 0x01, endPage&7, 0x00, startCol&0x7F, endCol&0x7F); err != nil {
		return err
	}
	time.Sleep(20 * time.Millisecond)
	return nil
}

// SetGPIO configures the GPIO pin: 0 HiZ / input off, 1 HiZ / input on, 2 output low (reset), 3 output high.
func (d *SSD1309Full) SetGPIO(mode uint8) error { return d.command(0xDC, mode&3) }

// SetCommandLock locks (0xFD 0x16) or unlocks (0xFD 0x12) the command interface; while locked the chip ignores
// everything but the unlock.
func (d *SSD1309Full) SetCommandLock(lock bool) error {
	if lock {
		return d.command(0xFD, 0x16)
	}
	return d.command(0xFD, 0x12)
}
