package display

import (
	"errors"
	"fmt"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// IL0376F colours. IL0376FRed is drawn as black in IL0376FModeKW.
const (
	IL0376FBlack uint8 = 0
	IL0376FGray1 uint8 = 1
	IL0376FGray2 uint8 = 2
	IL0376FWhite uint8 = 3
	IL0376FRed   uint8 = 4
)

// IL0376F pixel modes (PSR.KWR): black/white (default) and black/white/red.
const (
	IL0376FModeKW  uint8 = 0
	IL0376FModeKWR uint8 = 1
)

// IL0376F maximum panel size and waveform size (eight 15-byte LUTs).
const (
	IL0376FMaxWidth     = 200
	IL0376FMaxHeight    = 300
	IL0376FWaveformSize = 120
)

const (
	il0376fCmdPSR  uint8 = 0x00
	il0376fCmdPWR  uint8 = 0x01
	il0376fCmdPOF  uint8 = 0x02
	il0376fCmdPON  uint8 = 0x04
	il0376fCmdBTST uint8 = 0x06
	il0376fCmdDTM1 uint8 = 0x10
	il0376fCmdDRF  uint8 = 0x12
	il0376fCmdDTM2 uint8 = 0x13
	il0376fCmdLUT  uint8 = 0x20
	il0376fCmdPLL  uint8 = 0x30
	il0376fCmdTSC  uint8 = 0x40
	il0376fCmdTSE  uint8 = 0x41
	il0376fCmdCDI  uint8 = 0x50
	il0376fCmdLPD  uint8 = 0x51
	il0376fCmdTRES uint8 = 0x61
	il0376fCmdREV  uint8 = 0x70
	il0376fCmdFLG  uint8 = 0x71
	il0376fCmdVV   uint8 = 0x81
	il0376fCmdVDCS uint8 = 0x82
)

// ErrIL0376FBusyTimeout is returned when BUSY_N does not go high within the timeout.
var ErrIL0376FBusyTimeout = errors.New("il0376f: BUSY_N did not go high within the timeout")

// ErrIL0376FInvalidWaveform is returned for a waveform that is not 120 bytes.
var ErrIL0376FInvalidWaveform = errors.New("il0376f: waveform must be 120 bytes (eight 15-byte LUTs)")

// il0376fPLLRates is the PLL frame rate in Hz, [M-1][N-1] (power-on M = 5, N = 2 = 50 Hz).
var il0376fPLLRates = [7][7]int{
	{20, 10, 7, 5, 4, 3, 3},
	{39, 20, 13, 10, 8, 7, 6},
	{59, 29, 20, 15, 12, 10, 8},
	{78, 39, 26, 20, 16, 13, 11},
	{98, 50, 33, 24, 20, 16, 14},
	{117, 59, 39, 29, 23, 20, 17},
	{137, 68, 46, 34, 27, 23, 20},
}

func il0376fCode(value, base, step float64, maxCode int) uint8 {
	c := int((value-base)/step + 0.5)
	if c < 0 {
		c = 0
	}
	if c > maxCode {
		c = maxCode
	}
	return uint8(c)
}

// IL0376FMinimal drives an IL0376F black/white/red e-paper controller (up to
// 200 x 300; Waveshare 1.54inch e-Paper (B/C) V1 believed, unverified). The
// datasheet is the Good Display IL0376F specification (2016-04-07).
//
// The chip has no OTP waveform: the eight LUTs (VCOM1, White, Black, Gray1,
// Gray2, VCOM2, Red0, Red1; 120 bytes) are a required argument and are written
// after every reset. The driver keeps the picture in framebuffers and sends it
// on Show(). Every update is DTM1 + DTM2 -> PON -> DRF -> POF, waiting on
// BUSY_N (active low) after each power/refresh step; Show blocks for the whole
// refresh (no stated duration; not yet measured).
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY_N (see specs/transport_display.md).
//
// Pixel format: the black/white plane (DTM1) has 2 bits per pixel, pixel 1 in
// D7:D6 (CDI.DDX = 1: 00 black, 01 Gray1, 10 Gray2, 11 white); the red plane
// (DTM2) has 1 bit per pixel (1 = red, assumed). A red pixel is stored as white
// in the black/white plane plus a set red bit. The drive is per pixel value,
// not NEW/OLD. Nothing here is verified on a panel; the waveform is the open
// problem (see specs/display/il0376f.md).
type IL0376FMinimal struct {
	conn        connection.DisplayConn
	width       int
	height      int
	bwRowBytes  int
	redRowBytes int
	bwSize      int
	redSize     int
	timeout     time.Duration
	bw          []byte
	red         []byte // allocated by SetMode(IL0376FModeKWR)
	waveform    []byte
	mode        uint8
	psr         uint8
	pwr         [4]byte
	cdi         uint8
	tse         uint8
	ddx         uint8
	powered     bool
	asleep      bool
}

// NewIL0376FMinimal runs the initialisation sequence: hardware reset, wait for
// BUSY_N, PSR 0xDF (K/W, scan up, shift right, DC-DC on), PWR 0F 00 08 08,
// TRES, CDI 0x17, TSE 0x80 and the eight LUTs. The panel picture is left
// unchanged until Show().
//
// waveform is the eight 15-byte LUTs in command order 0x20..0x27 (120 bytes,
// copied). width is even in 2..200, height in 1..300; busyTimeout limits every
// BUSY_N wait (<= 0 waits forever; 30 s is a good default, the refresh has no
// stated duration).
func NewIL0376FMinimal(conn connection.DisplayConn, waveform []byte, width, height int, busyTimeout time.Duration) (*IL0376FMinimal, error) {
	if width < 2 || width > IL0376FMaxWidth || width%2 != 0 {
		return nil, fmt.Errorf("il0376f: width %d must be even in 2..%d", width, IL0376FMaxWidth)
	}
	if height < 1 || height > IL0376FMaxHeight {
		return nil, fmt.Errorf("il0376f: height %d must be in 1..%d", height, IL0376FMaxHeight)
	}
	if len(waveform) != IL0376FWaveformSize {
		return nil, ErrIL0376FInvalidWaveform
	}
	d := &IL0376FMinimal{
		conn:        conn,
		width:       width,
		height:      height,
		bwRowBytes:  (width + 3) / 4,
		redRowBytes: (width + 7) / 8,
		timeout:     busyTimeout,
		waveform:    append([]byte(nil), waveform...),
		mode:        IL0376FModeKW,
		psr:         0xDF,
		pwr:         [4]byte{0x0F, 0x00, 0x08, 0x08},
		cdi:         0x17,
		tse:         0x80,
		ddx:         1,
	}
	d.bwSize = d.bwRowBytes * height
	d.redSize = d.redRowBytes * height
	d.bw = make([]byte, d.bwSize)
	for i := range d.bw {
		d.bw[i] = 0xFF
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the panel width in pixels.
func (d *IL0376FMinimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *IL0376FMinimal) Height() int { return d.height }

func (d *IL0376FMinimal) level(color uint8) uint8 {
	if color == IL0376FRed {
		if d.mode == IL0376FModeKWR && d.red != nil {
			return IL0376FWhite
		}
		return IL0376FBlack
	}
	return color & 3
}

// Clear fills the framebuffer with one colour (IL0376FWhite, IL0376FGray1,
// IL0376FGray2 or IL0376FBlack; IL0376FRed in IL0376FModeKWR, black in
// IL0376FModeKW). The panel is unchanged until Show().
func (d *IL0376FMinimal) Clear(color uint8) {
	fill := d.level(color) * 0x55
	for i := range d.bw {
		d.bw[i] = fill
	}
	if d.red != nil {
		r := byte(0)
		if color == IL0376FRed && d.mode == IL0376FModeKWR {
			r = 0xFF
		}
		for i := range d.red {
			d.red[i] = r
		}
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
// IL0376FRed is drawn as black in IL0376FModeKW.
func (d *IL0376FMinimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.bwRowBytes + (x >> 2)
	shift := uint(6 - 2*(x&3))
	d.bw[index] = d.bw[index]&^(3<<shift) | d.level(color)<<shift
	if d.red != nil {
		ri := y*d.redRowBytes + (x >> 3)
		mask := byte(0x80 >> uint(x&7))
		if color == IL0376FRed && d.mode == IL0376FModeKWR {
			d.red[ri] |= mask
		} else {
			d.red[ri] &^= mask
		}
	}
}

// Show writes both planes to the controller and runs a full display update:
// DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. A
// powered-down controller (Sleep) is re-initialised (hardware reset + LUTs)
// first. It returns ErrIL0376FBusyTimeout when a BUSY_N wait exceeds the timeout.
func (d *IL0376FMinimal) Show() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.writePlanes(); err != nil {
		return err
	}
	return d.powerCycleRefresh()
}

// Sleep powers the controller off (POF if powered). The chip has no deep
// sleep; the panel keeps its image. Show() and Wake() re-initialise (the LUT
// registers are lost on a hardware reset).
func (d *IL0376FMinimal) Sleep() error {
	if d.powered {
		if err := d.powerOff(); err != nil {
			return err
		}
	}
	d.asleep = true
	return nil
}

func (d *IL0376FMinimal) waitReady() error {
	ok, err := d.conn.WaitBusy(false, d.timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrIL0376FBusyTimeout
	}
	return nil
}

func (d *IL0376FMinimal) initSequence() error {
	d.powered = false
	if err := d.conn.Reset(); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0376fCmdPSR, []byte{d.psr}); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0376fCmdPWR, d.pwr[:]); err != nil {
		return err
	}
	tres := []byte{byte(d.width & 0xFE), byte((d.height >> 8) & 1), byte(d.height & 0xFF)}
	if err := d.conn.SendCommand(il0376fCmdTRES, tres); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0376fCmdCDI, []byte{d.cdi}); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0376fCmdTSE, []byte{d.tse}); err != nil {
		return err
	}
	return d.writeLUTs()
}

