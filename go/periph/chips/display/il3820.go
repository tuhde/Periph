package display

import (
	"errors"
	"fmt"
	"math/bits"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// IL3820 colours.
const (
	IL3820Black uint8 = 0
	IL3820White uint8 = 1
)

// IL3820 maximum panel size.
const (
	IL3820MaxWidth  = 240
	IL3820MaxHeight = 320
)

const (
	il3820CmdDriverOutput  uint8 = 0x01
	il3820CmdGateVoltage   uint8 = 0x03
	il3820CmdSourceVoltage uint8 = 0x04
	il3820CmdNonOverlap    uint8 = 0x0B
	il3820CmdSoftStart     uint8 = 0x0C
	il3820CmdGateStart     uint8 = 0x0F
	il3820CmdDeepSleep     uint8 = 0x10
	il3820CmdDataEntry     uint8 = 0x11
	il3820CmdWriteTemp     uint8 = 0x1A
	il3820CmdLoadTemp      uint8 = 0x1D
	il3820CmdActivate      uint8 = 0x20
	il3820CmdUpdateCtrl1   uint8 = 0x21
	il3820CmdUpdateCtrl2   uint8 = 0x22
	il3820CmdRAM           uint8 = 0x24
	il3820CmdVcom          uint8 = 0x2C
	il3820CmdLUT           uint8 = 0x32
	il3820CmdDummyLine     uint8 = 0x3A
	il3820CmdGateWidth     uint8 = 0x3B
	il3820CmdBorder        uint8 = 0x3C
	il3820CmdRAMX          uint8 = 0x44
	il3820CmdRAMY          uint8 = 0x45
	il3820CmdCounterX      uint8 = 0x4E
	il3820CmdCounterY      uint8 = 0x4F
)

// IL3820 errors.
var (
	// ErrIL3820BusyTimeout is returned when BUSY does not go low within the timeout.
	ErrIL3820BusyTimeout = errors.New("il3820: BUSY did not go low within the timeout")
	// ErrIL3820InvalidWindow is returned by ShowRegion for an empty or off-panel window.
	ErrIL3820InvalidWindow = errors.New("il3820: window is empty or outside the panel")
	// ErrIL3820InvalidLUT is returned by WriteLUT for a table that is not 30 bytes.
	ErrIL3820InvalidLUT = errors.New("il3820: lut must be 30 bytes")
)

// IL3820Minimal drives an IL3820 black/white e-paper controller (up to
// 240 x 320 pixels).
//
// The driver keeps the picture in a framebuffer and sends it on Show(), which
// writes the RAM, loads the OTP waveform for 25 °C (the chip has no temperature
// sensor of its own) and runs a full display update. Show blocks until BUSY is
// low again (several seconds). If the module's OTP holds no usable waveform, use
// IL3820Full.WriteLUT with the vendor waveform.
//
// The connection is a connection.DisplayConn, which owns CS#, D/C#, RES# and
// BUSY (see specs/transport_display.md). RES# and BUSY must be wired; BUSY is
// active high and the SPI clock must not exceed 4 MHz. Give the connection a
// reset pulse of at least 10 ms with SetResetTiming. Every command is sent with
// SendCommandHoldCS.
type IL3820Minimal struct {
	conn     connection.DisplayConn
	width    int
	height   int
	rowBytes int
	size     int
	timeout  time.Duration
	fb       []byte
	userLUT  []byte // user waveform (30 bytes), nil = OTP waveform
	external bool
	// initialDisplay selects the initial display stage of the update.
	initialDisplay bool
	updateCtrl1    int // -1 = never written
	temp           float64
	gateStart      int
	flipH          bool
	flipV          bool
	gateScan       uint8
	asleep         bool
}

// NewIL3820Minimal runs the initialisation sequence and leaves the panel
// picture unchanged until Show().
//
// width is in 1..240 (the row stride is ceil(width / 8)), height in 16..320;
// busyTimeout limits every BUSY wait (<= 0 waits forever,
// 30 s is a good default).
func NewIL3820Minimal(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL3820Minimal, error) {
	if width < 1 || width > IL3820MaxWidth {
		return nil, fmt.Errorf("il3820: width %d must be in 1..%d", width, IL3820MaxWidth)
	}
	if height < 16 || height > IL3820MaxHeight {
		return nil, fmt.Errorf("il3820: height %d must be in 16..%d", height, IL3820MaxHeight)
	}
	d := &IL3820Minimal{
		conn:     conn,
		width:    width,
		height:   height,
		rowBytes: (width + 7) / 8,
		size:     (width + 7) / 8 * height,
		timeout:  busyTimeout,
		temp:     25.0,

		initialDisplay: true,
		updateCtrl1:    -1,
	}
	d.fb = make([]byte, d.size)
	for i := range d.fb {
		d.fb[i] = 0xFF
	}
	if err := d.initSequence(); err != nil {
		return nil, err
	}
	return d, nil
}

// Width returns the panel width in pixels.
func (d *IL3820Minimal) Width() int { return d.width }

// Height returns the panel height in pixels.
func (d *IL3820Minimal) Height() int { return d.height }

// Clear fills the framebuffer with one colour (IL3820White or IL3820Black).
// The panel is unchanged until Show().
func (d *IL3820Minimal) Clear(color uint8) {
	fill := byte(0x00)
	if color == IL3820White {
		fill = 0xFF
	}
	for i := range d.fb {
		d.fb[i] = fill
	}
}

// SetPixel sets one framebuffer pixel; out-of-range coordinates are ignored.
func (d *IL3820Minimal) SetPixel(x, y int, color uint8) {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if color == IL3820White {
		d.fb[index] |= mask
	} else {
		d.fb[index] &^= mask
	}
}

// Show writes the framebuffer to the controller RAM and runs a full display
// update. A sleeping controller is woken (hardware reset + initialisation)
// first. It returns ErrIL3820BusyTimeout when a BUSY wait times out.
func (d *IL3820Minimal) Show() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	if err := d.writeWindow(0, d.rowBytes-1, 0, d.height-1); err != nil {
		return err
	}
	return d.update()
}

