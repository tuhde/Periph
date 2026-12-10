package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// The SSD1680 has the command set and register layout of the SSD1681 (only the panel size differs, plus the
// source output range command), so its driver wraps the SSD1681 driver; the constants and errors below are
// aliases and the error texts of the shared code name the ssd1681 package prefix.

// SSD1680 colours.
const (
	SSD1680Black = SSD1681Black
	SSD1680White = SSD1681White
	SSD1680Red   = SSD1681Red
)

// SSD1680 update modes.
const (
	SSD1680ModeColor = SSD1681ModeColor
	SSD1680ModeBW    = SSD1681ModeBW
)

// SSD1680 maximum panel size.
const (
	SSD1680MaxWidth  = 176
	SSD1680MaxHeight = 296
)

const ssd1680CmdUpdateCtrl1 uint8 = 0x21

// SSD1680 errors.
var (
	// ErrSSD1680BusyTimeout is returned when BUSY does not go low within the timeout.
	ErrSSD1680BusyTimeout = ErrSSD1681BusyTimeout
	// ErrSSD1680InvalidWindow is returned by ShowRegion for an empty or off-panel window.
	ErrSSD1680InvalidWindow = ErrSSD1681InvalidWindow
	// ErrSSD1680InvalidVoltage is returned by SetSourceVoltage when VSH1 < VSH2.
	ErrSSD1680InvalidVoltage = ErrSSD1681InvalidVoltage
	// ErrSSD1680InvalidLUT is returned by WriteLUT for a table that is not 153 or 159 bytes.
	ErrSSD1680InvalidLUT = ErrSSD1681InvalidLUT
)

// SSD1680Minimal drives an SSD1680 black/white/red e-paper controller (up to
// 176 x 296 pixels).
//
// The driver keeps the picture in framebuffers and sends it on Show(), which
// writes both RAM planes and runs a full update (0x22 + 0x20) with the OTP
// waveform. Show blocks until BUSY is low again (several seconds, about 15 s
// for three-colour panels).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY (see specs/transport_display.md). RES# and BUSY must be wired; BUSY is
// active high. Give the connection a reset pulse of at least 10 ms with
// SetResetTiming. Every command is sent with SendCommandHoldCS.
type SSD1680Minimal struct {
	*SSD1681Minimal
}

// NewSSD1680Minimal runs the initialisation sequence and leaves the panel
// picture unchanged until Show().
//
// width is a multiple of 8 in 8..176, height in 1..296 (264 for the 2.7inch
// e-Paper (B) V2); busyTimeout limits every BUSY wait (<= 0 waits forever,
// 30 s is a good default).
func NewSSD1680Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1680Minimal, error) {
	m, err := newSSD1681Sized(conn, width, height, busyTimeout, "ssd1680", SSD1680MaxWidth, SSD1680MaxHeight)
	if err != nil {
		return nil, err
	}
	return &SSD1680Minimal{SSD1681Minimal: m}, nil
}

// SSD1680Full extends SSD1680Minimal with drawing helpers, RAM-window updates,
// update mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
// soft start, temperature sensor, a user waveform and a raw command.
type SSD1680Full struct {
	*SSD1681Full
}

// NewSSD1680Full creates the full driver; see NewSSD1680Minimal.
func NewSSD1680Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*SSD1680Full, error) {
	m, err := newSSD1681Sized(conn, width, height, busyTimeout, "ssd1680", SSD1680MaxWidth, SSD1680MaxHeight)
	if err != nil {
		return nil, err
	}
	return &SSD1680Full{SSD1681Full: &SSD1681Full{SSD1681Minimal: m}}, nil
}

// SetSourceOutputMode selects S0..S175 (false) or S8..S167 (true).
func (d *SSD1680Full) SetSourceOutputMode(narrow bool) error {
	b := byte(0x00)
	if narrow {
		b = 0x80
	}
	return d.command(ssd1680CmdUpdateCtrl1, 0x00, b)
}
