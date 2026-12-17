// TSL2591 — very-high-sensitivity light-to-digital converter (ams OSRAM).
//
// Channel 0 responds to visible and infrared light, channel 1 to infrared;
// the two 16-bit integrating ADC counts are combined with the ams DN40
// formula into lux (dynamic range about 600 000 000 : 1). Gain is selectable
// in four steps (low 1×, medium ≈ 25×, high ≈ 428×, maximum ≈ 9876×) and the
// integration time in six steps (100–600 ms). A persistence-filtered and a
// no-persist threshold window on channel 0 drive the open-drain INT pin. The
// I²C address is fixed at 0x29.
//
// Every register access starts with the command byte 0xA0 | register; both
// channels are read in one 4-byte block read (0xB4) so the pair belongs to
// one integration. Special functions (set / clear interrupt) are single
// command bytes.

package light

import (
	"errors"
	"fmt"
	"github.com/tuhde/Periph/go/periph"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	tsl2591Cmd       uint8 = 0xA0
	tsl2591RegEnable uint8 = 0x00
	tsl2591RegConfig uint8 = 0x01
	tsl2591RegID     uint8 = 0x12
	tsl2591RegStatus uint8 = 0x13
	tsl2591RegC0L    uint8 = 0x14
	tsl2591EnPON     uint8 = 0x01
	tsl2591EnAEN     uint8 = 0x02
	tsl2591StAValid  uint8 = 0x01
	tsl2591PollMs          = 5
	tsl2591CmdForce  uint8 = 0xE4
	tsl2591CmdClrALS uint8 = 0xE6
	tsl2591CmdClrAll uint8 = 0xE7
	tsl2591CmdClrNP  uint8 = 0xEA
	tsl2591RegAILTL  uint8 = 0x04
	tsl2591RegNPAILT uint8 = 0x08
	tsl2591RegPers   uint8 = 0x0C
	tsl2591EnAIEN    uint8 = 0x10
	tsl2591EnSAI     uint8 = 0x40
	tsl2591EnNPIEN   uint8 = 0x80
	tsl2591SReset    uint8 = 0x80
)

// Interrupt sources (STATUS bits).
const (
	TSL2591SourceALS       uint8 = 0x10 // AINT: channel 0 outside AILT/AIHT for the persistence count
	TSL2591SourceNoPersist uint8 = 0x20 // NPINTR: channel 0 outside NPAILT/NPAIHT after one integration
)

// Default channel-0 limits of AutoGain.
const (
	TSL2591AutoGainMinCount uint16 = 100
	TSL2591AutoGainMaxCount uint16 = 30000
)

// TSL2591I2CAddress is the fixed 7-bit I²C address.
const TSL2591I2CAddress uint8 = 0x29

// TSL2591DeviceID is the value of the ID register.
const TSL2591DeviceID uint8 = 0x50

// Gain settings (CONFIG.AGAIN).
const (
	TSL2591GainLow    uint8 = 0x00 // 1×
	TSL2591GainMedium uint8 = 0x10 // ≈ 25×
	TSL2591GainHigh   uint8 = 0x20 // ≈ 428×
	TSL2591GainMax    uint8 = 0x30 // ≈ 9876×
)

// Integration time settings (CONFIG.ATIME).
const (
	TSL2591ATime100ms uint8 = 0 // full scale 36863
	TSL2591ATime200ms uint8 = 1
	TSL2591ATime300ms uint8 = 2
	TSL2591ATime400ms uint8 = 3
	TSL2591ATime500ms uint8 = 4
	TSL2591ATime600ms uint8 = 5
)

var (
	// Nominal gain factors of the ams formula, indexed by AGAIN (gain >> 4).
	tsl2591GainFactor = [4]float64{1, 25, 428, 9876}
	tsl2591LuxDF      = 408.0 // glass attenuation × device factor of the ams DN40 formula
	tsl2591WaitScale  = 1.0   // multiplier for every wait; unit tests set it to 0
	// PERSIST.APERS code -> consecutive out-of-range cycles.
	tsl2591PersistCycles = [16]int{0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60}
)

// ErrTSL2591ID is returned when the ID register does not read 0x50.
var ErrTSL2591ID = errors.New("tsl2591: unexpected device ID")

// ErrTSL2591Timeout is returned when STATUS.AVALID does not come up within one integration time.
var ErrTSL2591Timeout = periph.NewTimeoutError("tsl2591: timeout waiting for AVALID")

