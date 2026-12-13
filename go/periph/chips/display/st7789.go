package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ST7789 controller RAM size, and the default panel size.
const (
	ST7789Width  = 240
	ST7789Height = 320
)

const (
	st7789CmdWRDISBV   uint8 = 0x51
	st7789CmdWRCTRLD   uint8 = 0x53
	st7789CmdWRCACE    uint8 = 0x55
	st7789CmdPORCTRL   uint8 = 0xB2
	st7789CmdGCTRL     uint8 = 0xB7
	st7789CmdVCOMS     uint8 = 0xBB
	st7789CmdVDVVRHEN  uint8 = 0xC2
	st7789CmdVRHS      uint8 = 0xC3
	st7789CmdVDVS      uint8 = 0xC4
	st7789CmdFRCTRL2   uint8 = 0xC6
	st7789CmdPWCTRL1   uint8 = 0xD0
	st7789CmdPVGAMCTRL uint8 = 0xE0
	st7789CmdNVGAMCTRL uint8 = 0xE1
)

var st7789Config = mipiTFTConfig{
	ramWidth:    ST7789Width,
	ramHeight:   ST7789Height,
	format:      connection.PixelFormatRGB565,
	colmod:      0x55,
	resetWait:   120 * time.Millisecond,
	swresetWait: 120 * time.Millisecond,
	slpoutWait:  120 * time.Millisecond,
	slpinWait:   5 * time.Millisecond,
}

// ST7789Minimal drives an ST7789 colour TFT controller (up to 240 x 320) over
// 4-wire SPI. There is no framebuffer: every drawing call writes straight to
// display RAM. See specs/display/st7789.md.
//
// The connection is a connection.DisplayConn with no BUSY pin.
type ST7789Minimal struct {
	*MIPITFTMinimal
}

// NewST7789Minimal initialises the controller and clears the panel to black.
//
// width and height are the panel size in rotation 0. xOffset and yOffset are
// the RAM column and row of the first visible pixel; -1 centres the panel (the
// y offset of a 240 x 240 panel is 0). rotation is 0..3, invert is true for the
// common IPS modules, bgr selects a blue-green-red colour filter.
//
// It returns ErrTFTSize if the panel does not fit into 240 x 320 and
// ErrTFTArgument for a rotation outside 0..3.
func NewST7789Minimal(conn connection.DisplayConn, width, height, xOffset, yOffset, rotation int, invert, bgr bool) (*ST7789Minimal, error) {
	if xOffset == -1 {
		xOffset = (ST7789Width - width) / 2
	}
	if yOffset == -1 {
		if width == 240 && height == 240 {
			yOffset = 0
		} else {
			yOffset = (ST7789Height - height) / 2
		}
	}
	panel := mipiTFTPanel{width: width, height: height, xOffset: xOffset, yOffset: yOffset, rotation: rotation, invert: invert, bgr: bgr}
	tft, err := newMIPITFT(conn, st7789Config, panel, func(connection.DisplayConn) error { return nil })
	if err != nil {
		return nil, err
	}
	return &ST7789Minimal{tft}, nil
}

// ST7789Full adds the generic TFT operations of MIPITFTFull and the ST7789
// brightness, frame rate, voltage and gamma settings.
type ST7789Full struct {
	*ST7789Minimal
	MIPITFTFull
}

// NewST7789Full is NewST7789Minimal returning the full driver.
func NewST7789Full(conn connection.DisplayConn, width, height, xOffset, yOffset, rotation int, invert, bgr bool) (*ST7789Full, error) {
	m, err := NewST7789Minimal(conn, width, height, xOffset, yOffset, rotation, invert, bgr)
	if err != nil {
		return nil, err
	}
	return &ST7789Full{m, MIPITFTFull{m.MIPITFTMinimal}}, nil
}

