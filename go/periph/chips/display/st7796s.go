package display

import (
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ST7796S panel size in rotation 0 (the whole controller RAM).
const (
	ST7796SWidth  = 320
	ST7796SHeight = 480
)

const (
	st7796sCmdWRDISBV   uint8 = 0x51
	st7796sCmdWRCTRLD   uint8 = 0x53
	st7796sCmdWRCABC    uint8 = 0x55
	st7796sCmdFRMCTR1   uint8 = 0xB1
	st7796sCmdDIC       uint8 = 0xB4
	st7796sCmdPWR1      uint8 = 0xC0
	st7796sCmdPWR2      uint8 = 0xC1
	st7796sCmdVCMPCTL   uint8 = 0xC5
	st7796sCmdVCMOffset uint8 = 0xC6
	st7796sCmdPGC       uint8 = 0xE0
	st7796sCmdNGC       uint8 = 0xE1
	st7796sCmdCSCON     uint8 = 0xF0 // unlocks and locks the commands from 0xB0 upwards
)

type st7796sStep struct {
	cmd    uint8
	params []byte
}

// Panel, power and gamma values sent at initialisation, in this order.
var st7796sInit = []st7796sStep{
	{0xB4, []byte{0x01}},                                           // DIC
	{0xB6, []byte{0x80, 0x02, 0x3B}},                               // DFC
	{0xE8, []byte{0x40, 0x8A, 0x00, 0x00, 0x29, 0x19, 0xA5, 0x33}}, // DOCA
	{0xC1, []byte{0x06}},                                           // PWR2
	{0xC2, []byte{0xA7}},                                           // PWR3
	{0xC5, []byte{0x18}},                                           // VCMPCTL
	{0xE0, []byte{0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B}}, // PGC
	{0xE1, []byte{0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B}}, // NGC
}

// st7796sSendLocked sends the steps with the command set lock open.
func st7796sSendLocked(send func(uint8, []byte) error, steps []st7796sStep) error {
	all := []st7796sStep{{st7796sCmdCSCON, []byte{0xC3}}, {st7796sCmdCSCON, []byte{0x96}}}
	all = append(all, steps...)
	all = append(all, st7796sStep{st7796sCmdCSCON, []byte{0x3C}}, st7796sStep{st7796sCmdCSCON, []byte{0x69}})
	for _, step := range all {
		if err := send(step.cmd, step.params); err != nil {
			return err
		}
	}
	return nil
}

var st7796sConfig = mipiTFTConfig{
	ramWidth:    ST7796SWidth,
	ramHeight:   ST7796SHeight,
	format:      connection.PixelFormatRGB565,
	colmod:      0x55,
	resetWait:   120 * time.Millisecond,
	swresetWait: 120 * time.Millisecond,
	slpoutWait:  120 * time.Millisecond,
	slpinWait:   120 * time.Millisecond, // SLPOUT may not follow SLPIN sooner
}

// ST7796SMinimal drives an ST7796S colour TFT controller (320 x 480) over
// 4-wire SPI. There is no framebuffer: every drawing call writes straight to
// display RAM. See specs/display/st7796s.md.
//
// The connection is a connection.DisplayConn with no BUSY pin.
type ST7796SMinimal struct {
	*MIPITFTMinimal
}

// NewST7796SMinimal initialises the controller and clears the panel to black.
//
// rotation is 0..3. mirrorX flips the column direction (true for the common
// modules), invert is true for IPS modules, bgr selects a blue-green-red colour
// filter (true for the common modules).
//
// It returns ErrTFTArgument for a rotation outside 0..3.
func NewST7796SMinimal(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*ST7796SMinimal, error) {
	panel := mipiTFTPanel{width: ST7796SWidth, height: ST7796SHeight, rotation: rotation,
		invert: invert, bgr: bgr, mirrorX: mirrorX}
	tft, err := newMIPITFT(conn, st7796sConfig, panel, func(c connection.DisplayConn) error {
		return st7796sSendLocked(c.SendCommand, st7796sInit)
	})
	if err != nil {
		return nil, err
	}
	return &ST7796SMinimal{tft}, nil
}

// ST7796SFull adds the generic TFT operations of MIPITFTFull and the ST7796S
// brightness, frame rate, inversion, voltage and gamma settings. SetGammaCurve
// is not supported.
type ST7796SFull struct {
	*ST7796SMinimal
	MIPITFTFull
}

// NewST7796SFull is NewST7796SMinimal returning the full driver.
func NewST7796SFull(conn connection.DisplayConn, rotation int, mirrorX, invert, bgr bool) (*ST7796SFull, error) {
	m, err := NewST7796SMinimal(conn, rotation, mirrorX, invert, bgr)
	if err != nil {
		return nil, err
	}
	return &ST7796SFull{m, MIPITFTFull{m.MIPITFTMinimal}}, nil
}

// SetGammaCurve is not supported: the ST7796S has no predefined gamma curves.
// It always returns ErrTFTArgument.
func (d *ST7796SFull) SetGammaCurve(curve int) error {
	return ErrTFTArgument
}

func (d *ST7796SFull) sendProtected(cmd uint8, params ...byte) error {
	return st7796sSendLocked(d.SendCommand, []st7796sStep{{cmd, params}})
}

// SetBrightness sets the display brightness (0..255) on the PWM output and
// enables brightness control. It is only visible if the module drives its
// backlight from the chip's PWM output.
func (d *ST7796SFull) SetBrightness(value uint8) error {
	if err := d.SendCommand(st7796sCmdWRDISBV, []byte{value}); err != nil {
		return err
	}
	return d.SendCommand(st7796sCmdWRCTRLD, []byte{0x24})
}

// SetContentAdaptive selects content-adaptive brightness: mode 0 off, 1 user
// interface, 2 still picture, 3 moving image.
func (d *ST7796SFull) SetContentAdaptive(mode int) error {
	if mode < 0 || mode > 3 {
		return ErrTFTArgument
	}
	return d.SendCommand(st7796sCmdWRCABC, []byte{byte(mode)})
}

// SetFrameRate sets the frame rate in normal mode:
// 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2^diva, with frs 0..15,
// rtna 0..31 and diva 0..3. (10, 16, 0) gives 60 Hz.
func (d *ST7796SFull) SetFrameRate(frs, rtna, diva int) error {
	if frs < 0 || frs > 15 || rtna < 0 || rtna > 31 || diva < 0 || diva > 3 {
		return ErrTFTArgument
	}
	return d.sendProtected(st7796sCmdFRMCTR1, byte(frs<<4|diva), byte(rtna))
}

// SetDotInversion selects the panel drive inversion: 0 column, 1 or 2 dot
// inversion. This is the drive scheme, not the picture inversion of
// SetInversion.
func (d *ST7796SFull) SetDotInversion(dots int) error {
	if dots < 0 || dots > 2 {
		return ErrTFTArgument
	}
	return d.sendProtected(st7796sCmdDIC, byte(dots))
}

// SetPowerControl sets the grayscale reference voltage, vrh 0..39:
// VAP = 3.55 V + 0.05 V * vrh + VCOM.
func (d *ST7796SFull) SetPowerControl(vrh int) error {
	if vrh < 0 || vrh > 39 {
		return ErrTFTArgument
	}
	return d.sendProtected(st7796sCmdPWR2, byte(vrh))
}

// SetGateVoltages selects the gate driver voltages, vghs and vgls 0..7.
func (d *ST7796SFull) SetGateVoltages(vghs, vgls int) error {
	if vghs < 0 || vghs > 7 || vgls < 0 || vgls > 7 {
		return ErrTFTArgument
	}
	return d.sendProtected(st7796sCmdPWR1, 0x80, byte(vghs<<4|vgls))
}

// SetVCOM sets VCOM = 0.300 V + 0.025 V * vcmp, vcmp 0..63.
func (d *ST7796SFull) SetVCOM(vcmp int) error {
	if vcmp < 0 || vcmp > 63 {
		return ErrTFTArgument
	}
	return d.sendProtected(st7796sCmdVCMPCTL, byte(vcmp))
}

// SetVCOMOffset shifts VCOM by -32..31 steps of 25 mV, replacing the stored NV
// value.
func (d *ST7796SFull) SetVCOMOffset(offset int) error {
	if offset < -32 || offset > 31 {
		return ErrTFTArgument
	}
	return d.sendProtected(st7796sCmdVCMOffset, byte(0x80|(offset&0x3F)))
}

// SetGammaTable loads the positive and negative gamma curves.
func (d *ST7796SFull) SetGammaTable(positive, negative [14]byte) error {
	return st7796sSendLocked(d.SendCommand, []st7796sStep{{st7796sCmdPGC, positive[:]}, {st7796sCmdNGC, negative[:]}})
}
