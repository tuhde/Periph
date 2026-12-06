package gyroscope

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ITG3200 register addresses.
const (
	itg3200RegWhoAmI   uint8 = 0x00
	itg3200RegSmplrt   uint8 = 0x15
	itg3200RegDlpfFs   uint8 = 0x16
	itg3200RegIntCfg   uint8 = 0x17
	itg3200RegIntStat  uint8 = 0x1A
	itg3200RegTempOutH uint8 = 0x1B
	itg3200RegGyroOutH uint8 = 0x1D
	itg3200RegPwrMgm   uint8 = 0x3E
)

const (
	itg3200FsSel       uint8 = 0x18 // FS_SEL = 3 (±2000 °/s), must always be written
	itg3200PwrPLLX     uint8 = 0x01
	itg3200PwrReset    uint8 = 0x80
	itg3200PwrSleep    uint8 = 0x40
	itg3200PwrStbyMask uint8 = 0x38
	itg3200PwrClkMask  uint8 = 0x07
	itg3200IntEnable   uint8 = 0x05
	itg3200IntPinMask  uint8 = 0xF0
	itg3200Sensitivity       = 14.375 // LSB per °/s
	itg3200DefaultDiv  uint8 = 7      // 1 kHz output rate at the 8 kHz internal rate
)

var itg3200Bandwidths = [7]uint16{256, 188, 98, 42, 20, 10, 5}

// ITG3200I2CAddress is the default 7-bit I²C address (AD0 = 0); 0x69 with AD0 = 1.
const ITG3200I2CAddress uint8 = 0x68

// Interrupt sources accepted by EnableInterrupt / DisableInterrupt and
// reported by PollInterrupt.
const (
	// ITG3200SourceDataReady is set when new raw data is available (RAW_RDY).
	ITG3200SourceDataReady uint8 = 0x01
	// ITG3200SourcePLLReady is set when the PLL is ready after a clock change (ITG_RDY).
	ITG3200SourcePLLReady uint8 = 0x04
)

// Errors returned for unsupported arguments.
var (
	ErrITG3200Rate      = errors.New("ITG3200: sample rate not reachable")
	ErrITG3200Bandwidth = errors.New("ITG3200: bandwidth must be 256, 188, 98, 42, 20, 10 or 5")
	ErrITG3200Clock     = errors.New("ITG3200: clock source must be 0..5")
	ErrITG3200Source    = errors.New("ITG3200: source must be ITG3200SourceDataReady or ITG3200SourcePLLReady")
	ErrITG3200Samples   = errors.New("ITG3200: samples must be at least 1")
)

// ITG3200Minimal is the ITG3200 three-axis gyroscope (InvenSense) — minimal
// interface. Registers are 8-bit; the rates are 16-bit big-endian two's
// complement at 14.375 LSB per °/s (±2000 °/s).
type ITG3200Minimal struct {
	conn   connection.RegisterConnection
	offset [3]float32
	dlpf   uint8
	div    uint8
	intCfg uint8
	pwr    uint8
}

// NewITG3200Minimal creates an ITG3200Minimal and writes the defaults:
// DLPF_FS = 0x18 (±2000 °/s, 256 Hz), SMPLRT_DIV = 7 (1 kHz output) and
// PWR_MGM = 0x01 (PLL on the X gyro). Wait at least 20 ms after power-on first.
func NewITG3200Minimal(conn connection.RegisterConnection) (*ITG3200Minimal, error) {
	g := &ITG3200Minimal{conn: conn}
	if err := g.applyDefaults(); err != nil {
		return nil, err
	}
	return g, nil
}

func (g *ITG3200Minimal) applyDefaults() error {
	g.dlpf, g.div, g.intCfg, g.pwr = 0, itg3200DefaultDiv, 0, itg3200PwrPLLX
	for _, w := range [][2]uint8{
		{itg3200RegDlpfFs, itg3200FsSel | g.dlpf},
		{itg3200RegSmplrt, g.div},
		{itg3200RegPwrMgm, g.pwr},
	} {
		if err := g.writeReg(w[0], w[1]); err != nil {
			return err
		}
	}
	time.Sleep(time.Millisecond) // PLL settling
	return nil
}