// SetBrightness sets the display brightness (0..255) on the LEDPWM pin and
// enables brightness control. It is only visible if the module drives its
// backlight from LEDPWM.
func (d *ST7789Full) SetBrightness(value uint8) error {
	if err := d.SendCommand(st7789CmdWRDISBV, []byte{value}); err != nil {
		return err
	}
	return d.SendCommand(st7789CmdWRCTRLD, []byte{0x24})
}

// SetContentAdaptive selects content-adaptive brightness (mode 0 off, 1 user
// interface, 2 still picture, 3 moving image) and colour enhancement (0, 1 or
// 3; -1 leaves it disabled).
func (d *ST7789Full) SetContentAdaptive(mode, enhancement int) error {
	if mode < 0 || mode > 3 || (enhancement != -1 && enhancement != 0 && enhancement != 1 && enhancement != 3) {
		return ErrTFTArgument
	}
	value := byte(mode)
	if enhancement >= 0 {
		value |= 0x80 | byte(enhancement)<<4
	}
	return d.SendCommand(st7789CmdWRCACE, []byte{value})
}

// SetFrameRate sets the frame rate in normal mode:
// 10 MHz / ((320 + front + back) * (250 + 16 * rtn)). rtn is 0..31
// (0 = 119 Hz, 15 = 60 Hz, 31 = 39 Hz at the default porches).
func (d *ST7789Full) SetFrameRate(rtn int, columnInversion bool) error {
	if rtn < 0 || rtn > 31 {
		return ErrTFTArgument
	}
	value := byte(rtn)
	if columnInversion {
		value |= 0xE0
	}
	return d.SendCommand(st7789CmdFRCTRL2, []byte{value})
}

// SetPorch sets the back and front porch in lines, 1..127 each.
func (d *ST7789Full) SetPorch(back, front int) error {
	if back < 1 || back > 127 || front < 1 || front > 127 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7789CmdPORCTRL, []byte{byte(back), byte(front), 0x00, 0x33, 0x33})
}

// SetGateVoltage sets the gate high and low voltage codes, 0..7 each.
func (d *ST7789Full) SetGateVoltage(vgh, vgl int) error {
	if vgh < 0 || vgh > 7 || vgl < 0 || vgl > 7 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7789CmdGCTRL, []byte{byte(vgh<<4 | vgl)})
}

// SetVCOM sets VCOM = 0.1 V + 0.025 V * code, code 0..63.
func (d *ST7789Full) SetVCOM(code int) error {
	if code < 0 || code > 63 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7789CmdVCOMS, []byte{byte(code)})
}

// setFromRegister enables VRH/VDV from registers and writes one of them.
func (d *ST7789Full) setFromRegister(cmd uint8, code, maximum int) error {
	if code < 0 || code > maximum {
		return ErrTFTArgument
	}
	if err := d.SendCommand(st7789CmdVDVVRHEN, []byte{0x01, 0xFF}); err != nil {
		return err
	}
	return d.SendCommand(cmd, []byte{byte(code)})
}

// SetVRH sets the grayscale voltage level VRH from the register, code 0..39.
func (d *ST7789Full) SetVRH(code int) error { return d.setFromRegister(st7789CmdVRHS, code, 39) }

// SetVDV sets VDV = 0.025 V * (code - 32) from the register, code 0..63.
func (d *ST7789Full) SetVDV(code int) error { return d.setFromRegister(st7789CmdVDVS, code, 63) }

// SetPowerControl sets the analog supply levels: avdd 0..2, avcl 0..2, vds 0..3.
func (d *ST7789Full) SetPowerControl(avdd, avcl, vds int) error {
	if avdd < 0 || avdd > 2 || avcl < 0 || avcl > 2 || vds < 0 || vds > 3 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7789CmdPWCTRL1, []byte{0xA4, byte(avdd<<6 | avcl<<4 | vds)})
}

// SetGammaTable loads the positive and negative gamma curves.
func (d *ST7789Full) SetGammaTable(positive, negative [14]byte) error {
	if err := d.SendCommand(st7789CmdPVGAMCTRL, positive[:]); err != nil {
		return err
	}
	return d.SendCommand(st7789CmdNVGAMCTRL, negative[:])
}
