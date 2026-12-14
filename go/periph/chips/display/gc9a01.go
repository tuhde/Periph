package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// GC9A01 panel size in rotation 0 (the whole controller RAM).
const (
	GC9A01Width  = 240
	GC9A01Height = 240
)

const (
	gc9a01CmdWRDISBV uint8 = 0x51
	gc9a01CmdWRCTRLD uint8 = 0x53
	gc9a01CmdPWCTR2  uint8 = 0xC3
	gc9a01CmdPWCTR3  uint8 = 0xC4
	gc9a01CmdPWCTR4  uint8 = 0xC9
	gc9a01CmdINVCTR  uint8 = 0xE8
	gc9a01CmdGAMMA1  uint8 = 0xF0
	gc9a01CmdGAMMA2  uint8 = 0xF1
	gc9a01CmdGAMMA3  uint8 = 0xF2
	gc9a01CmdGAMMA4  uint8 = 0xF3
)

// Inter-register enable, power, timing and gamma values sent at initialisation,
// in this order. Most registers are undocumented (from Adafruit_GC9A01A).
var gc9a01Init = []struct {
	cmd    uint8
	params []byte
}{
	{0xEF, nil},
	{0xEB, []byte{0x14}},
	{0xFE, nil},
	{0xEF, nil},
	{0xEB, []byte{0x14}},
	{0x84, []byte{0x40}},
	{0x85, []byte{0xFF}},
	{0x86, []byte{0xFF}},
	{0x87, []byte{0xFF}},
	{0x88, []byte{0x0A}},
	{0x89, []byte{0x21}},
	{0x8A, []byte{0x00}},
	{0x8B, []byte{0x80}},
	{0x8C, []byte{0x01}},
	{0x8D, []byte{0x01}},
	{0x8E, []byte{0xFF}},
	{0x8F, []byte{0xFF}},
	{0xB6, []byte{0x00, 0x00}},
	{0x90, []byte{0x08, 0x08, 0x08, 0x08}},
	{0xBD, []byte{0x06}},
	{0xBC, []byte{0x00}},
	{0xFF, []byte{0x60, 0x01, 0x04}},
	{0xC3, []byte{0x13}},
	{0xC4, []byte{0x13}},
	{0xC9, []byte{0x22}},
	{0xBE, []byte{0x11}},
	{0xE1, []byte{0x10, 0x0E}},
	{0xDF, []byte{0x21, 0x0C, 0x02}},
	{0xF0, []byte{0x45, 0x09, 0x08, 0x08, 0x26, 0x2A}},
	{0xF1, []byte{0x43, 0x70, 0x72, 0x36, 0x37, 0x6F}},
	{0xF2, []byte{0x45, 0x09, 0x08, 0x08, 0x26, 0x2A}},
	{0xF3, []byte{0x43, 0x70, 0x72, 0x36, 0x37, 0x6F}},
	{0xED, []byte{0x1B, 0x0B}},
	{0xAE, []byte{0x77}},
	{0xCD, []byte{0x63}},
	{0xE8, []byte{0x34}},
	{0x62, []byte{0x18, 0x0D, 0x71, 0xED, 0x70, 0x70, 0x18, 0x0F, 0x71, 0xEF, 0x70, 0x70}},
	{0x63, []byte{0x18, 0x11, 0x71, 0xF1, 0x70, 0x70, 0x18, 0x13, 0x71, 0xF3, 0x70, 0x70}},
	{0x64, []byte{0x28, 0x29, 0xF1, 0x01, 0xF1, 0x00, 0x07}},
	{0x66, []byte{0x3C, 0x00, 0xCD, 0x67, 0x45, 0x45, 0x10, 0x00, 0x00, 0x00}},
	{0x67, []byte{0x00, 0x3C, 0x00, 0x00, 0x00, 0x01, 0x54, 0x10, 0x32, 0x98}},
	{0x74, []byte{0x10, 0x85, 0x80, 0x00, 0x00, 0x4E, 0x00}},
	{0x98, []byte{0x3E, 0x07}},
}

var gc9a01Config = mipiTFTConfig{
	ramWidth:    GC9A01Width,
	ramHeight:   GC9A01Height,
	format:      connection.PixelFormatRGB565,
	colmod:      0x55,
	resetWait:   120 * time.Millisecond,
	swresetWait: 150 * time.Millisecond,
	slpoutWait:  120 * time.Millisecond,
	slpinWait:   120 * time.Millisecond, // SLPOUT may not follow SLPIN sooner
}

