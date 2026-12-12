// DisplayConnection: SPI + D/C# + optional RES# + optional BUSY for display
// controllers (OLED: SH1106; e-paper: UC8276C, SSD1683). No build tag — the
// platform-specific constructors live in display_linux.go and
// display_tinygo.go. See specs/transport_display.md.
package connection

import (
	"errors"
	"time"
)

// WireMode selects how the controller's data pin is wired to the host.
type WireMode int

const (
	// WireModeSimplex: MOSI -> DIN, write only; ReadData returns an error.
	WireModeSimplex WireMode = iota
	// WireModeHalfDuplexHW: DIN/DOUT shared with MOSI, read through the SPI
	// peripheral's hardware 3-wire mode. Not available on Go targets.
	WireModeHalfDuplexHW
	// WireModeHalfDuplexPin: MOSI -- resistor -- MISO joined at DIN/DOUT,
	// read through a full-duplex (hardware or software) SPI master.
	WireModeHalfDuplexPin
)

var (
	// ErrNoMISO is returned when a read is requested from a SoftSPI that has no MISO pin.
	ErrNoMISO = errors.New("display: software SPI has no MISO pin")
	// ErrReadUnavailable is returned by ReadData in WireModeSimplex.
	ErrReadUnavailable = errors.New("display: ReadData is not available in simplex wire mode")
	// ErrHalfDuplexHWUnsupported is returned when WireModeHalfDuplexHW is
	// requested on a Go target (neither spidev nor machine.SPI exposes 3-wire mode).
	ErrHalfDuplexHWUnsupported = errors.New("display: hardware half-duplex is not supported on this platform; use WireModeHalfDuplexPin")
	// ErrWriteWindowOpen is returned by BeginWrite inside a write window.
	ErrWriteWindowOpen = errors.New("display: BeginWrite does not nest")
	// ErrOddPixelLength is returned by SendPixels for an odd number of bytes.
	ErrOddPixelLength = errors.New("display: pixel data must have an even length")
)

// DisplayConn is the interface chip drivers accept: the real
// DisplayConnection and DisplayConnectionMock both implement it. Chip
// drivers never touch D/C, RES, BUSY or CS themselves.
type DisplayConn interface {
	// Reset pulses RES# low then waits for the controller; it does not wait for BUSY.
	Reset() error
	// Delay blocks for d (for chips without a BUSY pin, e.g. a power-up wait).
	Delay(d time.Duration)
	// DelayMicros blocks for at least us microseconds (for chips that need a gap
	// between bytes, e.g. the ST7036's 30 us). Where the host cannot sleep that
	// precisely the wait is longer, which is harmless.
	DelayMicros(us int)
	// BusyLevel returns the raw BUSY level (false when no BUSY pin is wired).
	BusyLevel() (bool, error)
	// WaitBusy polls BUSY until it is no longer active. busyActiveHigh is the
	// controller's polarity (chip-level knowledge). A timeout <= 0 waits
	// forever. It returns true when the controller became ready (or no BUSY
	// pin exists) and false on timeout.
	WaitBusy(busyActiveHigh bool, timeout time.Duration) (bool, error)
	// SendCommand sends cmd with D/C# low, then data (if any) with D/C# high,
	// as separate SPI transfers.
	SendCommand(cmd byte, data []byte) error
	// SendCommandHoldCS is SendCommand with CS# kept asserted across the
	// command byte and its data. Where the SPI driver frames CS# itself the
	// request degrades to SendCommand.
	SendCommandHoldCS(cmd byte, data []byte) error
	// SendData sends data with D/C# high as one SPI transfer, without copying
	// it. Inside a write window the bytes are appended to the block.
	SendData(data []byte) error
	// BeginWrite claims the bus, asserts CS# (where the connection drives it),
	// sends cmd and leaves D/C# high. Until EndWrite only SendData,
	// SendPixels, SendPixels16 and SendFill may be called.
	BeginWrite(cmd byte) error
	// EndWrite releases CS#. It is a no-op without a matching BeginWrite and
	// releases even while disabled.
	EndWrite() error
	// SendPixels sends RGB565 pixels given as big-endian bytes in the wire
	// format f; as PixelFormatRGB565 they pass through unchanged.
	SendPixels(data []byte, f PixelFormat) error
	// SendPixels16 sends RGB565 pixels given as 16-bit values.
	SendPixels16(data []uint16, f PixelFormat) error
	// SendFill sends one colour count times without a count-sized buffer.
	SendFill(color uint16, count int, f PixelFormat) error
	// SetBacklight drives the backlight (active high); a no-op without a pin.
	SetBacklight(on bool) error
	// ReadData reads n bytes (D/C# high), one CS window per byte; an error in
	// WireModeSimplex.
	ReadData(n int) ([]byte, error)
	Enable()
	Disable()
	IsEnabled() bool
	Close() error
}

