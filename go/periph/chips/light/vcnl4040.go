// VCNL4040 — proximity sensor with ambient light sensor (Vishay Semiconductors).
//
// Combines a proximity sensor (PS, 12- or 16-bit output, internal 940 nm
// IRED driven at 50–200 mA, cancellation, sunlight cancellation, smart
// persistence, multi-pulse, active-force mode), a 16-bit ambient-light sensor
// (ALS, 0.0125–0.1 lx/count) and a white channel. ALS and PS share the
// open-drain INT pin with independent thresholds; a logic-output mode turns
// INT into a close/away output. The I²C address is fixed at 0x60.
//
// Every command code selects a 16-bit register transferred low byte first;
// the low and high byte of 0x03 and 0x04 hold unrelated settings, so every
// field change reads the whole word, modifies the field and writes it back.

package light

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// VCNL4040I2CAddress is the fixed 7-bit I²C address.
const VCNL4040I2CAddress uint8 = 0x60

// VCNL4040DeviceID is the value of the ID register.
const VCNL4040DeviceID uint16 = 0x0186

// Interrupt sources and flags (INT_FLAG high-byte bits).
const (
	VCNL4040SourcePSAway   uint8 = 0x01 // PS dropped below PS_THDL
	VCNL4040SourcePSClose  uint8 = 0x02 // PS rose above PS_THDH
	VCNL4040SourceALSHigh  uint8 = 0x10 // ALS above ALS_THDH
	VCNL4040SourceALSLow   uint8 = 0x20 // ALS below ALS_THDL
	VCNL4040FlagProtection uint8 = 0x40 // PS entered protection mode
	vcnl4040SourcesALS           = VCNL4040SourceALSHigh | VCNL4040SourceALSLow
	vcnl4040SourcesPS            = VCNL4040SourcePSAway | VCNL4040SourcePSClose
)

const (
	vcnl4040RegALSConf   uint8 = 0x00
	vcnl4040RegALSThdH   uint8 = 0x01
	vcnl4040RegALSThdL   uint8 = 0x02
	vcnl4040RegPSConf12  uint8 = 0x03
	vcnl4040RegPSConf3MS uint8 = 0x04
	vcnl4040RegPSCanc    uint8 = 0x05
	vcnl4040RegPSThdL    uint8 = 0x06
	vcnl4040RegPSThdH    uint8 = 0x07
	vcnl4040RegPSData    uint8 = 0x08
	vcnl4040RegALSData   uint8 = 0x09
	vcnl4040RegWhiteData uint8 = 0x0A
	vcnl4040RegIntFlag   uint8 = 0x0B
	vcnl4040RegID        uint8 = 0x0C

	vcnl4040ALSITMask   uint16 = 0x00C0
	vcnl4040ALSPersMask uint16 = 0x000C
	vcnl4040ALSIntEn    uint16 = 0x0002
	vcnl4040ALSSD       uint16 = 0x0001
	vcnl4040PSDutyMask  uint16 = 0x00C0
	vcnl4040PSPersMask  uint16 = 0x0030
	vcnl4040PSITMask    uint16 = 0x000E
	vcnl4040PSSD        uint16 = 0x0001
	vcnl4040PSHD        uint16 = 0x0800
	vcnl4040PSIntClose  uint16 = 0x0100
	vcnl4040PSIntAway   uint16 = 0x0200
	vcnl4040PSMPSMask   uint16 = 0x0060
	vcnl4040PSSmartPers uint16 = 0x0010
	vcnl4040PSAF        uint16 = 0x0008
	vcnl4040PSTrig      uint16 = 0x0004
	vcnl4040PSSCEn      uint16 = 0x0001
	vcnl4040WhiteEn     uint16 = 0x8000 // active low: 0 = white channel enabled
	vcnl4040PSMS        uint16 = 0x4000
	vcnl4040LEDIMask    uint16 = 0x0700

	// Minimal defaults: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA.
	vcnl4040DefaultALSConf   uint16 = 0x0000
	vcnl4040DefaultPSConf12  uint16 = 0x0880
	vcnl4040DefaultPSConf3MS uint16 = 0x8000

	vcnl4040InitWaitMs    = 100 // first ALS result after power-on (80 ms + margin)
	vcnl4040TriggerWaitMs = 20  // one active-force cycle; the datasheet gives no bound
	vcnl4040PollPeriod    = 100 * time.Millisecond
)

