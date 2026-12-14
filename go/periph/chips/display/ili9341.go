package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ILI9341 panel size in rotation 0 (the whole controller RAM).
const (
	ILI9341Width  = 240
	ILI9341Height = 320
)

const (
	ili9341CmdWRDISBV  uint8 = 0x51
	ili9341CmdWRCTRLD  uint8 = 0x53
	ili9341CmdWRCABC   uint8 = 0x55
	ili9341CmdFRMCTR1  uint8 = 0xB1
	ili9341CmdINVTR    uint8 = 0xB4
	ili9341CmdPWCTR1   uint8 = 0xC0
	ili9341CmdPWCTR2   uint8 = 0xC1
	ili9341CmdVMCTR1   uint8 = 0xC5
	ili9341CmdVMCTR2   uint8 = 0xC7
	ili9341CmdPGAMCTRL uint8 = 0xE0
	ili9341CmdNGAMCTRL uint8 = 0xE1
)

// Power, timing, pump and gamma values sent at initialisation, in this order.
var ili9341Init = []struct {
	cmd    uint8
	params []byte
}{
	{0xCF, []byte{0x00, 0xC1, 0x30}},             // power control B
	{0xED, []byte{0x64, 0x03, 0x12, 0x81}},       // power-on sequence
	{0xE8, []byte{0x85, 0x00, 0x78}},             // driver timing A
	{0xCB, []byte{0x39, 0x2C, 0x00, 0x34, 0x02}}, // power control A
	{0xF7, []byte{0x20}},                         // pump ratio
	{0xEA, []byte{0x00, 0x00}},                   // driver timing B
	{0xC0, []byte{0x23}},                         // PWCTR1
	{0xC1, []byte{0x10}},                         // PWCTR2
	{0xC5, []byte{0x3E, 0x28}},                   // VMCTR1
	{0xC7, []byte{0x86}},                         // VMCTR2
	{0xB1, []byte{0x00, 0x18}},                   // FRMCTR1
	{0xB6, []byte{0x08, 0x82, 0x27}},             // DFUNCTR
	{0xF2, []byte{0x00}},                         // 3GAMMA off
	{0x26, []byte{0x01}},                         // GAMSET
	{0xE0, []byte{0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00}}, // PGAMCTRL
	{0xE1, []byte{0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F}}, // NGAMCTRL
}

var ili9341Config = mipiTFTConfig{
	ramWidth:    ILI9341Width,
	ramHeight:   ILI9341Height,
	format:      connection.PixelFormatRGB565,
	colmod:      0x55,
	resetWait:   120 * time.Millisecond,
	swresetWait: 120 * time.Millisecond,
	slpoutWait:  120 * time.Millisecond,
	slpinWait:   120 * time.Millisecond, // SLPOUT may not follow SLPIN sooner
}

// ILI9341Minimal drives an ILI9341 colour TFT controller (240 x 320) over
// 4-wire SPI. There is no framebuffer: every drawing call writes straight to
// display RAM. See specs/display/ili9341.md.
//
// The connection is a connection.DisplayConn with no BUSY pin.
type ILI9341Minimal struct {
	*MIPITFTMinimal
}

