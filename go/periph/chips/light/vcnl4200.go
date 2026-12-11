// VCNL4200 — long-distance proximity and ambient light sensor (Vishay Semiconductors).
//
// Combines a long-distance proximity sensor (PS, 12- or 16-bit output,
// external 940 nm IRED driven by the on-chip current sink at 50–200 mA,
// cancellation, sunlight cancellation and protection, smart persistence,
// multi-pulse, active-force mode), a 16-bit ambient-light sensor (ALS,
// 0.003–0.024 lx/count) and a white channel. ALS and PS share the
// open-drain INT pin with independent thresholds; a logic-output mode turns
// INT into a close/away output. The I²C address is fixed at 0x51.
//
// Every command code selects a 16-bit register transferred low byte first;
// the low and high byte of 0x00, 0x03 and 0x04 hold unrelated settings, so
// every field change reads the whole word, modifies the field and writes it
// back (the reserved high byte of 0x00 stays at 0x01).

package light

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// VCNL4200I2CAddress is the fixed 7-bit I²C address.
const VCNL4200I2CAddress uint8 = 0x51

// VCNL4200DeviceID is the value of the ID register after VCNL4200DeviceIDMask.
const VCNL4200DeviceID uint16 = 0x1058

// VCNL4200DeviceIDMask drops the version code (ID_H bits 3:0) before the check.
const VCNL4200DeviceIDMask uint16 = 0xF0FF

// Interrupt sources and flags (INT_FLAG high-byte bits).
const (
	VCNL4200SourcePSAway        uint8 = 0x01 // PS dropped below PS_THDL
	VCNL4200SourcePSClose       uint8 = 0x02 // PS rose above PS_THDH
	VCNL4200SourceALSHigh       uint8 = 0x10 // ALS above ALS_THDH
	VCNL4200SourceALSLow        uint8 = 0x20 // ALS below ALS_THDL
	VCNL4200FlagSunlightProtect uint8 = 0x40 // PS entered sunlight protection
	VCNL4200FlagPSSaturated     uint8 = 0x80 // PS code saturated
	vcnl4200SourcesALS                = VCNL4200SourceALSHigh | VCNL4200SourceALSLow
	vcnl4200SourcesPS                 = VCNL4200SourcePSAway | VCNL4200SourcePSClose
)

const (
	vcnl4200RegALSConf   uint8 = 0x00
	vcnl4200RegALSThdH   uint8 = 0x01
	vcnl4200RegALSThdL   uint8 = 0x02
	vcnl4200RegPSConf12  uint8 = 0x03
	vcnl4200RegPSConf3MS uint8 = 0x04
	vcnl4200RegPSCanc    uint8 = 0x05
	vcnl4200RegPSThdL    uint8 = 0x06
	vcnl4200RegPSThdH    uint8 = 0x07
	vcnl4200RegPSData    uint8 = 0x08
	vcnl4200RegALSData   uint8 = 0x09
	vcnl4200RegWhiteData uint8 = 0x0A
	vcnl4200RegIntFlag   uint8 = 0x0D
	vcnl4200RegID        uint8 = 0x0E

	vcnl4200ALSITMask   uint16 = 0x00C0
	vcnl4200ALSIntSw    uint16 = 0x0020
	vcnl4200ALSPersMask uint16 = 0x000C
	vcnl4200ALSIntEn    uint16 = 0x0002
	vcnl4200ALSSD       uint16 = 0x0001
	vcnl4200PSDutyMask  uint16 = 0x00C0
	vcnl4200PSPersMask  uint16 = 0x0030
	vcnl4200PSITMask    uint16 = 0x000E
	vcnl4200PSSD        uint16 = 0x0001
	vcnl4200PSHD        uint16 = 0x0800
	vcnl4200PSIntClose  uint16 = 0x0100
	vcnl4200PSIntAway   uint16 = 0x0200
	vcnl4200PSMPSMask   uint16 = 0x0060
	vcnl4200PSSmartPers uint16 = 0x0010
	vcnl4200PSAF        uint16 = 0x0008
	vcnl4200PSTrig      uint16 = 0x0004
	vcnl4200PSSCAdv     uint16 = 0x0002
	vcnl4200PSSCEn      uint16 = 0x0001
	vcnl4200PSMS        uint16 = 0x2000
	vcnl4200PSSP        uint16 = 0x1000
	vcnl4200PSSPO       uint16 = 0x0800
	vcnl4200LEDIMask    uint16 = 0x0700

	// Minimal defaults: ALS 50 ms on (reserved high byte 0x01); PS duty 1/160,
	// 1T, on, 16 bit; 50 mA.
	vcnl4200DefaultALSConf   uint16 = 0x0100
	vcnl4200DefaultPSConf12  uint16 = 0x0800
	vcnl4200DefaultPSConf3MS uint16 = 0x0000

	vcnl4200InitWaitMs    = 60 // first ALS result after power-on (50 ms + margin)
	vcnl4200TriggerWaitMs = 30 // one active-force cycle; no datasheet bound, covers 9T x 8 pulses
	vcnl4200PollPeriod    = 100 * time.Millisecond
)