var (
	vcnl4040ALSITMs   = [4]uint16{80, 160, 320, 640}
	vcnl4040ALSSens   = [4]float32{0.1, 0.05, 0.025, 0.0125}
	vcnl4040ALSPers   = [4]uint8{1, 2, 4, 8}
	vcnl4040PSDuty    = [4]uint16{40, 80, 160, 320}
	vcnl4040PSIT      = [8]float32{1, 1.5, 2, 2.5, 3, 3.5, 4, 8}
	vcnl4040PSMPS     = [4]uint8{1, 2, 4, 8}
	vcnl4040LEDmA     = [8]uint8{50, 75, 100, 120, 140, 160, 180, 200}
	vcnl4040WaitScale = 1.0 // multiplier for every wait; unit tests set it to 0
)

// ErrVCNL4040ID is returned when the ID register does not read 0x0186.
var ErrVCNL4040ID = errors.New("vcnl4040: unexpected device ID")

// ErrVCNL4040Argument is returned for an out-of-range argument.
var ErrVCNL4040Argument = errors.New("vcnl4040: argument out of range")

// ErrVCNL4040LogicOutput is returned when ALS interrupts are requested while
// the logic-output mode is on.
var ErrVCNL4040LogicOutput = errors.New("vcnl4040: ALS interrupts unavailable in logic-output mode")