// writeLUTs sends the eight LUTs, commands 0x20..0x27, 15 bytes each.
func (d *IL0376FMinimal) writeLUTs() error {
	for i := 0; i < 8; i++ {
		if err := d.conn.SendCommand(il0376fCmdLUT+uint8(i), d.waveform[i*15:(i+1)*15]); err != nil {
			return err
		}
	}
	return nil
}

func (d *IL0376FMinimal) wake() error {
	d.asleep = false
	return d.initSequence()
}

func (d *IL0376FMinimal) sendZeros(total int) error {
	var zeros [512]byte
	for total > 0 {
		n := total
		if n > len(zeros) {
			n = len(zeros)
		}
		if err := d.conn.SendData(zeros[:n]); err != nil {
			return err
		}
		total -= n
	}
	return nil
}

func (d *IL0376FMinimal) sendInverted(plane []byte) error {
	var block [64]byte
	for len(plane) > 0 {
		n := len(plane)
		if n > len(block) {
			n = len(block)
		}
		for i := 0; i < n; i++ {
			block[i] = ^plane[i]
		}
		if err := d.conn.SendData(block[:n]); err != nil {
			return err
		}
		plane = plane[n:]
	}
	return nil
}

func (d *IL0376FMinimal) writePlanes() error {
	if err := d.conn.SendCommand(il0376fCmdDTM1, nil); err != nil {
		return err
	}
	if d.ddx == 1 {
		if err := d.conn.SendData(d.bw); err != nil {
			return err
		}
	} else if err := d.sendInverted(d.bw); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0376fCmdDTM2, nil); err != nil {
		return err
	}
	if d.red == nil {
		return d.sendZeros(d.redSize)
	}
	return d.conn.SendData(d.red)
}