// GC9A01Minimal drives a GC9A01 colour TFT controller (240 x 240 round panel) over
// 4-wire SPI. There is no framebuffer: every drawing call writes straight to
// display RAM. See specs/display/gc9a01.md.
//
// The connection is a connection.DisplayConn with no BUSY pin.
type GC9A01Minimal struct {
	*MIPITFTMinimal
}

// NewGC9A01Minimal initialises the controller and clears the panel to black.
//
// rotation is 0..3. mirrorX flips the column direction (true for the common
// modules), invert is true for this IPS panel, bgr selects a blue-green-red colour
// filter (true for the common modules).
//
// It returns ErrTFTArgument for a rotation outside 0..3.
func NewGC9A01Minimal(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*GC9A01Minimal, error) {
	panel := mipiTFTPanel{width: GC9A01Width, height: GC9A01Height, rotation: rotation,
		invert: invert, bgr: bgr, mirrorX: mirrorX}
	tft, err := newMIPITFT(conn, gc9a01Config, panel, func(c connection.DisplayConn) error {
		for _, step := range gc9a01Init {
			if err := c.SendCommand(step.cmd, step.params); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return &GC9A01Minimal{tft}, nil
}

// GC9A01Full adds the generic TFT operations of MIPITFTFull and the GC9A01
// brightness, dot inversion, voltage and gamma settings. SetGammaCurve is not
// supported.
type GC9A01Full struct {
	*GC9A01Minimal
	MIPITFTFull
}

// NewGC9A01Full is NewGC9A01Minimal returning the full driver.
func NewGC9A01Full(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*GC9A01Full, error) {
	m, err := NewGC9A01Minimal(conn, rotation, mirrorX, invert, bgr)
	if err != nil {
		return nil, err
	}
	return &GC9A01Full{m, MIPITFTFull{m.MIPITFTMinimal}}, nil
}

// SetGammaCurve is not supported: the GC9A01 has no predefined gamma curves.
// It always returns ErrTFTArgument.
func (d *GC9A01Full) SetGammaCurve(curve int) error {
	return ErrTFTArgument
}

// SetBrightness sets the display brightness (0..255) on the LEDPWM pin and
// enables brightness control. It is only visible if the module drives its
// backlight from LEDPWM.
func (d *GC9A01Full) SetBrightness(value uint8) error {
	if err := d.SendCommand(gc9a01CmdWRDISBV, []byte{value}); err != nil {
		return err
	}
	return d.SendCommand(gc9a01CmdWRCTRLD, []byte{0x24})
}

// SetDotInversion selects the panel drive inversion: 0 column inversion, or 1,
// 2, 4 or 8 dot inversion. This is not the picture inversion of SetInversion.
func (d *GC9A01Full) SetDotInversion(dots int) error {
	var dinv byte
	switch dots {
	case 0:
		dinv = 0
	case 1:
		dinv = 1
	case 2:
		dinv = 2
	case 4:
		dinv = 3
	case 8:
		dinv = 4
	default:
		return ErrTFTArgument
	}
	return d.SendCommand(gc9a01CmdINVCTR, []byte{dinv<<4 | 0x04})
}

// SetPowerControl sets the grayscale reference voltages: vreg1a and vreg1b
// 0..127, vrh 0..63.
func (d *GC9A01Full) SetPowerControl(vreg1a, vreg1b, vrh int) error {
	if vreg1a < 0 || vreg1a > 127 || vreg1b < 0 || vreg1b > 127 || vrh < 0 || vrh > 63 {
		return ErrTFTArgument
	}
	if err := d.SendCommand(gc9a01CmdPWCTR2, []byte{byte(vreg1a)}); err != nil {
		return err
	}
	if err := d.SendCommand(gc9a01CmdPWCTR3, []byte{byte(vreg1b)}); err != nil {
		return err
	}
	return d.SendCommand(gc9a01CmdPWCTR4, []byte{byte(vrh)})
}

// SetGammaTable loads the positive (SET_GAMMA3 and 4) and negative (SET_GAMMA1
// and 2) gamma curves.
func (d *GC9A01Full) SetGammaTable(positive, negative [12]byte) error {
	for _, step := range []struct {
		cmd    uint8
		params []byte
	}{
		{gc9a01CmdGAMMA3, positive[:6]},
		{gc9a01CmdGAMMA4, positive[6:]},
		{gc9a01CmdGAMMA1, negative[:6]},
		{gc9a01CmdGAMMA2, negative[6:]},
	} {
		if err := d.SendCommand(step.cmd, step.params); err != nil {
			return err
		}
	}
	return nil
}
