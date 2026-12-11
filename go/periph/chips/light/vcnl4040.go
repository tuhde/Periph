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
//
// The VCNL4040 shares its register protocol with the VCNL4200 and reuses that
// driver (vcnl4200.go) with its own register addresses, value tables and
// defaults; only sunlight cancellation and the white-channel switch are
// VCNL4040-specific.

package light

import (
	"errors"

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
)

const vcnl4040WhiteEn uint16 = 0x8000 // PS_MS high byte, active low: 0 = white channel enabled

var (
	vcnl4040ALSITMs   = [4]uint16{80, 160, 320, 640}
	vcnl4040ALSSens   = [4]float32{0.1, 0.05, 0.025, 0.0125}
	vcnl4040PSIT      = [8]float32{1, 1.5, 2, 2.5, 3, 3.5, 4, 8}
	vcnl4040WaitScale = 1.0 // multiplier for every wait; unit tests set it to 0
)

// ErrVCNL4040ID is returned when the ID register does not read 0x0186.
var ErrVCNL4040ID = errors.New("vcnl4040: unexpected device ID")

// ErrVCNL4040Argument is returned for an out-of-range argument.
var ErrVCNL4040Argument = errors.New("vcnl4040: argument out of range")

// ErrVCNL4040LogicOutput is returned when ALS interrupts are requested while
// the logic-output mode is on.
var ErrVCNL4040LogicOutput = errors.New("vcnl4040: ALS interrupts unavailable in logic-output mode")

var vcnl4040Chip = &vcnl4x00Chip{
	deviceID: VCNL4040DeviceID, deviceIDMask: 0xFFFF,
	regIntFlag: 0x0B, regID: 0x0C,
	// Minimal defaults: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA.
	defaults: [3]uint16{0x0000, 0x0880, 0x8000},
	alsITMs:  vcnl4040ALSITMs, alsSens: vcnl4040ALSSens,
	psDuty: [4]uint16{40, 80, 160, 320}, psIT: vcnl4040PSIT[:], psMS: 0x4000,
	initWaitMs:    100, // first ALS result after power-on (80 ms + margin)
	triggerWaitMs: 20,  // one active-force cycle; the datasheet gives no bound
	waitScale:     &vcnl4040WaitScale,
	errID:         ErrVCNL4040ID, errArgument: ErrVCNL4040Argument, errLogicOutput: ErrVCNL4040LogicOutput,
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
type VCNL4040Minimal = VCNL4200Minimal

// NewVCNL4040Minimal checks ID = 0x0186 (ErrVCNL4040ID otherwise), writes
// ALS_CONF ← 0x0000, PS_CONF1/2 ← 0x0880 and PS_CONF3/PS_MS ← 0x8000 (ALS
// 80 ms on; PS 16 bit, duty 1/160, 1T, 50 mA on; white channel off) and waits
// 100 ms for the first ALS result.
func NewVCNL4040Minimal(conn connection.RegisterConnection) (*VCNL4040Minimal, error) {
	return newVCNL4x00Minimal(conn, vcnl4040Chip)
}

// VCNL4040Full extends VCNL4040Minimal with the raw ALS and white channels,
// ALS and PS configuration, thresholds, cancellation, active-force and
// logic-output modes, power control, status and interrupt delivery.
type VCNL4040Full struct {
	VCNL4040Minimal
	vcnl4x00Full
}

// NewVCNL4040Full runs the Minimal initialization sequence (see NewVCNL4040Minimal).
func NewVCNL4040Full(conn connection.RegisterConnection) (*VCNL4040Full, error) {
	m, err := NewVCNL4040Minimal(conn)
	if err != nil {
		return nil, err
	}
	f := &VCNL4040Full{VCNL4040Minimal: *m}
	f.vcnl4x00Full.VCNL4200Minimal = &f.VCNL4040Minimal
	return f, nil
}

// SetPSSunlightCancel enables or disables sunlight cancellation (PS_SC_EN).
func (d *VCNL4040Full) SetPSSunlightCancel(on bool) error {
	return d.setBit(vcnl4200RegPSConf3MS, vcnl4200PSSCEn, on)
}

// SetWhiteChannel enables or disables the white channel (WHITE_EN is active low: true writes 0).
func (d *VCNL4040Full) SetWhiteChannel(on bool) error {
	return d.setBit(vcnl4200RegPSConf3MS, vcnl4040WhiteEn, !on)
}