func (d *IL0376FMinimal) powerCycleRefresh() error {
	if err := d.powerOn(); err != nil {
		return err
	}
	if err := d.conn.SendCommand(il0376fCmdDRF, nil); err != nil {
		return err
	}
	if err := d.waitReady(); err != nil {
		return err
	}
	return d.powerOff()
}

func (d *IL0376FMinimal) powerOn() error {
	if err := d.conn.SendCommand(il0376fCmdPON, nil); err != nil {
		return err
	}
	d.powered = true
	return d.waitReady()
}

func (d *IL0376FMinimal) powerOff() error {
	if err := d.conn.SendCommand(il0376fCmdPOF, nil); err != nil {
		return err
	}
	d.powered = false
	return d.waitReady()
}

// IL0376FFull extends IL0376FMinimal with drawing helpers, pixel mode / scan
// direction, power, VCOM, frame rate, soft start, CDI, temperature-sensor
// source, waveform replacement and the read commands (status, temperature,
// revision, VCOM, low power). The chip has no partial window, deep sleep, auto
// sequence or OTP.
//
// Register layouts follow the IL0376F datasheet; see specs/display/il0376f.md. The Read*
// methods need a half-duplex wire mode; with a simplex connection they
// return connection.ErrReadUnavailable.
type IL0376FFull struct {
	*IL0376FMinimal
}