// displaySPI is the transfer primitive underneath: *SPIConnection (hardware
// SPI, CS handled by the kernel / SPIConnection) and *softDisplaySPI
// (software SPI + a CS pin) both satisfy it. Each call is one CS window.
type displaySPI interface {
	Write(data []byte) error
	Read(n int) ([]byte, error)
}

// csHolder is implemented by transfer primitives that can keep CS asserted
// across several writes (software SPI, and SPIConnection with a CS pin).
type csHolder interface {
	Select() error
	Deselect() error
}

// maxDisplayTransfer is the largest write handed to a hardware SPI device in one
// call: just under the default Linux spidev message limit and a multiple of 6,
// so a split never cuts a pixel.
const maxDisplayTransfer = 4092

// softDisplaySPI frames SoftSPI transfers with an active-low CS pin.
type softDisplaySPI struct {
	spi  *SoftSPI
	cs   OutputPin
	held bool // Select() active: CS stays low across writes
}

// Select asserts CS until Deselect.
func (s *softDisplaySPI) Select() error {
	if err := s.cs.Set(false); err != nil {
		return err
	}
	s.held = true
	return nil
}

// Deselect releases CS asserted by Select.
func (s *softDisplaySPI) Deselect() error {
	s.held = false
	return s.cs.Set(true)
}

func (s *softDisplaySPI) Write(data []byte) error {
	if s.held {
		return s.spi.Write(data)
	}
	if err := s.cs.Set(false); err != nil {
		return err
	}
	werr := s.spi.Write(data)
	if err := s.cs.Set(true); err != nil && werr == nil {
		return err
	}
	return werr
}

func (s *softDisplaySPI) Read(n int) ([]byte, error) {
	if err := s.cs.Set(false); err != nil {
		return nil, err
	}
	out, rerr := s.spi.Read(n, 0x00)
	if err := s.cs.Set(true); err != nil && rerr == nil {
		return nil, err
	}
	return out, rerr
}

// DisplayConnection implements DisplayConn.
//
// By default every SendCommand/SendData transfer and every byte of ReadData is
// its own CS window; SendCommandHoldCS keeps one window over a command and its
// data where CS is a pin this package drives. Hardware SPI writes are split
// into messages of at most 4092 bytes. RES# and BUSY are optional (nil). The
// BUSY polarity is chip-level: WaitBusy takes it as an argument.
//
// For colour TFTs, BeginWrite / EndWrite bracket one memory write that
// SendData, SendPixels, SendPixels16 and SendFill append to; conversion and
// fill go through a 480-byte buffer inside the connection.
type DisplayConnection struct {
	connectionBase
	spi         displaySPI
	dc          OutputPin
	res         OutputPin // nil if not wired
	busy        InputPin  // nil if not wired
	wireMode    WireMode
	resetPulse  time.Duration
	resetSettle time.Duration
	closeFn     func() error
	backlight   OutputPin // nil if not wired
	writing     bool      // inside BeginWrite / EndWrite
	claimed     bool      // CS asserted for the write window
	scratch     [displayScratchSize]byte
}

func newDisplayConnection(spi displaySPI, dc, res OutputPin, busy InputPin, mode WireMode, closeFn func() error) (*DisplayConnection, error) {
	if dc == nil {
		return nil, errors.New("display: dc pin is required")
	}
	if mode == WireModeHalfDuplexHW {
		return nil, ErrHalfDuplexHWUnsupported
	}
	if mode != WireModeSimplex && mode != WireModeHalfDuplexPin {
		return nil, errors.New("display: unknown wire mode")
	}
	if err := dc.Set(false); err != nil {
		return nil, err
	}
	if res != nil {
		if err := res.Set(true); err != nil {
			return nil, err
		}
	}
	return &DisplayConnection{
		spi:         spi,
		dc:          dc,
		res:         res,
		busy:        busy,
		wireMode:    mode,
		resetPulse:  200 * time.Microsecond,
		resetSettle: 10 * time.Millisecond,
		closeFn:     closeFn,
	}, nil
}

// NewDisplayConnectionSoftSPI builds a connection that bit-bangs SCK/MOSI
// (and MISO for WireModeHalfDuplexPin) and drives cs (active low) itself.
// res and busy may be nil; miso may be nil in WireModeSimplex. Works on
// every Go target.
func NewDisplayConnectionSoftSPI(sck, mosi OutputPin, miso InputPin, cs, dc, res OutputPin, busy InputPin, mode WireMode) (*DisplayConnection, error) {
	if cs == nil {
		return nil, errors.New("display: software SPI needs a cs pin")
	}
	if mode == WireModeHalfDuplexPin && miso == nil {
		return nil, errors.New("display: WireModeHalfDuplexPin needs a miso pin")
	}
	spi, err := NewSoftSPI(sck, mosi, miso)
	if err != nil {
		return nil, err
	}
	if err := cs.Set(true); err != nil {
		return nil, err
	}
	return newDisplayConnection(&softDisplaySPI{spi: spi, cs: cs}, dc, res, busy, mode, nil)
}