func (g *ITG3200Minimal) writeReg(reg, value uint8) error {
	return g.conn.WriteReg(uint32(reg), []byte{value})
}

func (g *ITG3200Minimal) readReg(reg uint8) (uint8, error) {
	b, err := g.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (g *ITG3200Minimal) readCounts(reg uint8, words int) ([4]int16, error) {
	var out [4]int16
	b, err := g.conn.ReadReg(uint32(reg), words*2)
	if err != nil {
		return out, err
	}
	for i := 0; i < words; i++ {
		out[i] = int16(uint16(b[2*i])<<8 | uint16(b[2*i+1]))
	}
	return out, nil
}

// ReadGyro reads the angular rates in °/s (one 6-byte burst from
// GYRO_XOUT_H), minus the software zero-rate offset.
func (g *ITG3200Minimal) ReadGyro() (x, y, z float32, err error) {
	c, err := g.readCounts(itg3200RegGyroOutH, 3)
	if err != nil {
		return 0, 0, 0, err
	}
	return float32(c[0])/itg3200Sensitivity - g.offset[0],
		float32(c[1])/itg3200Sensitivity - g.offset[1],
		float32(c[2])/itg3200Sensitivity - g.offset[2], nil
}

// ITG3200Full extends ITG3200Minimal with raw values, the temperature, sample
// rate, low-pass filter, clock source, axis standby, sleep/reset, a software
// zero-rate offset and the INT interrupt API.
type ITG3200Full struct {
	ITG3200Minimal

	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewITG3200Full creates an ITG3200Full and writes the Minimal defaults.
func NewITG3200Full(conn connection.RegisterConnection) (*ITG3200Full, error) {
	m, err := NewITG3200Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &ITG3200Full{ITG3200Minimal: *m}, nil
}

func (g *ITG3200Full) internalRate() float32 {
	if g.dlpf == 0 {
		return 8000
	}
	return 1000
}

func (g *ITG3200Full) writePwr(clear, set uint8) error {
	g.pwr = (g.pwr &^ clear) | set
	return g.writeReg(itg3200RegPwrMgm, g.pwr)
}

func (g *ITG3200Full) writeIntCfg(clear, set uint8) error {
	g.intCfg = (g.intCfg &^ clear) | set
	return g.writeReg(itg3200RegIntCfg, g.intCfg)
}

func itg3200Temperature(raw int16) float32 { return 35 + (float32(raw)+13200)/280 }

// ReadRaw reads the raw signed rate counts (14.375 LSB per °/s).
func (g *ITG3200Full) ReadRaw() (x, y, z int16, err error) {
	c, err := g.readCounts(itg3200RegGyroOutH, 3)
	return c[0], c[1], c[2], err
}

// ReadTemperature reads the die temperature in °C (35 + (raw + 13200) / 280).
func (g *ITG3200Full) ReadTemperature() (float32, error) {
	c, err := g.readCounts(itg3200RegTempOutH, 1)
	if err != nil {
		return 0, err
	}
	return itg3200Temperature(c[0]), nil
}

// ReadAll reads temperature and rates in one 8-byte burst; rates in °/s.
func (g *ITG3200Full) ReadAll() (temperatureC, x, y, z float32, err error) {
	c, err := g.readCounts(itg3200RegTempOutH, 4)
	if err != nil {
		return 0, 0, 0, 0, err
	}
	return itg3200Temperature(c[0]),
		float32(c[1])/itg3200Sensitivity - g.offset[0],
		float32(c[2])/itg3200Sensitivity - g.offset[1],
		float32(c[3])/itg3200Sensitivity - g.offset[2], nil
}

// SetSampleRate sets the output rate via SMPLRT_DIV (internal rate 8 kHz with
// the 256 Hz low-pass, 1 kHz otherwise, divided by SMPLRT_DIV + 1). It returns
// ErrITG3200Rate if the rate is unreachable.
func (g *ITG3200Full) SetSampleRate(hz float32) error {
	if !(hz > 0) {
		return ErrITG3200Rate
	}
	div := int(g.internalRate()/hz+0.5) - 1
	if div < 0 || div > 255 {
		return ErrITG3200Rate
	}
	g.div = uint8(div)
	return g.writeReg(itg3200RegSmplrt, g.div)
}

// GetSampleRate returns the configured output rate in Hz (no bus access).
func (g *ITG3200Full) GetSampleRate() float32 {
	return g.internalRate() / float32(int(g.div)+1)
}

// SetDlpf sets the low-pass bandwidth (256, 188, 98, 42, 20, 10 or 5 Hz),
// keeping the output rate; the divider is recomputed and clamped to 0–255.
func (g *ITG3200Full) SetDlpf(bandwidthHz uint16) error {
	code := -1
	for i, b := range itg3200Bandwidths {
		if b == bandwidthHz {
			code = i
		}
	}
	if code < 0 {
		return ErrITG3200Bandwidth
	}
	rate := g.GetSampleRate()
	g.dlpf = uint8(code)
	div := int(g.internalRate()/rate+0.5) - 1
	if div < 0 {
		div = 0
	}
	if div > 255 {
		div = 255
	}
	g.div = uint8(div)
	if err := g.writeReg(itg3200RegDlpfFs, itg3200FsSel|g.dlpf); err != nil {
		return err
	}
	return g.writeReg(itg3200RegSmplrt, g.div)
}

// SetClockSource selects CLK_SEL: 0 internal, 1/2/3 PLL on the X/Y/Z gyro,
// 4 external 32.768 kHz, 5 external 19.2 MHz. It waits 1 ms for the PLL.
func (g *ITG3200Full) SetClockSource(source uint8) error {
	if source > 5 {
		return ErrITG3200Clock
	}
	if err := g.writePwr(itg3200PwrClkMask, source); err != nil {
		return err
	}
	time.Sleep(time.Millisecond)
	return nil
}

// SetStandby puts individual gyro axes into standby.
func (g *ITG3200Full) SetStandby(x, y, z bool) error {
	var bits uint8
	if x {
		bits |= 0x20
	}
	if y {
		bits |= 0x10
	}
	if z {
		bits |= 0x08
	}
	return g.writePwr(itg3200PwrStbyMask, bits)
}

// Sleep enters sleep mode (SLEEP = 1).
func (g *ITG3200Full) Sleep() error { return g.writePwr(0, itg3200PwrSleep) }

// Wake leaves sleep mode (SLEEP = 0).
func (g *ITG3200Full) Wake() error { return g.writePwr(itg3200PwrSleep, 0) }

// Reset resets the device (H_RESET), waits 50 ms and re-applies the defaults.
func (g *ITG3200Full) Reset() error {
	if err := g.writeReg(itg3200RegPwrMgm, itg3200PwrReset); err != nil {
		return err
	}
	time.Sleep(50 * time.Millisecond)
	return g.applyDefaults()
}

// Calibrate averages samples readings at rest and stores the mean as the
// zero-rate offset (replacing the old one); it returns the new offset in °/s.
func (g *ITG3200Full) Calibrate(samples int) (x, y, z float32, err error) {
	if samples < 1 {
		return 0, 0, 0, ErrITG3200Samples
	}
	period := time.Duration(float64(time.Second) / float64(g.GetSampleRate()))
	if period < time.Millisecond {
		period = time.Millisecond
	}
	var sum [3]float32
	for i := 0; i < samples; i++ {
		c, err := g.readCounts(itg3200RegGyroOutH, 3)
		if err != nil {
			return 0, 0, 0, err
		}
		for k := 0; k < 3; k++ {
			sum[k] += float32(c[k])
		}
		time.Sleep(period)
	}
	for k := 0; k < 3; k++ {
		g.offset[k] = sum[k] / float32(samples) / itg3200Sensitivity
	}
	return g.offset[0], g.offset[1], g.offset[2], nil
}

// SetOffset sets the software zero-rate offset (°/s) subtracted from every rate.
func (g *ITG3200Full) SetOffset(x, y, z float32) { g.offset = [3]float32{x, y, z} }

// GetOffset returns the software zero-rate offset in °/s.
func (g *ITG3200Full) GetOffset() (x, y, z float32) { return g.offset[0], g.offset[1], g.offset[2] }

// WhoAmI reads WHO_AM_I (0x68 at AD0 = 0; bits 6:1 hold the I²C address).
func (g *ITG3200Full) WhoAmI() (uint8, error) { return g.readReg(itg3200RegWhoAmI) }

// ConfigureInterrupt configures the INT pin without changing the enabled sources.
func (g *ITG3200Full) ConfigureInterrupt(activeLow, openDrain, latch, anyReadClear bool) error {
	var bits uint8
	if activeLow {
		bits |= 0x80
	}
	if openDrain {
		bits |= 0x40
	}
	if latch {
		bits |= 0x20
	}
	if anyReadClear {
		bits |= 0x10
	}
	return g.writeIntCfg(itg3200IntPinMask, bits)
}

// EnableInterrupt enables ITG3200SourceDataReady or ITG3200SourcePLLReady.
func (g *ITG3200Full) EnableInterrupt(source uint8) error {
	if source != ITG3200SourceDataReady && source != ITG3200SourcePLLReady {
		return ErrITG3200Source
	}
	return g.writeIntCfg(0, source)
}

// DisableInterrupt disables ITG3200SourceDataReady or ITG3200SourcePLLReady.
func (g *ITG3200Full) DisableInterrupt(source uint8) error {
	if source != ITG3200SourceDataReady && source != ITG3200SourcePLLReady {
		return ErrITG3200Source
	}
	return g.writeIntCfg(source, 0)
}

// PollInterrupt reads INT_STATUS (this clears it) and returns a mask of the
// ITG3200Source* constants.
func (g *ITG3200Full) PollInterrupt() (uint8, error) {
	v, err := g.readReg(itg3200RegIntStat)
	return v & itg3200IntEnable, err
}

// OnInterrupt subscribes callback to data-ready events. It configures INT as
// push-pull, active high, latched with any-read clear and enables the
// data-ready source. Delivery uses the connection's IntPin on the rising edge
// when one is wired, otherwise a polling input pin. The callback receives the
// PollInterrupt mask.
func (g *ITG3200Full) OnInterrupt(callback func(uint8)) error {
	g.mu.Lock()
	if g.unsubscribe != nil {
		g.unsubscribe()
		g.unsubscribe = nil
	}
	if g.pollPin != nil {
		_ = g.pollPin.Close()
		g.pollPin = nil
	}
	g.callback = callback
	g.mu.Unlock()

	if err := g.ConfigureInterrupt(false, false, true, true); err != nil {
		return err
	}
	if err := g.EnableInterrupt(ITG3200SourceDataReady); err != nil {
		return err
	}
	in := g.conn.IntPin()
	if in == nil {
		poll := connection.NewDefaultPollingInputPin()
		g.mu.Lock()
		g.pollPin = poll
		g.mu.Unlock()
		in = poll
	}
	unsub := in.OnEdge(connection.Rising, func() { g.handleEdge() })
	g.mu.Lock()
	g.unsubscribe = unsub
	g.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes, stops the delivery and disables the sources.
func (g *ITG3200Full) OffInterrupt() error {
	g.mu.Lock()
	unsub := g.unsubscribe
	g.unsubscribe = nil
	g.callback = nil
	poll := g.pollPin
	g.pollPin = nil
	g.mu.Unlock()
	if unsub != nil {
		unsub()
	}
	if poll != nil {
		_ = poll.Close()
	}
	return g.writeIntCfg(itg3200IntEnable, 0)
}

func (g *ITG3200Full) handleEdge() {
	status, err := g.PollInterrupt()
	if err != nil || status == 0 {
		return
	}
	g.mu.Lock()
	callback := g.callback
	g.mu.Unlock()
	if callback != nil {
		callback(status)
	}
}