// NewIL0376FFull is NewIL0376FMinimal returning the full interface.
func NewIL0376FFull(conn connection.DisplayConn, waveform []byte, width, height int, busyTimeout time.Duration) (*IL0376FFull, error) {
	m, err := NewIL0376FMinimal(conn, waveform, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &IL0376FFull{IL0376FMinimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (IL0376FBlack when out of range).
func (d *IL0376FFull) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return IL0376FBlack
	}
	if d.red != nil && d.red[y*d.redRowBytes+(x>>3)]&(0x80>>uint(x&7)) != 0 {
		return IL0376FRed
	}
	return d.bw[y*d.bwRowBytes+(x>>2)] >> uint(6-2*(x&3)) & 3
}

func il0376fAbs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *IL0376FFull) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := il0376fAbs(x1 - x0)
	dy := -il0376fAbs(y1 - y0)
	sx, sy := 1, 1
	if x0 >= x1 {
		sx = -1
	}
	if y0 >= y1 {
		sy = -1
	}
	err := dx + dy
	for {
		d.SetPixel(x0, y0, color)
		if x0 == x1 && y0 == y1 {
			break
		}
		e2 := 2 * err
		if e2 >= dy {
			err += dy
			x0 += sx
		}
		if e2 <= dx {
			err += dx
			y0 += sy
		}
	}
}

// DrawRect draws a rectangle outline, or a filled rectangle when fill is true.
func (d *IL0376FFull) DrawRect(x, y, w, h int, color uint8, fill bool) {
	if w <= 0 || h <= 0 {
		return
	}
	if fill {
		for j := 0; j < h; j++ {
			for i := 0; i < w; i++ {
				d.SetPixel(x+i, y+j, color)
			}
		}
		return
	}
	d.DrawLine(x, y, x+w-1, y, color)
	d.DrawLine(x, y+h-1, x+w-1, y+h-1, color)
	d.DrawLine(x, y, x, y+h-1, color)
	d.DrawLine(x+w-1, y, x+w-1, y+h-1, color)
}

// Blit copies a 1-bit-per-pixel bitmap (row-major, MSB-first, rows padded to
// whole bytes) into the framebuffer. Set bits are drawn in color, clear bits
// leave the framebuffer unchanged.
func (d *IL0376FFull) Blit(x, y int, data []byte, w, h int, color uint8) {
	if w <= 0 || h <= 0 {
		return
	}
	rowBytes := (w + 7) / 8
	for j := 0; j < h; j++ {
		for i := 0; i < w; i++ {
			if data[j*rowBytes+(i>>3)]&(0x80>>uint(i&7)) != 0 {
				d.SetPixel(x+i, y+j, color)
			}
		}
	}
}

// Wake performs a hardware reset and re-initialises the controller (LUTs
// rewritten). The framebuffers are kept.
func (d *IL0376FFull) Wake() error { return d.wake() }

