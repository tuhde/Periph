package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ST7735Panel selects the preset of a module: size, controller RAM, offsets,
// colour order and inversion.
type ST7735Panel int

// Panel presets. The zero value is the 1.8" green tab module.
const (
	ST7735Green128x160  ST7735Panel = iota // 1.8" green tab (default)
	ST7735Red128x160                       // 1.8" red tab
	ST7735Black128x160                     // 1.8" black tab
	ST7735Green128x128                     // 1.44" green tab
	ST7735Mini80x160                       // older 0.96" module
	ST7735Mini80x160IPS                    // 0.96" IPS module
)

type st7735Preset struct {
	width, height, ramWidth, ramHeight, xOffset, yOffset int
	bgr, invert                                          bool
}

var st7735Presets = [...]st7735Preset{
	ST7735Green128x160:  {128, 160, 132, 162, 2, 1, true, false},
	ST7735Red128x160:    {128, 160, 128, 160, 0, 0, true, false},
	ST7735Black128x160:  {128, 160, 128, 160, 0, 0, false, false},
	ST7735Green128x128:  {128, 128, 132, 132, 2, 1, true, false},
	ST7735Mini80x160:    {80, 160, 128, 160, 24, 0, false, false},
	ST7735Mini80x160IPS: {80, 160, 132, 162, 26, 1, true, true},
}

const (
	st7735CmdFRMCTR1 uint8 = 0xB1
	st7735CmdINVCTR  uint8 = 0xB4
	st7735CmdPWCTR1  uint8 = 0xC0
	st7735CmdPWCTR2  uint8 = 0xC1
	st7735CmdVMCTR1  uint8 = 0xC5
	st7735CmdGMCTRP1 uint8 = 0xE0
	st7735CmdGMCTRN1 uint8 = 0xE1
)

// Vendor initialisation sequence.
var st7735Init = []struct {
	cmd    uint8
	params []byte
}{
	{0xB1, []byte{0x01, 0x2C, 0x2D}},
	{0xB2, []byte{0x01, 0x2C, 0x2D}},
	{0xB3, []byte{0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D}},
	{0xB4, []byte{0x07}},
	{0xC0, []byte{0xA2, 0x02, 0x84}},
	{0xC1, []byte{0xC5}},
	{0xC2, []byte{0x0A, 0x00}},
	{0xC3, []byte{0x8A, 0x2A}},
	{0xC4, []byte{0x8A, 0xEE}},
	{0xC5, []byte{0x0E}},
	{0xE0, []byte{0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10}},
	{0xE1, []byte{0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10}},
}

// ST7735Tristate overrides a boolean of the panel preset.
type ST7735Tristate int

// Values of ST7735Tristate; the zero value keeps the preset.
const (
	ST7735Preset ST7735Tristate = iota
	ST7735On
	ST7735Off
)

func (t ST7735Tristate) or(preset bool) bool {
	if t == ST7735Preset {
		return preset
	}
	return t == ST7735On
}

// ST7735Options configures the driver. The zero value is the default: a 1.8"
// green tab module in rotation 0.
type ST7735Options struct {
	Panel    ST7735Panel
	Rotation int // 0..3, clockwise quarter turns
	// Width and Height are the panel size in rotation 0; 0 takes the preset's.
	Width, Height int
	// XOffset and YOffset are the RAM column and row of the first visible
	// pixel; nil takes the preset's, or centres a panel of a custom size.
	XOffset, YOffset *int
	Invert, BGR      ST7735Tristate
}

// ST7735Minimal drives an ST7735 colour TFT controller (up to 132 x 162) over
// 4-wire SPI. There is no framebuffer: every drawing call writes straight to
// display RAM. See specs/display/st7735.md.
//
// The connection is a connection.DisplayConn with no BUSY pin.
type ST7735Minimal struct {
	*MIPITFTMinimal
}