// NewILI9341Minimal initialises the controller and clears the panel to black.
//
// rotation is 0..3. mirrorX flips the column direction (true for the common
// modules), invert is true for IPS modules, bgr selects a blue-green-red colour
// filter (true for the common modules).
//
// It returns ErrTFTArgument for a rotation outside 0..3.
func NewILI9341Minimal(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*ILI9341Minimal, error) {
	panel := mipiTFTPanel{width: ILI9341Width, height: ILI9341Height, rotation: rotation,
		invert: invert, bgr: bgr, mirrorX: mirrorX}
	tft, err := newMIPITFT(conn, ili9341Config, panel, func(c connection.DisplayConn) error {
		for _, step := range ili9341Init {
			if err := c.SendCommand(step.cmd, step.params); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return &ILI9341Minimal{tft}, nil
}

// ILI9341Full adds the generic TFT operations of MIPITFTFull and the ILI9341
// brightness, frame rate, inversion control, voltage and gamma settings.
type ILI9341Full struct {
	*ILI9341Minimal
	MIPITFTFull
}

// NewILI9341Full is NewILI9341Minimal returning the full driver.
func NewILI9341Full(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*ILI9341Full, error) {
	m, err := NewILI9341Minimal(conn, rotation, mirrorX, invert, bgr)
	if err != nil {
		return nil, err
	}
	return &ILI9341Full{m, MIPITFTFull{m.MIPITFTMinimal}}, nil
}

// SetBrightness sets the display brightness (0..255) on the LEDPWM pin and
// enables brightness control. It is only visible if the module drives its
// backlight from LEDPWM.
func (d *ILI9341Full) SetBrightness(value uint8) error {
	if err := d.SendCommand(ili9341CmdWRDISBV, []byte{value}); err != nil {
		return err
	}
	return d.SendCommand(ili9341CmdWRCTRLD, []byte{0x24})
}

// SetContentAdaptive selects content-adaptive brightness: mode 0 off, 1 user
// interface, 2 still picture, 3 moving image.
func (d *ILI9341Full) SetContentAdaptive(mode int) error {
	if mode < 0 || mode > 3 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9341CmdWRCABC, []byte{byte(mode)})
}

// SetFrameRate sets the frame rate in normal mode:
// 615 kHz / (rtna * 2^diva * 324), rtna 16..31 clocks per line, diva 0..3.
func (d *ILI9341Full) SetFrameRate(rtna, diva int) error {
	if rtna < 16 || rtna > 31 || diva < 0 || diva > 3 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9341CmdFRMCTR1, []byte{byte(diva), byte(rtna)})
}

// SetInversionControl selects line, column or frame inversion of the panel
// drive per mode (INVTR). This is the drive scheme, not the picture inversion
// of SetInversion.
func (d *ILI9341Full) SetInversionControl(normal, idle, partial bool) error {
	var value byte
	if normal {
		value |= 0x04
	}
	if idle {
		value |= 0x02
	}
	if partial {
		value |= 0x01
	}
	return d.SendCommand(ili9341CmdINVTR, []byte{value})
}

// SetPowerControl sets the grayscale voltage (vrh 3..63, GVDD = 3.00 V +
// 0.05 V * (vrh - 3)) and the step-up factors (bt 0..3).
func (d *ILI9341Full) SetPowerControl(vrh, bt int) error {
	if vrh < 3 || vrh > 63 || bt < 0 || bt > 3 {
		return ErrTFTArgument
	}
	if err := d.SendCommand(ili9341CmdPWCTR1, []byte{byte(vrh)}); err != nil {
		return err
	}
	return d.SendCommand(ili9341CmdPWCTR2, []byte{byte(0x10 | bt)})
}

// SetVCOM sets VCOMH = 2.700 V + 0.025 V * vmh (0..127) and
// VCOML = -2.500 V + 0.025 V * vml (0..100).
func (d *ILI9341Full) SetVCOM(vmh, vml int) error {
	if vmh < 0 || vmh > 127 || vml < 0 || vml > 100 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9341CmdVMCTR1, []byte{byte(vmh), byte(vml)})
}

// SetVCOMOffset shifts VCOMH and VCOML by -63..63 steps of 25 mV.
func (d *ILI9341Full) SetVCOMOffset(offset int) error {
	if offset < -63 || offset > 63 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9341CmdVMCTR2, []byte{byte(0x80 | (offset + 64))})
}

// SetGammaTable loads the positive and negative gamma curves.
func (d *ILI9341Full) SetGammaTable(positive, negative [15]byte) error {
	if err := d.SendCommand(ili9341CmdPGAMCTRL, positive[:]); err != nil {
		return err
	}
	return d.SendCommand(ili9341CmdNGAMCTRL, negative[:])
}