// Sleep enters deep sleep (the RAM is not retained). Only a hardware reset
// restores communication; Show() and Wake() do that. The panel keeps its image.
func (d *IL3820Minimal) Sleep() error { return d.deepSleep() }

func (d *IL3820Minimal) command(cmd uint8, data ...byte) error {
	return d.conn.SendCommandHoldCS(cmd, data)
}

func (d *IL3820Minimal) waitReady(timeout time.Duration) error {
	ok, err := d.conn.WaitBusy(true, timeout)
	if err != nil {
		return err
	}
	if !ok {
		return ErrIL3820BusyTimeout
	}
	return nil
}

// il3820Run runs the steps in order and stops at the first error.
func il3820Run(steps ...func() error) error {
	for _, step := range steps {
		if err := step(); err != nil {
			return err
		}
	}
	return nil
}

func (d *IL3820Minimal) initSequence() error {
	d.conn.Delay(10 * time.Millisecond)
	wait := func() error { return d.waitReady(d.timeout) }
	return il3820Run(
		d.conn.Reset,
		wait,
		d.writeDriverOutput,
		func() error { return d.command(il3820CmdGateVoltage, 0xEA) },
		func() error { return d.command(il3820CmdSourceVoltage, 0x0A) },
		func() error { return d.command(il3820CmdDummyLine, 0x02) },
		func() error { return d.command(il3820CmdGateWidth, 0x08) },
		func() error { return d.command(il3820CmdBorder, 0x33) },
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.setCounters(0, 0) },
		func() error {
			if d.updateCtrl1 >= 0 {
				return d.command(il3820CmdUpdateCtrl1, byte(d.updateCtrl1))
			}
			return nil
		},
		func() error {
			if d.userLUT != nil {
				return d.command(il3820CmdLUT, d.userLUT...)
			}
			return nil
		},
	)
}

func (d *IL3820Minimal) wake() error {
	d.asleep = false
	return d.initSequence() // a user waveform is sent again: the registers do not survive the reset
}

func (d *IL3820Minimal) deepSleep() error {
	// BUSY stays high until the next hardware reset, so there is no wait here
	if err := d.command(il3820CmdDeepSleep, 0x01); err != nil {
		return err
	}
	d.asleep = true
	return nil
}

func (d *IL3820Minimal) writeDriverOutput() error {
	last := d.height - 1
	if err := d.command(il3820CmdDriverOutput, byte(last), byte(last>>8), d.gateScan); err != nil {
		return err
	}
	if d.gateStart != 0 {
		return d.command(il3820CmdGateStart, byte(d.gateStart), byte(d.gateStart>>8))
	}
	return nil
}

func (d *IL3820Minimal) writeDataEntry() error {
	// AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
	mode := byte(0x03)
	if d.flipH {
		mode &^= 0x01
	}
	if d.flipV {
		mode &^= 0x02
	}
	return d.command(il3820CmdDataEntry, mode)
}

func (d *IL3820Minimal) ramX(columnByte int) byte {
	if d.flipH {
		return byte(d.rowBytes - 1 - columnByte)
	}
	return byte(columnByte)
}