// ErrTSL2591Argument is returned for an out-of-range argument.
var ErrTSL2591Argument = errors.New("tsl2591: argument out of range")

// TSL2591SaturatedError is returned when a channel count is at or above the
// full-scale count of the integration time.
type TSL2591SaturatedError struct {
	Ch0, Ch1 uint16
}

func (e *TSL2591SaturatedError) Error() string {
	return fmt.Sprintf("tsl2591: channel saturated (ch0=%d, ch1=%d)", e.Ch0, e.Ch1)
}

func tsl2591Sleep(ms int) {
	if d := time.Duration(float64(ms) * tsl2591WaitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

func tsl2591ValidGain(gain uint8) bool {
	return gain&0x0F == 0 && gain <= TSL2591GainMax
}

// TSL2591SaturationCount returns the full-scale ADC count of an integration
// time: 36863 for 100 ms, 65535 for 200 ms and longer.
func TSL2591SaturationCount(atime uint8) uint16 {
	if atime == TSL2591ATime100ms {
		return 36863
	}
	return 65535
}

// TSL2591CalculateLux converts raw counts into lux with the ams DN40 formula:
// cpl = atime_ms × again / 408, lux = (ch0 − ch1)(1 − ch1/ch0) / cpl with the
// nominal gain factors 1 / 25 / 428 / 9876. It returns 0 for ch0 = 0 and
// ErrTSL2591Argument for an invalid gain or atime.
func TSL2591CalculateLux(ch0, ch1 uint16, gain, atime uint8) (float32, error) {
	if !tsl2591ValidGain(gain) || atime > TSL2591ATime600ms {
		return 0, ErrTSL2591Argument
	}
	if ch0 == 0 {
		return 0, nil
	}
	c0, c1 := float64(ch0), float64(ch1)
	cpl := (float64(atime+1) * 100 * tsl2591GainFactor[gain>>4]) / tsl2591LuxDF
	return float32((c0 - c1) * (1 - c1/c0) / cpl), nil
}

// TSL2591Minimal is the TSL2591 ambient light sensor — minimal interface.
// It verifies the device ID, enables continuous ALS conversion at medium gain
// (≈ 25×) and 100 ms integration and reads the illuminance in lux.
type TSL2591Minimal struct {
	conn   connection.RegisterConnection
	gain   uint8
	atime  uint8
	enable uint8
}

// NewTSL2591Minimal runs the initialization sequence: check ID = 0x50
// (ErrTSL2591ID otherwise), CONFIG ← 0x10 (medium gain, 100 ms), ENABLE ← 0x03
// (PON | AEN) and wait for STATUS.AVALID (ErrTSL2591Timeout).
func NewTSL2591Minimal(conn connection.RegisterConnection) (*TSL2591Minimal, error) {
	d := &TSL2591Minimal{conn: conn}
	id, err := d.readByte(tsl2591RegID)
	if err != nil {
		return nil, err
	}
	if id != TSL2591DeviceID {
		return nil, ErrTSL2591ID
	}
	if err := d.applyDefaults(); err != nil {
		return nil, err
	}
	return d, nil
}

func (d *TSL2591Minimal) readByte(reg uint8) (uint8, error) {
	buf, err := d.conn.ReadReg(uint32(tsl2591Cmd|reg), 1)
	if err != nil {
		return 0, err
	}
	return buf[0], nil
}

func (d *TSL2591Minimal) writeByte(reg, value uint8) error {
	return d.conn.WriteReg(uint32(tsl2591Cmd|reg), []byte{value})
}

func (d *TSL2591Minimal) applyDefaults() error {
	d.gain, d.atime, d.enable = TSL2591GainMedium, TSL2591ATime100ms, tsl2591EnPON|tsl2591EnAEN
	if err := d.writeByte(tsl2591RegConfig, d.gain|d.atime); err != nil {
		return err
	}
	if err := d.writeByte(tsl2591RegEnable, d.enable); err != nil {
		return err
	}
	return d.waitValid()
}

func (d *TSL2591Minimal) waitValid() error {
	timeoutMs := (int(d.atime)+1)*110 + 10
	for i := 0; i < timeoutMs/tsl2591PollMs+1; i++ {
		v, err := d.readByte(tsl2591RegStatus)
		if err != nil {
			return err
		}
		if v&tsl2591StAValid != 0 {
			return nil
		}
		tsl2591Sleep(tsl2591PollMs)
	}
	return ErrTSL2591Timeout
}

func (d *TSL2591Minimal) readChannels() (ch0, ch1 uint16, err error) {
	if err := d.waitValid(); err != nil {
		return 0, 0, err
	}
	buf, err := d.conn.ReadReg(uint32(tsl2591Cmd|tsl2591RegC0L), 4)
	if err != nil {
		return 0, 0, err
	}
	return uint16(buf[0]) | uint16(buf[1])<<8, uint16(buf[2]) | uint16(buf[3])<<8, nil
}

func (d *TSL2591Minimal) luxFrom(ch0, ch1 uint16) (float32, error) {
	limit := TSL2591SaturationCount(d.atime)
	if ch0 >= limit || ch1 >= limit {
		return 0, &TSL2591SaturatedError{Ch0: ch0, Ch1: ch1}
	}
	return TSL2591CalculateLux(ch0, ch1, d.gain, d.atime)
}

// Read returns the illuminance in lux: it waits for AVALID, block-reads both
// channels and applies the ams formula; 0 when channel 0 reads 0. A channel at
// or above 36863 (100 ms) / 65535 (200 ms and longer) gives a
// *TSL2591SaturatedError.
func (d *TSL2591Minimal) Read() (float32, error) {
	ch0, ch1, err := d.readChannels()
	if err != nil {
		return 0, err
	}
	return d.luxFrom(ch0, ch1)
}

// TSL2591Status is the decoded STATUS register.
type TSL2591Status struct {
	AValid bool // an integration completed since the ALS was enabled
	AInt   bool // ALS (persist) interrupt pending
	NPIntr bool // no-persist interrupt pending
}

// TSL2591Full is the TSL2591 full interface — extends Minimal with raw counts,
// gain and integration time, auto-gain, power control, the persist and
// no-persist threshold windows, persistence, sleep-after-interrupt,
// special-function interrupt commands, status, reset and interrupt delivery.
type TSL2591Full struct {
	TSL2591Minimal
	mu          sync.Mutex
	callback    func(status uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewTSL2591Full runs the Minimal initialization sequence (see NewTSL2591Minimal).
func NewTSL2591Full(conn connection.RegisterConnection) (*TSL2591Full, error) {
	m, err := NewTSL2591Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &TSL2591Full{TSL2591Minimal: *m}, nil
}

func (d *TSL2591Full) writeEnable() error { return d.writeByte(tsl2591RegEnable, d.enable) }

func (d *TSL2591Full) writeConfig() error {
	if err := d.writeByte(tsl2591RegConfig, d.gain|d.atime); err != nil {
		return err
	}
	if d.enable&tsl2591EnAEN != 0 {
		// Restart the integration so AVALID only reports data taken with the new setting.
		if err := d.writeByte(tsl2591RegEnable, d.enable&^tsl2591EnAEN); err != nil {
			return err
		}
		return d.writeEnable()
	}
	return nil
}

// ReadLux returns the illuminance in lux; same as Read.
func (d *TSL2591Full) ReadLux() (float32, error) { return d.Read() }

// ReadRaw reads both ADC channels in one block read (waits for AVALID):
// channel 0 (visible + IR) and channel 1 (IR) counts.
func (d *TSL2591Full) ReadRaw() (ch0, ch1 uint16, err error) { return d.readChannels() }

// SetGain sets the ADC gain (TSL2591GainLow … TSL2591GainMax); while the ALS
// is enabled the integration restarts.
func (d *TSL2591Full) SetGain(gain uint8) error {
	if !tsl2591ValidGain(gain) {
		return ErrTSL2591Argument
	}
	d.gain = gain
	return d.writeConfig()
}

// Gain returns the current ADC gain (TSL2591GainLow … TSL2591GainMax).
func (d *TSL2591Full) Gain() uint8 { return d.gain }

// SetIntegrationTime sets the integration time (TSL2591ATime100ms …
// TSL2591ATime600ms, 0–5); while the ALS is enabled the integration restarts.
func (d *TSL2591Full) SetIntegrationTime(atime uint8) error {
	if atime > TSL2591ATime600ms {
		return ErrTSL2591Argument
	}
	d.atime = atime
	return d.writeConfig()
}

// IntegrationTimeSetting returns the current integration time setting (0–5).
func (d *TSL2591Full) IntegrationTimeSetting() uint8 { return d.atime }

// IntegrationTime returns the current integration time in s, (ATIME + 1) × 0.1.
func (d *TSL2591Full) IntegrationTime() float32 { return float32(d.atime+1) * 0.1 }

// AutoGain raises or lowers the gain until channel 0 lies within the limits:
// one gain up while channel 0 is below minCount, one gain down while it is
// above maxCount or a channel saturates, waiting for a fresh integration after
// every change; it stops at the end of the gain range. The integration time
// is not changed. Typical limits: TSL2591AutoGainMinCount,
// TSL2591AutoGainMaxCount. Returns the selected gain.
func (d *TSL2591Full) AutoGain(minCount, maxCount uint16) (uint8, error) {
	index := d.gain >> 4
	for step := 0; step < 8; step++ {
		ch0, ch1, err := d.readChannels()
		if err != nil {
			return d.gain, err
		}
		limit := TSL2591SaturationCount(d.atime)
		switch {
		case (ch0 > maxCount || ch0 >= limit || ch1 >= limit) && index > 0:
			index--
		case ch0 < minCount && index < 3:
			index++
		default:
			return d.gain, nil
		}
		if err := d.SetGain(index << 4); err != nil {
			return d.gain, err
		}
	}
	return d.gain, nil
}

// Enable powers up and enables the ALS (ENABLE.PON | AEN); keeps the interrupt enables.
func (d *TSL2591Full) Enable() error {
	d.enable |= tsl2591EnPON | tsl2591EnAEN
	return d.writeEnable()
}

// Disable powers down (ENABLE.PON = AEN = 0); keeps the interrupt enables.
func (d *TSL2591Full) Disable() error {
	d.enable &^= tsl2591EnPON | tsl2591EnAEN
	return d.writeEnable()
}

// DataValid reports STATUS.AVALID: an integration completed since the ALS was enabled.
func (d *TSL2591Full) DataValid() (bool, error) {
	v, err := d.readByte(tsl2591RegStatus)
	return v&tsl2591StAValid != 0, err
}

// SetThresholds sets a channel-0 interrupt window in one 4-byte auto-increment
// write: AILT/AIHT (persist filter) or, with noPersist, NPAILT/NPAIHT.
func (d *TSL2591Full) SetThresholds(low, high uint16, noPersist bool) error {
	reg := tsl2591RegAILTL
	if noPersist {
		reg = tsl2591RegNPAILT
	}
	return d.conn.WriteReg(uint32(tsl2591Cmd|reg), []byte{byte(low), byte(low >> 8), byte(high), byte(high >> 8)})
}

// SetPersistence sets the persist filter (PERSIST.APERS): 0–60 consecutive
// out-of-range cycles, rounded to the nearest valid value (0, 1, 2, 3, 5, 10,
// 15, …, 60; ties go down). ErrTSL2591Argument above 60.
func (d *TSL2591Full) SetPersistence(cycles uint8) error {
	if cycles > 60 {
		return ErrTSL2591Argument
	}
	abs := func(v int) int {
		if v < 0 {
			return -v
		}
		return v
	}
	best := 0
	for code, value := range tsl2591PersistCycles {
		if abs(value-int(cycles)) < abs(tsl2591PersistCycles[best]-int(cycles)) {
			best = code
		}
	}
	return d.writeByte(tsl2591RegPers, uint8(best))
}

// SetSleepAfterInterrupt sets ENABLE.SAI: power down at the end of the ALS
// cycle that raised an interrupt.
func (d *TSL2591Full) SetSleepAfterInterrupt(enabled bool) error {
	if enabled {
		d.enable |= tsl2591EnSAI
	} else {
		d.enable &^= tsl2591EnSAI
	}
	return d.writeEnable()
}

// ForceInterrupt sets AINT and NPINTR (special function 0xE4).
func (d *TSL2591Full) ForceInterrupt() error { return d.conn.Write([]byte{tsl2591CmdForce}) }

// ClearInterrupt clears interrupts with a special function: 0xE6 (ALS), 0xEA
// (noPersist) or 0xE7 (both, overrides noPersist).
func (d *TSL2591Full) ClearInterrupt(noPersist, both bool) error {
	cmd := tsl2591CmdClrALS
	if both {
		cmd = tsl2591CmdClrAll
	} else if noPersist {
		cmd = tsl2591CmdClrNP
	}
	return d.conn.Write([]byte{cmd})
}

// Status reads and decodes STATUS.
func (d *TSL2591Full) Status() (TSL2591Status, error) {
	v, err := d.readByte(tsl2591RegStatus)
	if err != nil {
		return TSL2591Status{}, err
	}
	return TSL2591Status{AValid: v&tsl2591StAValid != 0, AInt: v&TSL2591SourceALS != 0, NPIntr: v&TSL2591SourceNoPersist != 0}, nil
}

// DeviceID reads the ID register (0x50).
func (d *TSL2591Full) DeviceID() (uint8, error) { return d.readByte(tsl2591RegID) }

// Reset resets the chip (CONFIG.SRESET; a missing acknowledge is ignored) and
// re-applies the Minimal defaults: medium gain, 100 ms, ALS enabled,
// interrupts off; waits for AVALID.
func (d *TSL2591Full) Reset() error {
	_ = d.writeByte(tsl2591RegConfig, tsl2591SReset)
	tsl2591Sleep(10)
	return d.applyDefaults()
}

// LuxFromRaw computes lux from raw counts without bus access; see TSL2591CalculateLux.
func (d *TSL2591Full) LuxFromRaw(ch0, ch1 uint16, gain, atime uint8) (float32, error) {
	return TSL2591CalculateLux(ch0, ch1, gain, atime)
}

// EnableInterrupt enables interrupt sources on INT: TSL2591SourceALS
// (ENABLE.AIEN), TSL2591SourceNoPersist (ENABLE.NPIEN) or both or-ed.
func (d *TSL2591Full) EnableInterrupt(source uint8) error {
	if source&TSL2591SourceALS != 0 {
		d.enable |= tsl2591EnAIEN
	}
	if source&TSL2591SourceNoPersist != 0 {
		d.enable |= tsl2591EnNPIEN
	}
	return d.writeEnable()
}

// DisableInterrupt disables interrupt sources (TSL2591SourceALS,
// TSL2591SourceNoPersist or both or-ed).
func (d *TSL2591Full) DisableInterrupt(source uint8) error {
	if source&TSL2591SourceALS != 0 {
		d.enable &^= tsl2591EnAIEN
	}
	if source&TSL2591SourceNoPersist != 0 {
		d.enable &^= tsl2591EnNPIEN
	}
	return d.writeEnable()
}

// PollInterrupt reads STATUS, clears the reported interrupts with the matching
// special function and returns the pending sources (0 if none).
func (d *TSL2591Full) PollInterrupt() (uint8, error) {
	v, err := d.readByte(tsl2591RegStatus)
	if err != nil {
		return 0, err
	}
	sources := v & (TSL2591SourceALS | TSL2591SourceNoPersist)
	switch sources {
	case TSL2591SourceALS | TSL2591SourceNoPersist:
		err = d.ClearInterrupt(false, true)
	case TSL2591SourceNoPersist:
		err = d.ClearInterrupt(true, false)
	case TSL2591SourceALS:
		err = d.ClearInterrupt(false, false)
	}
	return sources, err
}

// OnInterrupt subscribes callback, which receives the pending sources as
// returned by PollInterrupt (which also clears them). With the connection's
// InputPin (falling edge on INT) the handler runs on the edge; without one a
// polling goroutine runs it once per integration time.
func (d *TSL2591Full) OnInterrupt(callback func(status uint8)) error {
	_ = d.OffInterrupt()
	d.mu.Lock()
	d.callback = callback
	pin := d.conn.IntPin()
	if pin == nil {
		poll := connection.NewPollingInputPin(time.Duration(d.atime+1) * 100 * time.Millisecond)
		d.pollPin = poll
		pin = poll
	}
	d.mu.Unlock()

	unsub := pin.OnEdge(connection.Falling, d.handleInterrupt)
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes interrupt delivery.
func (d *TSL2591Full) OffInterrupt() error {
	d.mu.Lock()
	unsub := d.unsubscribe
	d.unsubscribe = nil
	d.callback = nil
	poll := d.pollPin
	d.pollPin = nil
	d.mu.Unlock()

	if unsub != nil {
		unsub()
	}
	if poll != nil {
		return poll.Close()
	}
	return nil
}

// handleInterrupt runs on an INT edge or polling tick: poll, clear and dispatch.
func (d *TSL2591Full) handleInterrupt() {
	sources, err := d.PollInterrupt()
	if err != nil || sources == 0 {
		return
	}
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if cb != nil {
		cb(sources)
	}
}
