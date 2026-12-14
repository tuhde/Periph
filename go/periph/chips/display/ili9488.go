package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ILI9488 panel size in rotation 0 (the whole controller RAM).
const (
	ILI9488Width  = 320
	ILI9488Height = 480
)

const (
	ili9488CmdWRDISBV  uint8 = 0x51
	ili9488CmdWRCTRLD  uint8 = 0x53
	ili9488CmdWRCABC   uint8 = 0x55
	ili9488CmdFRMCTR1  uint8 = 0xB1
	ili9488CmdINVTR    uint8 = 0xB4
	ili9488CmdPWCTRL1  uint8 = 0xC0
	ili9488CmdPWCTRL2  uint8 = 0xC1
	ili9488CmdVMCTRL   uint8 = 0xC5
	ili9488CmdPGAMCTRL uint8 = 0xE0
	ili9488CmdNGAMCTRL uint8 = 0xE1
)

type ili9488Step struct {
	cmd    uint8
	params []byte
}

// Panel, power and gamma values sent at initialisation, in this order.
var ili9488Init = []ili9488Step{
	{0xE0, []byte{0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78, 0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F}}, // PGAMCTRL
	{0xE1, []byte{0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45, 0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F}}, // NGAMCTRL
	{0xC0, []byte{0x17, 0x15}},             // PWCTRL1
	{0xC1, []byte{0x41}},                   // PWCTRL2
	{0xC5, []byte{0x00, 0x12, 0x80}},       // VMCTRL
	{0xB0, []byte{0x00}},                   // IFMODE
	{0xB1, []byte{0xA0}},                   // FRMCTR1
	{0xB4, []byte{0x02}},                   // INVTR
	{0xB6, []byte{0x02, 0x02, 0x3B}},       // DISCTRL
	{0xB7, []byte{0xC6}},                   // ETMOD
	{0xF7, []byte{0xA9, 0x51, 0x2C, 0x82}}, // Adjust control 3
}

var ili9488Config = mipiTFTConfig{
	ramWidth:    ILI9488Width,
	ramHeight:   ILI9488Height,
	format:      connection.PixelFormatRGB666,
	colmod:      0x66,
	resetWait:   120 * time.Millisecond,
	swresetWait: 120 * time.Millisecond,
	slpoutWait:  120 * time.Millisecond,
	slpinWait:   120 * time.Millisecond, // SLPOUT may not follow SLPIN sooner
}

// ILI9488Minimal drives an ILI9488 colour TFT controller (320 x 480) over
// 4-wire SPI. There is no framebuffer: every drawing call writes straight to
// display RAM. Over SPI the chip only takes 18-bit pixels: the API stays RGB565
// and the display connection converts to three bytes per pixel. See specs/display/ili9488.md.
//
// The connection is a connection.DisplayConn with no BUSY pin.
type ILI9488Minimal struct {
	*MIPITFTMinimal
}

// NewILI9488Minimal initialises the controller and clears the panel to black.
//
// rotation is 0..3. mirrorX flips the column direction (true for the common
// modules), invert is true for IPS modules, bgr selects a blue-green-red colour
// filter (true for the common modules).
//
// It returns ErrTFTArgument for a rotation outside 0..3.
func NewILI9488Minimal(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*ILI9488Minimal, error) {
	panel := mipiTFTPanel{width: ILI9488Width, height: ILI9488Height, rotation: rotation,
		invert: invert, bgr: bgr, mirrorX: mirrorX}
	tft, err := newMIPITFT(conn, ili9488Config, panel, func(c connection.DisplayConn) error {
		for _, step := range ili9488Init {
			if err := c.SendCommand(step.cmd, step.params); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return &ILI9488Minimal{tft}, nil
}

// ILI9488Full adds the generic TFT operations of MIPITFTFull and the ILI9488
// brightness, frame rate, inversion, voltage and gamma settings. SetGammaCurve
// is not supported.
type ILI9488Full struct {
	*ILI9488Minimal
	MIPITFTFull
}

// NewILI9488Full is NewILI9488Minimal returning the full driver.
func NewILI9488Full(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*ILI9488Full, error) {
	m, err := NewILI9488Minimal(conn, rotation, mirrorX, invert, bgr)
	if err != nil {
		return nil, err
	}
	return &ILI9488Full{m, MIPITFTFull{m.MIPITFTMinimal}}, nil
}

// SetGammaCurve is not supported: the ILI9488 has no predefined gamma curves.
// It always returns ErrTFTArgument.
func (d *ILI9488Full) SetGammaCurve(curve int) error {
	return ErrTFTArgument
}

// SetBrightness sets the display brightness (0..255) on the PWM output and
// enables brightness control. It is only visible if the module drives its
// backlight from the chip's PWM output.
func (d *ILI9488Full) SetBrightness(value uint8) error {
	if err := d.SendCommand(ili9488CmdWRDISBV, []byte{value}); err != nil {
		return err
	}
	return d.SendCommand(ili9488CmdWRCTRLD, []byte{0x24})
}

// SetContentAdaptive selects content-adaptive brightness: mode 0 off, 1 user
// interface, 2 still picture, 3 moving image.
func (d *ILI9488Full) SetContentAdaptive(mode int) error {
	if mode < 0 || mode > 3 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9488CmdWRCABC, []byte{byte(mode)})
}

// SetFrameRate sets the frame rate in normal mode, with frs 0..15, diva 0..3
// and rtna 16..31. (10, 0, 17) is the initialisation rate of 60.76 Hz.
func (d *ILI9488Full) SetFrameRate(frs, diva, rtna int) error {
	if frs < 0 || frs > 15 || diva < 0 || diva > 3 || rtna < 16 || rtna > 31 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9488CmdFRMCTR1, []byte{byte(frs<<4 | diva), byte(rtna)})
}

// SetDotInversion selects the panel drive inversion: 0 column, 1 or 2 dot
// inversion. This is the drive scheme, not the picture inversion of
// SetInversion.
func (d *ILI9488Full) SetDotInversion(dots int) error {
	if dots < 0 || dots > 2 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9488CmdINVTR, []byte{byte(dots)})
}

// SetPowerControl sets the gamma reference voltages vrh1 and vrh2 (1..31 each)
// and the step-up factor setting bt (0, 1 or 3..7).
func (d *ILI9488Full) SetPowerControl(vrh1, vrh2, bt int) error {
	if vrh1 < 1 || vrh1 > 31 || vrh2 < 1 || vrh2 > 31 || bt < 0 || bt > 7 || bt == 2 {
		return ErrTFTArgument
	}
	if err := d.SendCommand(ili9488CmdPWCTRL1, []byte{byte(vrh1), byte(vrh2)}); err != nil {
		return err
	}
	return d.SendCommand(ili9488CmdPWCTRL2, []byte{byte(0x40 | bt)})
}

// SetVCOM sets VCOM = -2 V + 0.015625 V * vcm, vcm 0..128.
func (d *ILI9488Full) SetVCOM(vcm int) error {
	if vcm < 0 || vcm > 128 {
		return ErrTFTArgument
	}
	return d.SendCommand(ili9488CmdVMCTRL, []byte{0x00, byte(vcm), 0x80})
}

// SetGammaTable loads the positive and negative gamma curves.
func (d *ILI9488Full) SetGammaTable(positive, negative [15]byte) error {
	if err := d.SendCommand(ili9488CmdPGAMCTRL, positive[:]); err != nil {
		return err
	}
	return d.SendCommand(ili9488CmdNGAMCTRL, negative[:])
}