// SetResetTiming overrides the RES# low pulse width and the settle time
// after release (defaults 200 µs and 10 ms).
func (c *DisplayConnection) SetResetTiming(pulse, settle time.Duration) {
	c.resetPulse = pulse
	c.resetSettle = settle
}

// Reset pulses RES# low then high and waits for the settle time. It does
// not wait for BUSY; the chip driver calls WaitBusy afterwards. No-op when
// disabled or RES# is not wired.
func (c *DisplayConnection) Reset() error {
	if !c.IsEnabled() || c.res == nil {
		return nil
	}
	if err := c.res.Set(false); err != nil {
		return err
	}
	time.Sleep(c.resetPulse)
	if err := c.res.Set(true); err != nil {
		return err
	}
	time.Sleep(c.resetSettle)
	return nil
}

// Delay blocks for d.
func (c *DisplayConnection) Delay(d time.Duration) { time.Sleep(d) }

// DelayMicros blocks for at least us microseconds.
func (c *DisplayConnection) DelayMicros(us int) { time.Sleep(time.Duration(us) * time.Microsecond) }

// BusyLevel returns the raw BUSY level; false when no BUSY pin is wired.
func (c *DisplayConnection) BusyLevel() (bool, error) {
	if c.busy == nil {
		return false, nil
	}
	return c.busy.IsHigh()
}

// WaitBusy polls BUSY every millisecond until it is no longer active. See
// DisplayConn.WaitBusy.
func (c *DisplayConnection) WaitBusy(busyActiveHigh bool, timeout time.Duration) (bool, error) {
	if c.busy == nil {
		return true, nil
	}
	start := time.Now()
	for {
		high, err := c.busy.IsHigh()
		if err != nil {
			return false, err
		}
		if high != busyActiveHigh {
			return true, nil
		}
		if timeout > 0 && time.Since(start) >= timeout {
			return false, nil
		}
		time.Sleep(time.Millisecond)
	}
}

// SendCommand sends the command byte (D/C# low) and then the parameter
// bytes (D/C# high) as separate transfers. No-op when disabled.
func (c *DisplayConnection) SendCommand(cmd byte, data []byte) error {
	if !c.IsEnabled() {
		return nil
	}
	if err := c.dc.Set(false); err != nil {
		return err
	}
	if err := c.spi.Write([]byte{cmd}); err != nil {
		return err
	}
	if len(data) == 0 {
		return nil
	}
	if err := c.dc.Set(true); err != nil {
		return err
	}
	return c.write(data)
}

// SendCommandHoldCS is SendCommand with CS held across command and data. With
// kernel-managed CS (Linux hardware SPI) it behaves like SendCommand.
func (c *DisplayConnection) SendCommandHoldCS(cmd byte, data []byte) error {
	holder, ok := c.spi.(csHolder)
	if !ok || !c.IsEnabled() || c.writing {
		return c.SendCommand(cmd, data)
	}
	if err := holder.Select(); err != nil {
		if errors.Is(err, ErrSPIExtensionUnsupported) {
			return c.SendCommand(cmd, data)
		}
		return err
	}
	serr := c.SendCommand(cmd, data)
	if err := holder.Deselect(); err != nil && serr == nil {
		return err
	}
	return serr
}

// write sends data, split into maxDisplayTransfer chunks on hardware SPI.
func (c *DisplayConnection) write(data []byte) error {
	if _, soft := c.spi.(*softDisplaySPI); !soft {
		for len(data) > maxDisplayTransfer {
			if err := c.spi.Write(data[:maxDisplayTransfer]); err != nil {
				return err
			}
			data = data[maxDisplayTransfer:]
		}
	}
	return c.spi.Write(data)
}

// SetBacklightPin wires the optional backlight pin (active high) and drives it
// low, so uninitialised display RAM is not visible until SetBacklight(true).
func (c *DisplayConnection) SetBacklightPin(pin OutputPin) error {
	c.backlight = pin
	if pin == nil {
		return nil
	}
	return pin.Set(false)
}

// SetBacklight drives the backlight pin. No-op without SetBacklightPin or when
// disabled.
func (c *DisplayConnection) SetBacklight(on bool) error {
	if !c.IsEnabled() || c.backlight == nil {
		return nil
	}
	return c.backlight.Set(on)
}

// claim asserts CS over the following writes where the transfer primitive can
// hold it, and reports whether release must be called.
func (c *DisplayConnection) claim() (bool, error) {
	holder, ok := c.spi.(csHolder)
	if !ok {
		return false, nil
	}
	if err := holder.Select(); err != nil {
		if errors.Is(err, ErrSPIExtensionUnsupported) {
			return false, nil // kernel-owned CS
		}
		return false, err
	}
	return true, nil
}