func (d *IL3820Minimal) ramY(row int) int {
	if d.flipV {
		return d.height - 1 - row
	}
	return row
}

func (d *IL3820Minimal) setWindow(bx0, bx1, y0, y1 int) error {
	if err := d.command(il3820CmdRAMX, d.ramX(bx0), d.ramX(bx1)); err != nil {
		return err
	}
	ys, ye := d.ramY(y0), d.ramY(y1)
	return d.command(il3820CmdRAMY, byte(ys), byte(ys>>8), byte(ye), byte(ye>>8))
}

func (d *IL3820Minimal) setCounters(columnByte, row int) error {
	if err := d.command(il3820CmdCounterX, d.ramX(columnByte)); err != nil {
		return err
	}
	y := d.ramY(row)
	return d.command(il3820CmdCounterY, byte(y), byte(y>>8))
}

// windowBytes returns the window's bytes of the framebuffer; the full unmirrored
// frame is passed through without a copy.
func (d *IL3820Minimal) windowBytes(bx0, bx1, y0, y1 int) []byte {
	count := bx1 - bx0 + 1
	if count == d.rowBytes && !d.flipH {
		return d.fb[y0*d.rowBytes : (y1+1)*d.rowBytes]
	}
	out := make([]byte, count*(y1-y0+1))
	for row := y0; row <= y1; row++ {
		start := row*d.rowBytes + bx0
		copy(out[(row-y0)*count:], d.fb[start:start+count])
	}
	if d.flipH {
		// X decrement mirrors the byte order only; the 8 pixels of a byte are
		// mirrored here
		for i, b := range out {
			out[i] = bits.Reverse8(b)
		}
	}
	return out
}

func (d *IL3820Minimal) writeWindow(bx0, bx1, y0, y1 int) error {
	if err := d.setCounters(bx0, y0); err != nil {
		return err
	}
	return d.conn.SendCommandHoldCS(il3820CmdRAM, d.windowBytes(bx0, bx1, y0, y1))
}

func (d *IL3820Minimal) run(stages byte) error {
	if err := d.command(il3820CmdUpdateCtrl2, stages); err != nil {
		return err
	}
	if err := d.command(il3820CmdActivate); err != nil {
		return err
	}
	return d.waitReady(d.timeout)
}

func (d *IL3820Minimal) update() error {
	if d.userLUT == nil {
		// 0xFF: clock, charge pump, load temperature, load LUT, initial display, pattern
		// display, charge pump off, clock off; 0xF7 skips the initial display
		if d.external {
			if err := d.command(il3820CmdLoadTemp); err != nil {
				return err
			}
			if err := d.waitReady(d.timeout); err != nil {
				return err
			}
		} else {
			value := (int(d.temp*16+2048.5) - 2048) & 0xFFF
			if err := d.command(il3820CmdWriteTemp, byte(value>>4), byte((value&0x0F)<<4)); err != nil {
				return err
			}
		}
		stages := byte(0xFF)
		if !d.initialDisplay {
			stages = 0xF7
		}
		if err := d.run(stages); err != nil {
			return err
		}
	} else {
		pattern := byte(0x0C)
		if !d.initialDisplay {
			pattern = 0x04
		}
		if err := il3820Run(
			func() error { return d.run(0xC0) },
			func() error { return d.run(pattern) },
			func() error { return d.run(0x03) },
		); err != nil {
			return err
		}
	}
	// history buffer sync (assumed, see the spec): write the frame a second time
	return d.writeWindow(0, d.rowBytes-1, 0, d.height-1)
}

// IL3820Full extends IL3820Minimal with drawing helpers, RAM-window updates,
// temperature (host value or external I2C sensor), the initial display stage,
// mirroring and gate scan order, gate/source/VCOM voltages, frame timing,
// non-overlap, border, soft start, a user waveform and a raw command.
type IL3820Full struct {
	*IL3820Minimal
}

// NewIL3820Full creates the full driver; see NewIL3820Minimal.
func NewIL3820Full(conn connection.DisplayConn, width, height int, busyTimeout time.Duration) (*IL3820Full, error) {
	m, err := NewIL3820Minimal(conn, width, height, busyTimeout)
	if err != nil {
		return nil, err
	}
	return &IL3820Full{IL3820Minimal: m}, nil
}