var (
	vcnl4200ALSITMs   = [4]uint16{50, 100, 200, 400}
	vcnl4200ALSSens   = [4]float32{0.024, 0.012, 0.006, 0.003}
	vcnl4200ALSRange  = [4]float32{1573, 786, 393, 197}
	vcnl4200ALSPers   = [4]uint8{1, 2, 4, 8}
	vcnl4200PSDuty    = [4]uint16{160, 320, 640, 1280}
	vcnl4200PSIT      = [6]float32{1, 1.5, 2, 4, 8, 9}
	vcnl4200PSMPS     = [4]uint8{1, 2, 4, 8}
	vcnl4200LEDmA     = [8]uint8{50, 75, 100, 120, 140, 160, 180, 200}
	vcnl4200WaitScale = 1.0 // multiplier for every wait; unit tests set it to 0
)

// ErrVCNL4200ID is returned when the ID register does not read 0x1058 (mask 0xF0FF).
var ErrVCNL4200ID = errors.New("vcnl4200: unexpected device ID")

// ErrVCNL4200Argument is returned for an out-of-range argument.
var ErrVCNL4200Argument = errors.New("vcnl4200: argument out of range")

// ErrVCNL4200LogicOutput is returned when ALS interrupts are requested while
// the logic-output mode is on.
var ErrVCNL4200LogicOutput = errors.New("vcnl4200: ALS interrupts unavailable in logic-output mode")

// vcnl4x00Chip holds what differs between the VCNL4200 and the VCNL4040
// (vcnl4040.go), which otherwise share this driver.
type vcnl4x00Chip struct {
	deviceID, deviceIDMask uint16
	regIntFlag, regID      uint8
	defaults               [3]uint16 // ALS_CONF, PS_CONF1/2, PS_CONF3/PS_MS
	alsITMs                [4]uint16
	alsSens                [4]float32
	psDuty                 [4]uint16
	psIT                   []float32
	psMS                   uint16
	initWaitMs             int
	triggerWaitMs          int
	waitScale              *float64 // the chip's wait multiplier; unit tests set it to 0
	errID                  error
	errArgument            error
	errLogicOutput         error
}

var vcnl4200Chip = &vcnl4x00Chip{
	deviceID: VCNL4200DeviceID, deviceIDMask: VCNL4200DeviceIDMask,
	regIntFlag: vcnl4200RegIntFlag, regID: vcnl4200RegID,
	defaults: [3]uint16{vcnl4200DefaultALSConf, vcnl4200DefaultPSConf12, vcnl4200DefaultPSConf3MS},
	alsITMs:  vcnl4200ALSITMs, alsSens: vcnl4200ALSSens,
	psDuty: vcnl4200PSDuty, psIT: vcnl4200PSIT[:], psMS: vcnl4200PSMS,
	initWaitMs: vcnl4200InitWaitMs, triggerWaitMs: vcnl4200TriggerWaitMs,
	waitScale: &vcnl4200WaitScale,
	errID:     ErrVCNL4200ID, errArgument: ErrVCNL4200Argument, errLogicOutput: ErrVCNL4200LogicOutput,
}