// release undoes a successful claim.
func (c *DisplayConnection) release() error { return c.spi.(csHolder).Deselect() }

// BeginWrite opens a write window: CS# asserted (where driven here), cmd sent
// with D/C# low, D/C# left high. It returns ErrWriteWindowOpen inside a window
// and does nothing when disabled.
func (c *DisplayConnection) BeginWrite(cmd byte) error {
	if c.writing {
		return ErrWriteWindowOpen
	}
	if !c.IsEnabled() {
		return nil
	}
	claimed, err := c.claim()
	if err != nil {
		return err
	}
	c.writing, c.claimed = true, claimed
	err = c.dc.Set(false)
	if err == nil {
		c.scratch[0] = cmd
		err = c.spi.Write(c.scratch[:1])
	}
	if err == nil {
		err = c.dc.Set(true)
	}
	if err != nil {
		_ = c.EndWrite()
	}
	return err
}

// EndWrite closes the write window and releases CS#. No-op without BeginWrite.
func (c *DisplayConnection) EndWrite() error {
	if !c.writing {
		return nil
	}
	c.writing = false
	if !c.claimed {
		return nil
	}
	c.claimed = false
	return c.release()
}

// stream frames one pixel block: outside a write window it claims CS for the
// duration of send.
func (c *DisplayConnection) stream(send func() error) (err error) {
	if !c.writing {
		claimed, cerr := c.claim()
		if cerr != nil {
			return cerr
		}
		if claimed {
			defer func() {
				if rerr := c.release(); err == nil {
					err = rerr
				}
			}()
		}
	}
	if err := c.dc.Set(true); err != nil {
		return err
	}
	return send()
}

// SendPixels sends big-endian RGB565 bytes in the wire format f. No-op when
// disabled.
func (c *DisplayConnection) SendPixels(data []byte, f PixelFormat) error {
	if !c.IsEnabled() {
		return nil
	}
	if len(data)%2 != 0 {
		return ErrOddPixelLength
	}
	if f == PixelFormatRGB565 {
		return c.SendData(data)
	}
	if _, err := f.bytesPerPixel(); err != nil {
		return err
	}
	if len(data) == 0 {
		return nil
	}
	return c.stream(func() error {
		return encodePixels(c.scratch[:], len(data)/2, f,
			func(i int) uint16 { return uint16(data[2*i])<<8 | uint16(data[2*i+1]) }, c.spi.Write)
	})
}

// SendPixels16 sends RGB565 values in the wire format f. No-op when disabled.
func (c *DisplayConnection) SendPixels16(data []uint16, f PixelFormat) error {
	if !c.IsEnabled() {
		return nil
	}
	if _, err := f.bytesPerPixel(); err != nil {
		return err
	}
	if len(data) == 0 {
		return nil
	}
	return c.stream(func() error {
		return encodePixels(c.scratch[:], len(data), f, func(i int) uint16 { return data[i] }, c.spi.Write)
	})
}

// SendFill sends color count times. No-op when disabled.
func (c *DisplayConnection) SendFill(color uint16, count int, f PixelFormat) error {
	if !c.IsEnabled() {
		return nil
	}
	if _, err := f.bytesPerPixel(); err != nil {
		return err
	}
	if count <= 0 {
		return nil
	}
	return c.stream(func() error { return encodeFill(c.scratch[:], color, count, f, c.spi.Write) })
}

// SendData sends data with D/C# high (one transfer per 4092 bytes on hardware
// SPI). No-op when disabled.
func (c *DisplayConnection) SendData(data []byte) error {
	if !c.IsEnabled() || len(data) == 0 {
		return nil
	}
	if err := c.dc.Set(true); err != nil {
		return err
	}
	return c.write(data)
}

// ReadData reads n bytes with D/C# high, one CS window per byte. It returns
// ErrReadUnavailable in WireModeSimplex and zeros when disabled.
func (c *DisplayConnection) ReadData(n int) ([]byte, error) {
	if c.wireMode == WireModeSimplex {
		return nil, ErrReadUnavailable
	}
	if !c.IsEnabled() {
		return make([]byte, n), nil
	}
	if err := c.dc.Set(true); err != nil {
		return nil, err
	}
	out := make([]byte, 0, n)
	for i := 0; i < n; i++ {
		b, err := c.spi.Read(1)
		if err != nil {
			return nil, err
		}
		out = append(out, b[0])
	}
	return out, nil
}

// Close releases the hardware SPI device if this connection opened one.
func (c *DisplayConnection) Close() error {
	if c.closeFn != nil {
		return c.closeFn()
	}
	return nil
}