// GetPixel returns the colour of one framebuffer pixel (IL3820Black when out of range).
func (d *IL3820Full) GetPixel(x, y int) uint8 {
	if x < 0 || y < 0 || x >= d.width || y >= d.height {
		return IL3820Black
	}
	index := y*d.rowBytes + (x >> 3)
	mask := byte(0x80 >> uint(x&7))
	if d.fb[index]&mask != 0 {
		return IL3820White
	}
	return IL3820Black
}

func il3820Abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

// DrawLine draws a Bresenham line into the framebuffer.
func (d *IL3820Full) DrawLine(x0, y0, x1, y1 int, color uint8) {
	dx := il3820Abs(x1 - x0)
	dy := -il3820Abs(y1 - y0)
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
func (d *IL3820Full) DrawRect(x, y, w, h int, color uint8, fill bool) {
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
func (d *IL3820Full) Blit(x, y int, data []byte, w, h int, color uint8) {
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

// ShowRegion writes only the RAM window covering a region, then runs a full
// update. x and w are widened to whole 8-pixel columns and the region is clipped
// to the panel. It saves SPI time, not refresh time; call Show() once first.
func (d *IL3820Full) ShowRegion(x, y, w, h int) error {
	if w <= 0 || h <= 0 {
		return ErrIL3820InvalidWindow
	}
	if x < 0 {
		w += x
		x = 0
	}
	if y < 0 {
		h += y
		y = 0
	}
	if x >= d.width || y >= d.height || w <= 0 || h <= 0 {
		return ErrIL3820InvalidWindow
	}
	bx0 := x >> 3
	bx1 := min(x+w-1, d.width-1) >> 3
	y1 := min(y+h-1, d.height-1)
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return il3820Run(
		func() error { return d.setWindow(bx0, bx1, y, y1) },
		func() error { return d.writeWindow(bx0, bx1, y, y1) },
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		d.update,
	)
}

// Refresh runs the display update again from the current RAM. The RAM is not
// rewritten for the update itself (the history buffer is synchronised
// afterwards, as in Show()). After Sleep() the RAM content is undefined: use
// Show().
func (d *IL3820Full) Refresh() error {
	if d.asleep {
		if err := d.wake(); err != nil {
			return err
		}
	}
	return d.update()
}

// SetTemperature sets the temperature that selects the OTP waveform,
// -128.0..127.9375 °C (clamped, default 25.0). The chip has no temperature
// sensor: the value is written to the temperature register (0x1A) before every
// OTP-waveform update. Nothing is sent now.
func (d *IL3820Full) SetTemperature(celsius float64) {
	d.temp = il3820Clamp(celsius, -128, 127.9375)
}

// UseExternalSensor loads the temperature from an I2C sensor on TSCL/TSDA
// (command 0x1D) instead of writing the temperature register.
func (d *IL3820Full) UseExternalSensor(enabled bool) { d.external = enabled }

// SetInitialDisplay includes (default) or skips the initial display stage of
// the update. The stage drives every pixel to a fixed grey state first (a
// full-screen flash on most panels). Skipping it gives a faster, differential
// update and needs a correct history buffer (never after deep sleep or a power
// cycle).
func (d *IL3820Full) SetInitialDisplay(enabled bool) { d.initialDisplay = enabled }

// SetInitialUpdate writes display update control 1 (0x21): the initial update
// option (0..3; 1 = GS0 -> GS1 is the power-on value) and the OLD-RAM bypass
// with its constant (0 or 1).
func (d *IL3820Full) SetInitialUpdate(option int, bypass bool, bypassValue int) error {
	v := option & 0x03
	if bypass {
		v |= 0x80
	}
	if bypassValue&1 != 0 {
		v |= 0x10
	}
	d.updateCtrl1 = v
	return d.command(il3820CmdUpdateCtrl1, byte(v))
}

// Wake performs a hardware reset and initialisation (exit from deep sleep).
// The framebuffer, temperature, flip, gate scan, initial update control and a
// user waveform are kept (the waveform is sent again). The RAM is undefined
// afterwards: the next Show() rewrites it.
func (d *IL3820Full) Wake() error { return d.wake() }

// WaitBusy waits for BUSY to go low (timeout <= 0 waits forever) and returns
// ErrIL3820BusyTimeout when it stays high.
func (d *IL3820Full) WaitBusy(timeout time.Duration) error { return d.waitReady(timeout) }

// SetFlip mirrors the picture from the next Show() on; the framebuffer is unchanged.
func (d *IL3820Full) SetFlip(horizontal, vertical bool) error {
	d.flipH, d.flipV = horizontal, vertical
	return il3820Run(
		d.writeDataEntry,
		func() error { return d.setWindow(0, d.rowBytes-1, 0, d.height-1) },
		func() error { return d.setCounters(0, 0) },
	)
}

// SetGateScan sets the gate scan order (driver output control B[2:0]): gd first
// output gate line, sm interlaced order, tb scan from the last gate line; start
// is the first scanned gate line (0x0F).
func (d *IL3820Full) SetGateScan(gd, sm, tb bool, start int) error {
	d.gateScan = 0
	if gd {
		d.gateScan |= 0x04
	}
	if sm {
		d.gateScan |= 0x02
	}
	if tb {
		d.gateScan |= 0x01
	}
	d.gateStart = max(0, min(start, d.height-1))
	if err := d.writeDriverOutput(); err != nil {
		return err
	}
	if d.gateStart == 0 {
		return d.command(il3820CmdGateStart, 0, 0)
	}
	return nil
}

func il3820Clamp(v, lo, hi float64) float64 { return max(lo, min(hi, v)) }

// il3820Steps rounds a non-negative step count half up.
func il3820Steps(v float64) byte { return byte(v + 0.5) }

func il3820VSHCode(volts float64) byte {
	v := il3820Clamp(volts, 2.4, 18.0)
	if v < 8.9 {
		return 0x8E + il3820Steps((min(v, 8.8)-2.4)/0.1)
	}
	return 0x23 + il3820Steps((max(v, 9.0)-9.0)/0.2)
}

// SetGateVoltage sets VGH (15.0..22.0 V) and VGL (-15.0..-20.0 V) in 0.5 V
// steps (command 0x03, clamped).
func (d *IL3820Full) SetGateVoltage(vgh, vgl float64) error {
	code := il3820Steps((il3820Clamp(vgh, 15, 22)-15)/0.5)<<4 | il3820Steps((-il3820Clamp(vgl, -20, -15)-15)/0.5)
	return d.command(il3820CmdGateVoltage, code)
}

// SetSourceVoltage sets VSH = -VSL, 10.0..17.0 V in 0.5 V steps (command 0x04, clamped).
func (d *IL3820Full) SetSourceVoltage(volts float64) error {
	return d.command(il3820CmdSourceVoltage, il3820Steps((il3820Clamp(volts, 10, 17)-10)/0.5))
}

// SetVcom writes the VCOM register (0x2C) raw; the datasheet gives no code table.
func (d *IL3820Full) SetVcom(code uint8) error { return d.command(il3820CmdVcom, code) }

// SetFrameTiming sets the frame rate: the dummy line period (0x3A, 0..127,
// default 2) and the gate line width (0x3B, 0..15, default 8 = 62 µs).
func (d *IL3820Full) SetFrameTiming(dummyLines, gateWidth uint8) error {
	if err := d.command(il3820CmdDummyLine, dummyLines&0x7F); err != nil {
		return err
	}
	return d.command(il3820CmdGateWidth, gateWidth&0x0F)
}

// SetNonOverlap sets the gate/source non-overlap period (0x0B): even 4..28
// oscillator clocks (clamped, default 10).
func (d *IL3820Full) SetNonOverlap(clocks int) error {
	return d.command(il3820CmdNonOverlap, byte(max(4, min(28, clocks))/2))
}

// SetBorder writes the border waveform control (0x3C; 0x33 after initialisation).
func (d *IL3820Full) SetBorder(value uint8) error { return d.command(il3820CmdBorder, value) }

// SetSoftStart writes the booster soft start settings (0x0C): phase 1, 2 and 3
// (bit 7 = 1 in each).
func (d *IL3820Full) SetSoftStart(a, b, c uint8) error {
	return d.command(il3820CmdSoftStart, a, b, c)
}

// WriteLUT loads a user waveform of 30 bytes (waveform setting bytes 0..29,
// command 0x32): 20 voltage-select bytes followed by 10 phase-length bytes.
// Subsequent updates skip the temperature and LUT load stages and run the clock /
// charge-pump / display sequence only; UseOTPWaveform() returns to the OTP
// waveform. The waveform is sent again after Wake().
func (d *IL3820Full) WriteLUT(lut []byte) error {
	if len(lut) != 30 {
		return ErrIL3820InvalidLUT
	}
	d.userLUT = append([]byte(nil), lut...)
	return d.command(il3820CmdLUT, d.userLUT...)
}

// UseOTPWaveform returns to the OTP waveform selected by the temperature.
func (d *IL3820Full) UseOTPWaveform() { d.userLUT = nil }

// SendCommand sends a raw command and parameters (escape hatch); no BUSY wait.
func (d *IL3820Full) SendCommand(command uint8, data []byte) error {
	return d.command(command, data...)
}