// WaitBusy waits for BUSY_N to go high; the bool is false on timeout.
func (d *IL0376FFull) WaitBusy(timeout time.Duration) (bool, error) {
	return d.conn.WaitBusy(false, timeout)
}

func (d *IL0376FFull) writePSR() error {
	return d.conn.SendCommand(il0376fCmdPSR, []byte{d.psr})
}

// SetMode selects the pixel mode (PSR.KWR): IL0376FModeKW (default, KWR = 1,
// LUT1 only) or IL0376FModeKWR (KWR = 0, LUT1 + LUT2; makes IL0376FRed
// available and allocates the red plane). The framebuffer is kept.
func (d *IL0376FFull) SetMode(mode uint8) error {
	if mode == IL0376FModeKWR {
		if d.red == nil {
			d.red = make([]byte, d.redSize)
		}
		d.mode = IL0376FModeKWR
		d.psr &^= 0x10
	} else {
		d.mode = IL0376FModeKW
		d.psr |= 0x10
	}
	return d.writePSR()
}

// SetWaveform replaces the eight LUTs (0x20..0x27) and writes them now. It
// returns ErrIL0376FInvalidWaveform when waveform is not 120 bytes.
func (d *IL0376FFull) SetWaveform(waveform []byte) error {
	if len(waveform) != IL0376FWaveformSize {
		return ErrIL0376FInvalidWaveform
	}
	d.waveform = append(d.waveform[:0], waveform...)
	return d.writeLUTs()
}

// SetFlip mirrors the picture: horizontal clears SHL, vertical clears UD
// (framebuffer unchanged).
func (d *IL0376FFull) SetFlip(horizontal, vertical bool) error {
	if horizontal {
		d.psr &^= 0x04
	} else {
		d.psr |= 0x04
	}
	if vertical {
		d.psr &^= 0x08
	} else {
		d.psr |= 0x08
	}
	return d.writePSR()
}

// SetPower writes the power setting (PWR, internal DC-DC); the value is kept
// across Wake.
//
// Advanced: the values must match the panel vendor's; a wrong set can drive
// the panel outside its rating. rvshls is the source supply selection 0..3 (0 =
// +2.4..8 V / -2.4..-8 V, 1 = +2.4..8 V / -15 V, 2 = +15 V / -2.4..-8 V, 3 =
// +15 V / -15 V), vgh the gate high level 17..20 V (VGL = -(VGH - 0.7)),
// vdps/vdns the red-LUT source levels 2.4..8.0 V / -2.4..-8.0 V in 0.2 V steps.
func (d *IL0376FFull) SetPower(rvshls uint8, vgh, vdps, vdns float64) error {
	lv := int(20.0 - vgh + 0.5)
	if lv < 0 {
		lv = 0
	}
	if lv > 3 {
		lv = 3
	}
	d.pwr = [4]byte{
		(rvshls&3)<<2 | 0x03,
		byte(lv),
		il0376fCode(vdps, 2.4, 0.2, 0x1C),
		il0376fCode(-vdns, 2.4, 0.2, 0x1C),
	}
	return d.conn.SendCommand(il0376fCmdPWR, d.pwr[:])
}

// SetVcomDc writes VCOM_DC (VDCS): 0 .. -6.3 V in 0.1 V steps.
func (d *IL0376FFull) SetVcomDc(volts float64) error {
	return d.conn.SendCommand(il0376fCmdVDCS, []byte{il0376fCode(-volts, 0, 0.1, 0x3F)})
}

// SetFrameRate writes the PLL setting: the nearest rate of the datasheet's M/N
// table, 3..137 Hz.
func (d *IL0376FFull) SetFrameRate(hz int) error {
	bm, bn, best := 5, 2, 1<<30
	for m := 1; m <= 7; m++ {
		for n := 1; n <= 7; n++ {
			if diff := il0376fAbs(il0376fPLLRates[m-1][n-1] - hz); diff < best {
				best, bm, bn = diff, m, n
			}
		}
	}
	return d.conn.SendCommand(il0376fCmdPLL, []byte{byte(bm<<3 | bn)})
}