func vcnl4040Sleep(ms int) {
	if d := time.Duration(float64(ms) * vcnl4040WaitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

// VCNL4040ALSSensitivity returns the ALS resolution in lx per count of an
// integration time (80, 160, 320 or 640 ms), or ErrVCNL4040Argument.
func VCNL4040ALSSensitivity(milliseconds uint16) (float32, error) {
	for i, ms := range vcnl4040ALSITMs {
		if ms == milliseconds {
			return vcnl4040ALSSens[i], nil
		}
	}
	return 0, ErrVCNL4040Argument
}

// VCNL4040ALSMaxRange returns the maximum ALS detection range in lx of an
// integration time (65535 counts × the sensitivity: 6553.5 … 819.2).
func VCNL4040ALSMaxRange(milliseconds uint16) (float32, error) {
	s, err := VCNL4040ALSSensitivity(milliseconds)
	return 65535 * s, err
}

// VCNL4040Minimal is the minimal VCNL4040 interface: proximity and lux with
// the Minimal defaults.
type VCNL4040Minimal struct {
	conn    connection.RegisterConnection
	alsITMs uint16
	psBits  uint8
}

// NewVCNL4040Minimal checks ID = 0x0186 (ErrVCNL4040ID otherwise), writes
// ALS_CONF ← 0x0000, PS_CONF1/2 ← 0x0880 and PS_CONF3/PS_MS ← 0x8000 (ALS
// 80 ms on; PS 16 bit, duty 1/160, 1T, 50 mA on; white channel off) and waits
// 100 ms for the first ALS result.
func NewVCNL4040Minimal(conn connection.RegisterConnection) (*VCNL4040Minimal, error) {
	d := &VCNL4040Minimal{conn: conn, alsITMs: 80, psBits: 16}
	id, err := d.readWord(vcnl4040RegID)
	if err != nil {
		return nil, err
	}
	if id != VCNL4040DeviceID {
		return nil, ErrVCNL4040ID
	}
	for _, w := range [][2]uint16{
		{uint16(vcnl4040RegALSConf), vcnl4040DefaultALSConf},
		{uint16(vcnl4040RegPSConf12), vcnl4040DefaultPSConf12},
		{uint16(vcnl4040RegPSConf3MS), vcnl4040DefaultPSConf3MS},
	} {
		if err := d.writeWord(uint8(w[0]), w[1]); err != nil {
			return nil, err
		}
	}
	vcnl4040Sleep(vcnl4040InitWaitMs)
	return d, nil
}

func (d *VCNL4040Minimal) readWord(cmd uint8) (uint16, error) {
	buf, err := d.conn.ReadReg(uint32(cmd), 2)
	if err != nil {
		return 0, err
	}
	return uint16(buf[0]) | uint16(buf[1])<<8, nil
}

func (d *VCNL4040Minimal) writeWord(cmd uint8, value uint16) error {
	return d.conn.WriteReg(uint32(cmd), []byte{byte(value), byte(value >> 8)})
}

// ReadProximity reads PS_DATA: proximity counts (0–65535, 0–4095 at 12 bit);
// larger = closer.
func (d *VCNL4040Minimal) ReadProximity() (uint16, error) { return d.readWord(vcnl4040RegPSData) }

// ReadLux reads the ambient light in lx: ALS_DATA × the sensitivity of the
// current integration time (0.1 lx/count at the 80 ms default).
func (d *VCNL4040Minimal) ReadLux() (float32, error) {
	counts, err := d.readWord(vcnl4040RegALSData)
	if err != nil {
		return 0, err
	}
	s, _ := VCNL4040ALSSensitivity(d.alsITMs)
	return float32(counts) * s, nil
}

// VCNL4040Full extends VCNL4040Minimal with the raw ALS and white channels,
// ALS and PS configuration, thresholds, cancellation, active-force and
// logic-output modes, power control, status and interrupt delivery.
type VCNL4040Full struct {
	VCNL4040Minimal
	logicOutput bool
	mu          sync.Mutex
	callback    func(flags uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewVCNL4040Full runs the Minimal initialization sequence (see NewVCNL4040Minimal).
func NewVCNL4040Full(conn connection.RegisterConnection) (*VCNL4040Full, error) {
	m, err := NewVCNL4040Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &VCNL4040Full{VCNL4040Minimal: *m}, nil
}

func (d *VCNL4040Full) update(cmd uint8, mask, value uint16) error {
	word, err := d.readWord(cmd)
	if err != nil {
		return err
	}
	return d.writeWord(cmd, (word&^mask)|(value&mask))
}

func (d *VCNL4040Full) setBit(cmd uint8, bit uint16, on bool) error {
	if on {
		return d.update(cmd, bit, bit)
	}
	return d.update(cmd, bit, 0)
}

// ReadALS reads the raw ALS output (ALS_DATA, 0–65535 counts).
func (d *VCNL4040Full) ReadALS() (uint16, error) { return d.readWord(vcnl4040RegALSData) }

// ReadWhite reads the raw white-channel output (WHITE_DATA); enable it with SetWhiteChannel.
func (d *VCNL4040Full) ReadWhite() (uint16, error) { return d.readWord(vcnl4040RegWhiteData) }

// SetALSIntegrationTime sets ALS_IT: 80, 160, 320 or 640 ms.
func (d *VCNL4040Full) SetALSIntegrationTime(milliseconds uint16) error {
	for i, ms := range vcnl4040ALSITMs {
		if ms == milliseconds {
			if err := d.update(vcnl4040RegALSConf, vcnl4040ALSITMask, uint16(i)<<6); err != nil {
				return err
			}
			d.alsITMs = milliseconds
			return nil
		}
	}
	return ErrVCNL4040Argument
}

// ALSIntegrationTime reads ALS_IT back in ms (80, 160, 320 or 640).
func (d *VCNL4040Full) ALSIntegrationTime() (uint16, error) {
	word, err := d.readWord(vcnl4040RegALSConf)
	if err != nil {
		return 0, err
	}
	d.alsITMs = vcnl4040ALSITMs[(word&vcnl4040ALSITMask)>>6]
	return d.alsITMs, nil
}

// SetALSPersistence sets how many consecutive out-of-window ALS results raise
// the interrupt (ALS_PERS): 1, 2, 4 or 8.
func (d *VCNL4040Full) SetALSPersistence(count uint8) error {
	for i, c := range vcnl4040ALSPers {
		if c == count {
			return d.update(vcnl4040RegALSConf, vcnl4040ALSPersMask, uint16(i)<<2)
		}
	}
	return ErrVCNL4040Argument
}

// ALSEnable powers on the ALS (ALS_SD = 0).
func (d *VCNL4040Full) ALSEnable() error { return d.setBit(vcnl4040RegALSConf, vcnl4040ALSSD, false) }

// ALSDisable shuts down the ALS (ALS_SD = 1).
func (d *VCNL4040Full) ALSDisable() error { return d.setBit(vcnl4040RegALSConf, vcnl4040ALSSD, true) }

// SetALSThresholds sets the ALS interrupt window in counts (counts = lux / sensitivity).
func (d *VCNL4040Full) SetALSThresholds(low, high uint16) error {
	if err := d.writeWord(vcnl4040RegALSThdL, low); err != nil {
		return err
	}
	return d.writeWord(vcnl4040RegALSThdH, high)
}

// ALSThresholds reads the ALS interrupt window (low, high) in counts.
func (d *VCNL4040Full) ALSThresholds() (low, high uint16, err error) {
	if low, err = d.readWord(vcnl4040RegALSThdL); err != nil {
		return 0, 0, err
	}
	high, err = d.readWord(vcnl4040RegALSThdH)
	return low, high, err
}

// PSEnable powers on the PS (PS_SD = 0).
func (d *VCNL4040Full) PSEnable() error { return d.setBit(vcnl4040RegPSConf12, vcnl4040PSSD, false) }

// PSDisable shuts down the PS (PS_SD = 1).
func (d *VCNL4040Full) PSDisable() error { return d.setBit(vcnl4040RegPSConf12, vcnl4040PSSD, true) }

// SetPSResolution selects a 12- or 16-bit PS output (PS_HD); set it before the thresholds.
func (d *VCNL4040Full) SetPSResolution(bits uint8) error {
	if bits != 12 && bits != 16 {
		return ErrVCNL4040Argument
	}
	if err := d.setBit(vcnl4040RegPSConf12, vcnl4040PSHD, bits == 16); err != nil {
		return err
	}
	d.psBits = bits
	return nil
}

// SetPSDuty sets the IRED on/off duty ratio to 1/ratio (PS_DUTY): 40, 80, 160 or 320.
func (d *VCNL4040Full) SetPSDuty(ratio uint16) error {
	for i, r := range vcnl4040PSDuty {
		if r == ratio {
			return d.update(vcnl4040RegPSConf12, vcnl4040PSDutyMask, uint16(i)<<6)
		}
	}
	return ErrVCNL4040Argument
}

// SetPSIntegrationTime sets PS_IT in units of T: 1, 1.5, 2, 2.5, 3, 3.5, 4 or 8.
func (d *VCNL4040Full) SetPSIntegrationTime(t float32) error {
	for i, v := range vcnl4040PSIT {
		if v == t {
			return d.update(vcnl4040RegPSConf12, vcnl4040PSITMask, uint16(i)<<1)
		}
	}
	return ErrVCNL4040Argument
}

// SetPSPersistence sets how many consecutive PS hits raise the interrupt (PS_PERS): 1–4.
func (d *VCNL4040Full) SetPSPersistence(count uint8) error {
	if count < 1 || count > 4 {
		return ErrVCNL4040Argument
	}
	return d.update(vcnl4040RegPSConf12, vcnl4040PSPersMask, uint16(count-1)<<4)
}

// SetPSMultiPulse sets the IRED pulses per PS measurement (PS_MPS): 1, 2, 4 or 8.
func (d *VCNL4040Full) SetPSMultiPulse(count uint8) error {
	for i, c := range vcnl4040PSMPS {
		if c == count {
			return d.update(vcnl4040RegPSConf3MS, vcnl4040PSMPSMask, uint16(i)<<5)
		}
	}
	return ErrVCNL4040Argument
}

// SetLEDCurrent sets the IRED pulse current (LED_I): 50, 75, 100, 120, 140, 160, 180 or 200 mA.
func (d *VCNL4040Full) SetLEDCurrent(milliamperes uint8) error {
	for i, c := range vcnl4040LEDmA {
		if c == milliamperes {
			return d.update(vcnl4040RegPSConf3MS, vcnl4040LEDIMask, uint16(i)<<8)
		}
	}
	return ErrVCNL4040Argument
}

// SetPSThresholds sets the PS interrupt window in counts: low = PS_THDL
// (away), high = PS_THDH (close). Values above 4095 are rejected at 12 bit.
func (d *VCNL4040Full) SetPSThresholds(low, high uint16) error {
	limit := uint16(65535)
	if d.psBits == 12 {
		limit = 4095
	}
	if low > limit || high > limit {
		return ErrVCNL4040Argument
	}
	if err := d.writeWord(vcnl4040RegPSThdL, low); err != nil {
		return err
	}
	return d.writeWord(vcnl4040RegPSThdH, high)
}

// PSThresholds reads the PS interrupt window (low, high) in counts.
func (d *VCNL4040Full) PSThresholds() (low, high uint16, err error) {
	if low, err = d.readWord(vcnl4040RegPSThdL); err != nil {
		return 0, 0, err
	}
	high, err = d.readWord(vcnl4040RegPSThdH)
	return low, high, err
}

// SetPSCancellation sets the cancellation level subtracted from every PS
// result (PS_CANC); calibrate it with no target in front of the sensor.
func (d *VCNL4040Full) SetPSCancellation(level uint16) error {
	return d.writeWord(vcnl4040RegPSCanc, level)
}

// SetPSSunlightCancel enables or disables sunlight cancellation (PS_SC_EN).
func (d *VCNL4040Full) SetPSSunlightCancel(on bool) error {
	return d.setBit(vcnl4040RegPSConf3MS, vcnl4040PSSCEn, on)
}

// SetWhiteChannel enables or disables the white channel (WHITE_EN is active low: true writes 0).
func (d *VCNL4040Full) SetWhiteChannel(on bool) error {
	return d.setBit(vcnl4040RegPSConf3MS, vcnl4040WhiteEn, !on)
}

// SetPSSmartPersistence enables or disables smart persistence (PS_SMART_PERS).
func (d *VCNL4040Full) SetPSSmartPersistence(on bool) error {
	return d.setBit(vcnl4040RegPSConf3MS, vcnl4040PSSmartPers, on)
}

// SetPSActiveForce enables or disables active-force mode (PS_AF); the PS then
// measures only on TriggerPS.
func (d *VCNL4040Full) SetPSActiveForce(on bool) error {
	return d.setBit(vcnl4040RegPSConf3MS, vcnl4040PSAF, on)
}

// TriggerPS triggers one PS measurement in active-force mode: writes PS_TRIG
// (self-clearing), waits 20 ms and reads PS_DATA.
func (d *VCNL4040Full) TriggerPS() (uint16, error) {
	if err := d.setBit(vcnl4040RegPSConf3MS, vcnl4040PSTrig, true); err != nil {
		return 0, err
	}
	vcnl4040Sleep(vcnl4040TriggerWaitMs)
	return d.readWord(vcnl4040RegPSData)
}

// SetPSLogicOutput switches INT between interrupt and proximity logic output
// (PS_MS). In logic-output mode INT is low while a target is close and high
// once it is away; it cannot signal ALS interrupts then.
func (d *VCNL4040Full) SetPSLogicOutput(on bool) error {
	if err := d.setBit(vcnl4040RegPSConf3MS, vcnl4040PSMS, on); err != nil {
		return err
	}
	d.logicOutput = on
	return nil
}

// DeviceID reads the ID register (0x0186).
func (d *VCNL4040Full) DeviceID() (uint16, error) { return d.readWord(vcnl4040RegID) }

// Status reads and clears the interrupt flags: the INT_FLAG high byte
// (VCNL4040Source* bits and VCNL4040FlagProtection).
func (d *VCNL4040Full) Status() (uint8, error) {
	word, err := d.readWord(vcnl4040RegIntFlag)
	return uint8(word >> 8), err
}

func (d *VCNL4040Full) setSources(source uint8, on bool) error {
	if source == 0 || source&^(vcnl4040SourcesALS|vcnl4040SourcesPS) != 0 {
		return ErrVCNL4040Argument
	}
	if on && source&vcnl4040SourcesALS != 0 && d.logicOutput {
		return ErrVCNL4040LogicOutput
	}
	if source&vcnl4040SourcesALS != 0 {
		if err := d.setBit(vcnl4040RegALSConf, vcnl4040ALSIntEn, on); err != nil {
			return err
		}
	}
	var bits uint16
	if source&VCNL4040SourcePSClose != 0 {
		bits |= vcnl4040PSIntClose
	}
	if source&VCNL4040SourcePSAway != 0 {
		bits |= vcnl4040PSIntAway
	}
	if bits == 0 {
		return nil
	}
	if on {
		return d.update(vcnl4040RegPSConf12, bits, bits)
	}
	return d.update(vcnl4040RegPSConf12, bits, 0)
}

// EnableInterrupt enables interrupt sources (OR of VCNL4040Source*). Either
// ALS source sets ALS_INT_EN (both); the PS sources set the PS_INT bits.
// Returns ErrVCNL4040LogicOutput for ALS sources in logic-output mode.
func (d *VCNL4040Full) EnableInterrupt(source uint8) error { return d.setSources(source, true) }

// DisableInterrupt disables interrupt sources; either ALS source clears
// ALS_INT_EN (both).
func (d *VCNL4040Full) DisableInterrupt(source uint8) error { return d.setSources(source, false) }

// PollInterrupt reads and clears INT_FLAG and returns the pending flags (0 if none).
func (d *VCNL4040Full) PollInterrupt() (uint8, error) { return d.Status() }

// OnInterrupt subscribes callback, which receives the INT_FLAG byte returned
// by PollInterrupt. With the connection's InputPin (falling edge on INT) the
// handler runs on the edge; without one a polling goroutine runs it every 100 ms.
func (d *VCNL4040Full) OnInterrupt(callback func(flags uint8)) error {
	_ = d.OffInterrupt()
	d.mu.Lock()
	d.callback = callback
	pin := d.conn.IntPin()
	if pin == nil {
		poll := connection.NewPollingInputPin(vcnl4040PollPeriod)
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
func (d *VCNL4040Full) OffInterrupt() error {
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
func (d *VCNL4040Full) handleInterrupt() {
	flags, err := d.PollInterrupt()
	if err != nil || flags == 0 {
		return
	}
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if cb != nil {
		cb(flags)
	}
}