func (c *vcnl4x00Chip) sleep(ms int) {
	if d := time.Duration(float64(ms) * *c.waitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

// VCNL4200ALSSensitivity returns the ALS resolution in lx per count of an
// integration time (50, 100, 200 or 400 ms), or ErrVCNL4200Argument.
func VCNL4200ALSSensitivity(milliseconds uint16) (float32, error) {
	for i, ms := range vcnl4200ALSITMs {
		if ms == milliseconds {
			return vcnl4200ALSSens[i], nil
		}
	}
	return 0, ErrVCNL4200Argument
}

// VCNL4200ALSMaxRange returns the maximum ALS detection range in lx of an
// integration time (datasheet values 1573, 786, 393, 197), or ErrVCNL4200Argument.
func VCNL4200ALSMaxRange(milliseconds uint16) (float32, error) {
	for i, ms := range vcnl4200ALSITMs {
		if ms == milliseconds {
			return vcnl4200ALSRange[i], nil
		}
	}
	return 0, ErrVCNL4200Argument
}

// VCNL4200Minimal is the minimal VCNL4200 interface: proximity and lux with
// the Minimal defaults.
type VCNL4200Minimal struct {
	conn    connection.RegisterConnection
	chip    *vcnl4x00Chip
	alsITMs uint16
	psBits  uint8
}

// NewVCNL4200Minimal checks ID & 0xF0FF = 0x1058 (ErrVCNL4200ID otherwise),
// writes ALS_CONF ← 0x0100, PS_CONF1/2 ← 0x0800 and PS_CONF3/PS_MS ← 0x0000
// (ALS 50 ms on; PS 16 bit, duty 1/160, 1T, 50 mA on) and waits 60 ms for the
// first ALS result.
func NewVCNL4200Minimal(conn connection.RegisterConnection) (*VCNL4200Minimal, error) {
	return newVCNL4x00Minimal(conn, vcnl4200Chip)
}

func newVCNL4x00Minimal(conn connection.RegisterConnection, chip *vcnl4x00Chip) (*VCNL4200Minimal, error) {
	d := &VCNL4200Minimal{conn: conn, chip: chip, alsITMs: chip.alsITMs[0], psBits: 16}
	id, err := d.readWord(chip.regID)
	if err != nil {
		return nil, err
	}
	if id&chip.deviceIDMask != chip.deviceID {
		return nil, chip.errID
	}
	for i, reg := range [3]uint8{vcnl4200RegALSConf, vcnl4200RegPSConf12, vcnl4200RegPSConf3MS} {
		if err := d.writeWord(reg, chip.defaults[i]); err != nil {
			return nil, err
		}
	}
	chip.sleep(chip.initWaitMs)
	return d, nil
}

func (d *VCNL4200Minimal) readWord(cmd uint8) (uint16, error) {
	buf, err := d.conn.ReadReg(uint32(cmd), 2)
	if err != nil {
		return 0, err
	}
	return uint16(buf[0]) | uint16(buf[1])<<8, nil
}

func (d *VCNL4200Minimal) writeWord(cmd uint8, value uint16) error {
	return d.conn.WriteReg(uint32(cmd), []byte{byte(value), byte(value >> 8)})
}

// ReadProximity reads PS_DATA: proximity counts (0–65535, 0–4095 at 12 bit);
// larger = closer.
func (d *VCNL4200Minimal) ReadProximity() (uint16, error) { return d.readWord(vcnl4200RegPSData) }

// ReadLux reads the ambient light in lx: ALS_DATA × the sensitivity of the
// current integration time (0.024 lx/count at the 50 ms default).
func (d *VCNL4200Minimal) ReadLux() (float32, error) {
	counts, err := d.readWord(vcnl4200RegALSData)
	if err != nil {
		return 0, err
	}
	for i, ms := range d.chip.alsITMs {
		if ms == d.alsITMs {
			return float32(counts) * d.chip.alsSens[i], nil
		}
	}
	return 0, d.chip.errArgument
}

// vcnl4x00Full is the full interface shared by VCNL4200Full and VCNL4040Full.
type vcnl4x00Full struct {
	*VCNL4200Minimal
	logicOutput bool
	mu          sync.Mutex
	callback    func(flags uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// VCNL4200Full extends VCNL4200Minimal with the raw ALS and white channels,
// ALS and PS configuration, thresholds, cancellation, active-force and
// logic-output modes, power control, status and interrupt delivery.
type VCNL4200Full struct {
	VCNL4200Minimal
	vcnl4x00Full
}

// NewVCNL4200Full runs the Minimal initialization sequence (see NewVCNL4200Minimal).
func NewVCNL4200Full(conn connection.RegisterConnection) (*VCNL4200Full, error) {
	m, err := NewVCNL4200Minimal(conn)
	if err != nil {
		return nil, err
	}
	f := &VCNL4200Full{VCNL4200Minimal: *m}
	f.vcnl4x00Full.VCNL4200Minimal = &f.VCNL4200Minimal
	return f, nil
}

func (d *vcnl4x00Full) update(cmd uint8, mask, value uint16) error {
	word, err := d.readWord(cmd)
	if err != nil {
		return err
	}
	return d.writeWord(cmd, (word&^mask)|(value&mask))
}

func (d *vcnl4x00Full) setBit(cmd uint8, bit uint16, on bool) error {
	if on {
		return d.update(cmd, bit, bit)
	}
	return d.update(cmd, bit, 0)
}

// ReadALS reads the raw ALS output (ALS_DATA, 0–65535 counts).
func (d *vcnl4x00Full) ReadALS() (uint16, error) { return d.readWord(vcnl4200RegALSData) }

// ReadWhite reads the raw white-channel output (WHITE_DATA, 0–65535 counts).
func (d *vcnl4x00Full) ReadWhite() (uint16, error) { return d.readWord(vcnl4200RegWhiteData) }

// SetALSIntegrationTime sets ALS_IT: 50, 100, 200 or 400 ms.
func (d *vcnl4x00Full) SetALSIntegrationTime(milliseconds uint16) error {
	for i, ms := range d.chip.alsITMs {
		if ms == milliseconds {
			if err := d.update(vcnl4200RegALSConf, vcnl4200ALSITMask, uint16(i)<<6); err != nil {
				return err
			}
			d.alsITMs = milliseconds
			return nil
		}
	}
	return d.chip.errArgument
}

// ALSIntegrationTime reads ALS_IT back in ms (50, 100, 200 or 400).
func (d *vcnl4x00Full) ALSIntegrationTime() (uint16, error) {
	word, err := d.readWord(vcnl4200RegALSConf)
	if err != nil {
		return 0, err
	}
	d.alsITMs = d.chip.alsITMs[(word&vcnl4200ALSITMask)>>6]
	return d.alsITMs, nil
}

// SetALSPersistence sets how many consecutive out-of-window ALS results raise
// the interrupt (ALS_PERS): 1, 2, 4 or 8.
func (d *vcnl4x00Full) SetALSPersistence(count uint8) error {
	for i, c := range vcnl4200ALSPers {
		if c == count {
			return d.update(vcnl4200RegALSConf, vcnl4200ALSPersMask, uint16(i)<<2)
		}
	}
	return d.chip.errArgument
}

// ALSEnable powers on the ALS (ALS_SD = 0).
func (d *vcnl4x00Full) ALSEnable() error { return d.setBit(vcnl4200RegALSConf, vcnl4200ALSSD, false) }

// ALSDisable shuts down the ALS (ALS_SD = 1).
func (d *vcnl4x00Full) ALSDisable() error { return d.setBit(vcnl4200RegALSConf, vcnl4200ALSSD, true) }

// SetALSThresholds sets the ALS interrupt window in counts (counts = lux / sensitivity).
func (d *vcnl4x00Full) SetALSThresholds(low, high uint16) error {
	if err := d.writeWord(vcnl4200RegALSThdL, low); err != nil {
		return err
	}
	return d.writeWord(vcnl4200RegALSThdH, high)
}

// ALSThresholds reads the ALS interrupt window (low, high) in counts.
func (d *vcnl4x00Full) ALSThresholds() (low, high uint16, err error) {
	if low, err = d.readWord(vcnl4200RegALSThdL); err != nil {
		return 0, 0, err
	}
	high, err = d.readWord(vcnl4200RegALSThdH)
	return low, high, err
}

// PSEnable powers on the PS (PS_SD = 0).
func (d *vcnl4x00Full) PSEnable() error { return d.setBit(vcnl4200RegPSConf12, vcnl4200PSSD, false) }

// PSDisable shuts down the PS (PS_SD = 1).
func (d *vcnl4x00Full) PSDisable() error { return d.setBit(vcnl4200RegPSConf12, vcnl4200PSSD, true) }

// SetPSResolution selects a 12- or 16-bit PS output (PS_HD); set it before the thresholds.
func (d *vcnl4x00Full) SetPSResolution(bits uint8) error {
	if bits != 12 && bits != 16 {
		return d.chip.errArgument
	}
	if err := d.setBit(vcnl4200RegPSConf12, vcnl4200PSHD, bits == 16); err != nil {
		return err
	}
	d.psBits = bits
	return nil
}

// SetPSDuty sets the IRED on/off duty ratio to 1/ratio (PS_DUTY): 160, 320, 640 or 1280.
func (d *vcnl4x00Full) SetPSDuty(ratio uint16) error {
	for i, r := range d.chip.psDuty {
		if r == ratio {
			return d.update(vcnl4200RegPSConf12, vcnl4200PSDutyMask, uint16(i)<<6)
		}
	}
	return d.chip.errArgument
}

// SetPSIntegrationTime sets PS_IT in units of T: 1, 1.5, 2, 4, 8 or 9.
func (d *vcnl4x00Full) SetPSIntegrationTime(t float32) error {
	for i, v := range d.chip.psIT {
		if v == t {
			return d.update(vcnl4200RegPSConf12, vcnl4200PSITMask, uint16(i)<<1)
		}
	}
	return d.chip.errArgument
}

// SetPSPersistence sets how many consecutive PS hits raise the interrupt (PS_PERS): 1–4.
func (d *vcnl4x00Full) SetPSPersistence(count uint8) error {
	if count < 1 || count > 4 {
		return d.chip.errArgument
	}
	return d.update(vcnl4200RegPSConf12, vcnl4200PSPersMask, uint16(count-1)<<4)
}

// SetPSMultiPulse sets the IRED pulses per PS measurement (PS_MPS): 1, 2, 4 or 8.
func (d *vcnl4x00Full) SetPSMultiPulse(count uint8) error {
	for i, c := range vcnl4200PSMPS {
		if c == count {
			return d.update(vcnl4200RegPSConf3MS, vcnl4200PSMPSMask, uint16(i)<<5)
		}
	}
	return d.chip.errArgument
}

// SetLEDCurrent sets the IRED pulse current (LED_I): 50, 75, 100, 120, 140, 160, 180 or 200 mA.
func (d *vcnl4x00Full) SetLEDCurrent(milliamperes uint8) error {
	for i, c := range vcnl4200LEDmA {
		if c == milliamperes {
			return d.update(vcnl4200RegPSConf3MS, vcnl4200LEDIMask, uint16(i)<<8)
		}
	}
	return d.chip.errArgument
}

// SetPSThresholds sets the PS interrupt window in counts: low = PS_THDL
// (away), high = PS_THDH (close). Values above 4095 are rejected at 12 bit.
func (d *vcnl4x00Full) SetPSThresholds(low, high uint16) error {
	limit := uint16(65535)
	if d.psBits == 12 {
		limit = 4095
	}
	if low > limit || high > limit {
		return d.chip.errArgument
	}
	if err := d.writeWord(vcnl4200RegPSThdL, low); err != nil {
		return err
	}
	return d.writeWord(vcnl4200RegPSThdH, high)
}

// PSThresholds reads the PS interrupt window (low, high) in counts.
func (d *vcnl4x00Full) PSThresholds() (low, high uint16, err error) {
	if low, err = d.readWord(vcnl4200RegPSThdL); err != nil {
		return 0, 0, err
	}
	high, err = d.readWord(vcnl4200RegPSThdH)
	return low, high, err
}

// SetPSCancellation sets the cancellation level subtracted from every PS
// result (PS_CANC); calibrate it with no target in front of the sensor.
func (d *vcnl4x00Full) SetPSCancellation(level uint16) error {
	return d.writeWord(vcnl4200RegPSCanc, level)
}

// SetPSSmartPersistence enables or disables smart persistence (PS_SMART_PERS).
func (d *vcnl4x00Full) SetPSSmartPersistence(on bool) error {
	return d.setBit(vcnl4200RegPSConf3MS, vcnl4200PSSmartPers, on)
}

// SetPSActiveForce enables or disables active-force mode (PS_AF); the PS then
// measures only on TriggerPS.
func (d *vcnl4x00Full) SetPSActiveForce(on bool) error {
	return d.setBit(vcnl4200RegPSConf3MS, vcnl4200PSAF, on)
}

// TriggerPS triggers one PS measurement in active-force mode: writes PS_TRIG
// (self-clearing), waits 30 ms and reads PS_DATA.
func (d *vcnl4x00Full) TriggerPS() (uint16, error) {
	if err := d.setBit(vcnl4200RegPSConf3MS, vcnl4200PSTrig, true); err != nil {
		return 0, err
	}
	d.chip.sleep(d.chip.triggerWaitMs)
	return d.readWord(vcnl4200RegPSData)
}

// SetPSLogicOutput switches INT between interrupt and proximity logic output
// (PS_MS). In logic-output mode INT is low while a target is close and high
// once it is away; it cannot signal ALS interrupts then.
func (d *vcnl4x00Full) SetPSLogicOutput(on bool) error {
	if err := d.setBit(vcnl4200RegPSConf3MS, d.chip.psMS, on); err != nil {
		return err
	}
	d.logicOutput = on
	return nil
}

// DeviceID reads the ID register (0x1058; bits 11:8 hold the version code).
func (d *vcnl4x00Full) DeviceID() (uint16, error) { return d.readWord(d.chip.regID) }

// Status reads and clears the interrupt flags: the INT_FLAG high byte
// (VCNL4200Source* and VCNL4200Flag* bits).
func (d *vcnl4x00Full) Status() (uint8, error) {
	word, err := d.readWord(d.chip.regIntFlag)
	return uint8(word >> 8), err
}

func (d *vcnl4x00Full) setSources(source uint8, on bool) error {
	if source == 0 || source&^(vcnl4200SourcesALS|vcnl4200SourcesPS) != 0 {
		return d.chip.errArgument
	}
	if on && source&vcnl4200SourcesALS != 0 && d.logicOutput {
		return d.chip.errLogicOutput
	}
	if source&vcnl4200SourcesALS != 0 {
		if err := d.setBit(vcnl4200RegALSConf, vcnl4200ALSIntEn, on); err != nil {
			return err
		}
	}
	var bits uint16
	if source&VCNL4200SourcePSClose != 0 {
		bits |= vcnl4200PSIntClose
	}
	if source&VCNL4200SourcePSAway != 0 {
		bits |= vcnl4200PSIntAway
	}
	if bits == 0 {
		return nil
	}
	if on {
		return d.update(vcnl4200RegPSConf12, bits, bits)
	}
	return d.update(vcnl4200RegPSConf12, bits, 0)
}

// EnableInterrupt enables interrupt sources (OR of VCNL4200Source*). Either
// ALS source sets ALS_INT_EN (both); the PS sources set the PS_INT bits.
// Returns ErrVCNL4200LogicOutput for ALS sources in logic-output mode.
func (d *vcnl4x00Full) EnableInterrupt(source uint8) error { return d.setSources(source, true) }

// DisableInterrupt disables interrupt sources; either ALS source clears
// ALS_INT_EN (both).
func (d *vcnl4x00Full) DisableInterrupt(source uint8) error { return d.setSources(source, false) }

// PollInterrupt reads and clears INT_FLAG and returns the pending flags (0 if none).
func (d *vcnl4x00Full) PollInterrupt() (uint8, error) { return d.Status() }

// OnInterrupt subscribes callback, which receives the INT_FLAG byte returned
// by PollInterrupt. With the connection's InputPin (falling edge on INT) the
// handler runs on the edge; without one a polling goroutine runs it every 100 ms.
func (d *vcnl4x00Full) OnInterrupt(callback func(flags uint8)) error {
	_ = d.OffInterrupt()
	d.mu.Lock()
	d.callback = callback
	pin := d.conn.IntPin()
	if pin == nil {
		poll := connection.NewPollingInputPin(vcnl4200PollPeriod)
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
func (d *vcnl4x00Full) OffInterrupt() error {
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
func (d *vcnl4x00Full) handleInterrupt() {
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

// SetALSInterruptChannel selects the channel that drives the ALS interrupt
// (ALS_INT_SWITCH): true = white channel, false = ALS channel.
func (d *VCNL4200Full) SetALSInterruptChannel(white bool) error {
	return d.setBit(vcnl4200RegALSConf, vcnl4200ALSIntSw, white)
}

// SetPSSunlight configures sunlight cancellation and protection in one
// write: cancel = PS_SC_EN, doubleImmunity = PS_SC_ADV (2 × typical
// immunity), capability1_5x = PS_SP (1.5 × typical capability), outputFF =
// PS_SPO (PS output 0xFF instead of 0x00 in sunlight protection).
func (d *VCNL4200Full) SetPSSunlight(cancel, doubleImmunity, capability1_5x, outputFF bool) error {
	var bits uint16
	if cancel {
		bits |= vcnl4200PSSCEn
	}
	if doubleImmunity {
		bits |= vcnl4200PSSCAdv
	}
	if capability1_5x {
		bits |= vcnl4200PSSP
	}
	if outputFF {
		bits |= vcnl4200PSSPO
	}
	return d.update(vcnl4200RegPSConf3MS, vcnl4200PSSCEn|vcnl4200PSSCAdv|vcnl4200PSSP|vcnl4200PSSPO, bits)
}