// SetSoftStart writes the booster soft start (BTST): phase A, B, C bytes.
func (d *IL0376FFull) SetSoftStart(a, b, c uint8) error {
	return d.conn.SendCommand(il0376fCmdBTST, []byte{a, b, c})
}

// SetInterval writes the VCOM and data interval (CDI); the value is kept
// across Wake: cdi 0..15 (7 = 10 hsync, the power-on value), borderFloating
// floats the border (SD_BDHZ), ddx the data polarity: 1 (default, 00 = black,
// 11 = white) or 0 (reversed; the driver then inverts its black/white stream).
func (d *IL0376FFull) SetInterval(cdi uint8, borderFloating bool, ddx uint8) error {
	if ddx != 0 {
		d.ddx = 1
	} else {
		d.ddx = 0
	}
	v := d.ddx<<4 | cdi&0x0F
	if borderFloating {
		v |= 0x20
	}
	d.cdi = v
	return d.conn.SendCommand(il0376fCmdCDI, []byte{d.cdi})
}

// SetTemperatureSensor writes TSE; the value is kept across Wake. true selects
// the external LM75 (0x80, the initialisation default), false the internal
// sensor. The chip has no OTP waveform, so the sensor is not needed for updates.
func (d *IL0376FFull) SetTemperatureSensor(external bool) error {
	if external {
		d.tse = 0x80
	} else {
		d.tse = 0x00
	}
	return d.conn.SendCommand(il0376fCmdTSE, []byte{d.tse})
}

// SendCommand sends a raw command and parameters (escape hatch).
func (d *IL0376FFull) SendCommand(command uint8, data []byte) error {
	return d.conn.SendCommand(command, data)
}

func (d *IL0376FFull) read(cmd uint8, n int) ([]byte, error) {
	if err := d.conn.SendCommand(cmd, nil); err != nil {
		return nil, err
	}
	return d.conn.ReadData(n)
}

// ReadStatus reads FLG: bit 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF,
// 0 BUSY_N.
func (d *IL0376FFull) ReadStatus() (uint8, error) {
	b, err := d.read(il0376fCmdFLG, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadTemperature reads the temperature sensor (TSC); the driver powers on
// around the read when the DC-DC is off. With the external sensor selected (the
// initialisation default) the value is the LM75 reading D[10:0] / 8 in whole
// degrees Celsius (floor); with the internal sensor it is the raw TS[3:0] code
// (the datasheet layout is unclear).
func (d *IL0376FFull) ReadTemperature() (int, error) {
	wasOn := d.powered
	if !wasOn {
		if err := d.powerOn(); err != nil {
			return 0, err
		}
	}
	b, err := d.read(il0376fCmdTSC, 2)
	if !wasOn {
		if perr := d.powerOff(); perr != nil && err == nil {
			err = perr
		}
	}
	if err != nil {
		return 0, err
	}
	if d.tse&0x80 != 0 {
		v := (int(b[0])<<8 | int(b[1])) >> 5
		if v > 1023 {
			v -= 2048
		}
		return v >> 3, nil // arithmetic shift floors
	}
	return int(b[0] & 0x0F), nil
}

// ReadRevision reads REV (one byte).
func (d *IL0376FFull) ReadRevision() (uint8, error) {
	b, err := d.read(il0376fCmdREV, 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// ReadVcom reads the measured VCOM (VV) in volts: -0.1 V x VV[5:0].
func (d *IL0376FFull) ReadVcom() (float64, error) {
	b, err := d.read(il0376fCmdVV, 1)
	if err != nil {
		return 0, err
	}
	return -0.1 * float64(b[0]&0x3F), nil
}

// ReadLowPower reads low-power detection (LPD); true when the supply is low
// (VDD < 2.5 V).
func (d *IL0376FFull) ReadLowPower() (bool, error) {
	b, err := d.read(il0376fCmdLPD, 1)
	if err != nil {
		return false, err
	}
	return b[0]&1 == 0, nil
}