// NewST7735Minimal initialises the controller and clears the panel to black.
//
// It returns ErrTFTSize if the panel does not fit into the controller RAM of the
// preset and ErrTFTArgument for an unknown preset or a rotation outside 0..3.
func NewST7735Minimal(conn connection.DisplayConn, opts ST7735Options) (*ST7735Minimal, error) {
	if opts.Panel < 0 || int(opts.Panel) >= len(st7735Presets) {
		return nil, ErrTFTArgument
	}
	p := st7735Presets[opts.Panel]
	width, height := opts.Width, opts.Height
	if width == 0 {
		width = p.width
	}
	if height == 0 {
		height = p.height
	}
	xOffset, yOffset := p.xOffset, p.yOffset
	if width != p.width || height != p.height {
		xOffset, yOffset = (p.ramWidth-width)/2, (p.ramHeight-height)/2
	}
	if opts.XOffset != nil {
		xOffset = *opts.XOffset
	}
	if opts.YOffset != nil {
		yOffset = *opts.YOffset
	}
	config := mipiTFTConfig{
		ramWidth:    p.ramWidth,
		ramHeight:   p.ramHeight,
		format:      connection.PixelFormatRGB565,
		colmod:      0x55,
		resetWait:   120 * time.Millisecond,
		swresetWait: 120 * time.Millisecond,
		slpoutWait:  120 * time.Millisecond,
		slpinWait:   120 * time.Millisecond,
	}
	panel := mipiTFTPanel{width: width, height: height, xOffset: xOffset, yOffset: yOffset, rotation: opts.Rotation,
		invert: opts.Invert.or(p.invert), bgr: opts.BGR.or(p.bgr)}
	tft, err := newMIPITFT(conn, config, panel, func(c connection.DisplayConn) error {
		for _, step := range st7735Init {
			if err := c.SendCommand(step.cmd, step.params); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	return &ST7735Minimal{tft}, nil
}

// ST7735Full adds the generic TFT operations of MIPITFTFull and the ST7735
// frame rate, inversion, voltage and gamma
// settings.
type ST7735Full struct {
	*ST7735Minimal
	MIPITFTFull
}

// NewST7735Full is NewST7735Minimal returning the full driver.
func NewST7735Full(conn connection.DisplayConn, opts ST7735Options) (*ST7735Full, error) {
	m, err := NewST7735Minimal(conn, opts)
	if err != nil {
		return nil, err
	}
	return &ST7735Full{m, MIPITFTFull{m.MIPITFTMinimal}}, nil
}

// SetFrameRate sets the frame rate in normal mode:
// 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)). rtna is 0..15, the
// porches front and back are 1..63 lines (the initialisation uses 1, 44, 45).
func (d *ST7735Full) SetFrameRate(rtna, front, back int) error {
	if rtna < 0 || rtna > 15 || front < 1 || front > 63 || back < 1 || back > 63 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7735CmdFRMCTR1, []byte{byte(rtna), byte(front), byte(back)})
}

// SetInversionControl selects column (true) or dot (false) inversion in normal,
// idle and partial mode.
func (d *ST7735Full) SetInversionControl(normal, idle, partial bool) error {
	var value byte
	if normal {
		value |= 4
	}
	if idle {
		value |= 2
	}
	if partial {
		value |= 1
	}
	return d.SendCommand(st7735CmdINVCTR, []byte{value})
}

// SetPowerControl sets the analog supply and grayscale reference levels: avdd
// 0..7 (4.5 V + 0.1 V per step), vrhp and vrhn 0..31 (GVDD / GVCL, 4.7 V -
// 0.05 V per step).
func (d *ST7735Full) SetPowerControl(avdd, vrhp, vrhn int) error {
	if avdd < 0 || avdd > 7 || vrhp < 0 || vrhp > 31 || vrhn < 0 || vrhn > 31 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7735CmdPWCTR1, []byte{byte(avdd<<5 | vrhp), byte(vrhn), 0x84})
}

// SetGateVoltage sets the gate supply levels: vgh25 0..3, vgl 0..3, vgh 0..2.
func (d *ST7735Full) SetGateVoltage(vgh25, vgl, vgh int) error {
	if vgh25 < 0 || vgh25 > 3 || vgl < 0 || vgl > 3 || vgh < 0 || vgh > 2 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7735CmdPWCTR2, []byte{byte(vgh25<<6 | vgl<<2 | vgh)})
}

// SetVCOM sets VCOM = -(0.425 V + 0.025 V * code), code 0..63.
func (d *ST7735Full) SetVCOM(code int) error {
	if code < 0 || code > 63 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7735CmdVMCTR1, []byte{byte(code)})
}

// SetGammaTable loads the positive and negative gamma correction curves.
func (d *ST7735Full) SetGammaTable(positive, negative [16]byte) error {
	if err := d.SendCommand(st7735CmdGMCTRP1, positive[:]); err != nil {
		return err
	}
	return d.SendCommand(st7735CmdGMCTRN1, negative[:])
}
