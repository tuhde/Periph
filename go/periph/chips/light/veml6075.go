// VEML6075 — UVA and UVB light sensor (Vishay Semiconductors).
//
// Measures ultraviolet light in two bands — UVA (peak 365 nm) and UVB (peak
// 330 nm) — as 16-bit counts, plus two compensation channels (UVcomp1 for the
// visible, UVcomp2 for the infrared response) used to subtract the visible/IR
// contribution from the UV index. Integration time 50–800 ms, a high-dynamic
// setting, active-force (one-shot) mode and shutdown. There is no interrupt
// output. The I²C address is fixed at 0x10.
//
// Every command code selects a 16-bit register transferred low byte first.
// Only the low byte of UV_CONF (0x00) holds settings; bit 7 and the high byte
// are reserved and always written as 0.
//
// UV index (Vishay application note 84339):
//
//	uvaComp = uva − a·uvcomp1 − b·uvcomp2
//	uvbComp = uvb − c·uvcomp1 − d·uvcomp2
//	uvIndex = (uvaComp·uvaResponse + uvbComp·uvbResponse) / 2
//
// The default coefficients (a 2.22, b 1.33, c 2.95, d 1.74, uvaResponse
// 0.001461, uvbResponse 0.002591) apply to the open-air sensor at 100 ms and
// the normal dynamic setting; the responses are scaled by 100 / integration
// time. The high-dynamic setting is not compensated.

package light

import (
	"errors"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// VEML6075I2CAddress is the fixed 7-bit I²C address.
const VEML6075I2CAddress uint8 = 0x10

// VEML6075DeviceID is the ID register value under VEML6075DeviceIDMask.
const VEML6075DeviceID uint16 = 0x0026

// VEML6075DeviceIDMask is applied to the ID register before the comparison.
const VEML6075DeviceIDMask uint16 = 0x0FFF

const (
	veml6075RegUVConf      uint8 = 0x00
	veml6075RegUVAData     uint8 = 0x07
	veml6075RegUVBData     uint8 = 0x09
	veml6075RegUVComp1Data uint8 = 0x0A
	veml6075RegUVComp2Data uint8 = 0x0B
	veml6075RegID          uint8 = 0x0C

	veml6075UVITMask uint16 = 0x0070
	veml6075HD       uint16 = 0x0008
	veml6075UVTrig   uint16 = 0x0004
	veml6075UVAF     uint16 = 0x0002
	veml6075SD       uint16 = 0x0001
	veml6075ConfMask uint16 = 0x007F

	// Minimal default: 100 ms integration, normal dynamic, continuous, powered on.
	veml6075DefaultUVConf uint16 = 0x0010

	veml6075ResponseITMs     = 100.0
	veml6075UVAResponsivity  = 0.93 // counts per µW/cm² at 50 ms
	veml6075UVBResponsivity  = 2.1  // counts per µW/cm² at 50 ms
	veml6075ResponsivityITMs = 50.0
	veml6075UWcm2ToWm2       = 0.01 // 1 µW/cm² = 0.01 W/m²
)

var (
	veml6075ITMs      = [5]uint16{50, 100, 200, 400, 800}
	veml6075WaitScale = 1.0 // multiplier for every wait; unit tests set it to 0
)

// ErrVEML6075ID is returned when the ID register (mask 0x0FFF) does not read 0x0026.
var ErrVEML6075ID = errors.New("veml6075: unexpected device ID")

// ErrVEML6075Argument is returned for an out-of-range argument.
var ErrVEML6075Argument = errors.New("veml6075: argument out of range")

// ErrVEML6075ReservedIT is returned when UV_IT holds a reserved code.
var ErrVEML6075ReservedIT = errors.New("veml6075: UV_IT holds a reserved code")

// VEML6075Reading is the result of VEML6075Minimal.Read.
type VEML6075Reading struct {
	UVA     uint16  // raw UVA counts (0–65535)
	UVB     uint16  // raw UVB counts (0–65535)
	UVIndex float32 // compensated, dimensionless UV index
}

// VEML6075Channels holds the four raw data channels in counts.
type VEML6075Channels struct {
	UVA     uint16 // UVA_DATA (peak 365 nm)
	UVB     uint16 // UVB_DATA (peak 330 nm)
	UVComp1 uint16 // UVCOMP1_DATA, visible response
	UVComp2 uint16 // UVCOMP2_DATA, infrared response
}

// VEML6075Coefficients holds the UV-index coefficients (see the package
// documentation of this file).
type VEML6075Coefficients struct {
	A, B, C, D  float32 // UVcomp1/UVcomp2 weights of the UVA (A, B) and UVB (C, D) compensation
	UVAResponse float32 // UV index per compensated UVA count at 100 ms
	UVBResponse float32 // UV index per compensated UVB count at 100 ms
}

// VEML6075DefaultCoefficients are the open-air coefficients of application note 84339.
var VEML6075DefaultCoefficients = VEML6075Coefficients{
	A: 2.22, B: 1.33, C: 2.95, D: 1.74, UVAResponse: 0.001461, UVBResponse: 0.002591,
}

func veml6075Sleep(ms uint16) {
	// One integration time plus a 10 % margin for the internal oscillator.
	wait := float64(ms) + float64(ms/10)
	if d := time.Duration(wait * veml6075WaitScale * float64(time.Millisecond)); d > 0 {
		time.Sleep(d)
	}
}

// VEML6075Minimal is the minimal VEML6075 interface: UVA, UVB and the UV
// index with the Minimal defaults.
type VEML6075Minimal struct {
	conn connection.RegisterConnection
	itMs uint16
	coef VEML6075Coefficients
}

// NewVEML6075Minimal checks ID & 0x0FFF = 0x0026 (ErrVEML6075ID otherwise),
// writes UV_CONF ← 0x0010 (100 ms, normal dynamic, continuous, powered on)
// and waits 110 ms for the first measurement.
func NewVEML6075Minimal(conn connection.RegisterConnection) (*VEML6075Minimal, error) {
	d := &VEML6075Minimal{conn: conn, itMs: 100, coef: VEML6075DefaultCoefficients}
	id, err := d.readWord(veml6075RegID)
	if err != nil {
		return nil, err
	}
	if id&VEML6075DeviceIDMask != VEML6075DeviceID {
		return nil, ErrVEML6075ID
	}
	if err := d.writeWord(veml6075RegUVConf, veml6075DefaultUVConf); err != nil {
		return nil, err
	}
	veml6075Sleep(d.itMs)
	return d, nil
}

func (d *VEML6075Minimal) readWord(cmd uint8) (uint16, error) {
	buf, err := d.conn.ReadReg(uint32(cmd), 2)
	if err != nil {
		return 0, err
	}
	return uint16(buf[0]) | uint16(buf[1])<<8, nil
}

func (d *VEML6075Minimal) writeWord(cmd uint8, value uint16) error {
	return d.conn.WriteReg(uint32(cmd), []byte{byte(value), byte(value >> 8)})
}

func (d *VEML6075Minimal) readChannels() (VEML6075Channels, error) {
	var ch VEML6075Channels
	for _, r := range []struct {
		cmd uint8
		dst *uint16
	}{
		{veml6075RegUVAData, &ch.UVA},
		{veml6075RegUVBData, &ch.UVB},
		{veml6075RegUVComp1Data, &ch.UVComp1},
		{veml6075RegUVComp2Data, &ch.UVComp2},
	} {
		v, err := d.readWord(r.cmd)
		if err != nil {
			return VEML6075Channels{}, err
		}
		*r.dst = v
	}
	return ch, nil
}

func (d *VEML6075Minimal) uvIndex(ch VEML6075Channels) float32 {
	c := d.coef
	scale := float32(veml6075ResponseITMs) / float32(d.itMs)
	uvaComp := float32(ch.UVA) - c.A*float32(ch.UVComp1) - c.B*float32(ch.UVComp2)
	uvbComp := float32(ch.UVB) - c.C*float32(ch.UVComp1) - c.D*float32(ch.UVComp2)
	return (uvaComp*c.UVAResponse*scale + uvbComp*c.UVBResponse*scale) / 2
}

// Read reads UVA, UVB and the compensated UV index.
func (d *VEML6075Minimal) Read() (VEML6075Reading, error) {
	ch, err := d.readChannels()
	if err != nil {
		return VEML6075Reading{}, err
	}
	return VEML6075Reading{UVA: ch.UVA, UVB: ch.UVB, UVIndex: d.uvIndex(ch)}, nil
}

// VEML6075Full extends VEML6075Minimal with the single channels, the
// compensation channels, irradiance, integration time, the high-dynamic
// setting, shutdown, active-force mode and trigger, the UV-index coefficients
// and the device ID. UV_CONF fields are changed by read-modify-write; the
// reserved bits and UV_TRIG are written as 0.
type VEML6075Full struct {
	VEML6075Minimal
}

// NewVEML6075Full runs the Minimal initialization sequence (see NewVEML6075Minimal).
func NewVEML6075Full(conn connection.RegisterConnection) (*VEML6075Full, error) {
	m, err := NewVEML6075Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &VEML6075Full{VEML6075Minimal: *m}, nil
}

func (d *VEML6075Full) updateConf(mask, value uint16) error {
	conf, err := d.readWord(veml6075RegUVConf)
	if err != nil {
		return err
	}
	conf &= veml6075ConfMask &^ veml6075UVTrig
	return d.writeWord(veml6075RegUVConf, (conf&^mask)|(value&mask))
}

func (d *VEML6075Full) irradiance(counts uint16, responsivity float32) float32 {
	perUWcm2 := responsivity * float32(d.itMs) / veml6075ResponsivityITMs
	return float32(counts) / perUWcm2 * veml6075UWcm2ToWm2
}

// ReadUVA reads UVA_DATA: raw UVA counts (0–65535).
func (d *VEML6075Full) ReadUVA() (uint16, error) { return d.readWord(veml6075RegUVAData) }

// ReadUVB reads UVB_DATA: raw UVB counts (0–65535).
func (d *VEML6075Full) ReadUVB() (uint16, error) { return d.readWord(veml6075RegUVBData) }

// ReadComp reads the compensation channels: uvcomp1 (visible) and uvcomp2
// (infrared) counts.
func (d *VEML6075Full) ReadComp() (uvcomp1, uvcomp2 uint16, err error) {
	if uvcomp1, err = d.readWord(veml6075RegUVComp1Data); err != nil {
		return 0, 0, err
	}
	if uvcomp2, err = d.readWord(veml6075RegUVComp2Data); err != nil {
		return 0, 0, err
	}
	return uvcomp1, uvcomp2, nil
}

// ReadAll reads the four raw data channels.
func (d *VEML6075Full) ReadAll() (VEML6075Channels, error) { return d.readChannels() }

// ReadUVIndex reads the compensated, dimensionless UV index.
func (d *VEML6075Full) ReadUVIndex() (float32, error) {
	ch, err := d.readChannels()
	if err != nil {
		return 0, err
	}
	return d.uvIndex(ch), nil
}

// ReadUVAIrradiance reads the UVA irradiance in W/m² from the datasheet
// responsivity (0.93 counts per µW/cm² at 50 ms, scaled by the integration
// time); not compensated.
func (d *VEML6075Full) ReadUVAIrradiance() (float32, error) {
	counts, err := d.ReadUVA()
	if err != nil {
		return 0, err
	}
	return d.irradiance(counts, veml6075UVAResponsivity), nil
}

// ReadUVBIrradiance reads the UVB irradiance in W/m² from the datasheet
// responsivity (2.1 counts per µW/cm² at 50 ms, scaled by the integration
// time); not compensated.
func (d *VEML6075Full) ReadUVBIrradiance() (float32, error) {
	counts, err := d.ReadUVB()
	if err != nil {
		return 0, err
	}
	return d.irradiance(counts, veml6075UVBResponsivity), nil
}

// SetIntegrationTime sets UV_IT to milliseconds (50, 100, 200, 400 or 800;
// ErrVEML6075Argument otherwise). Wait one integration time before the next read.
func (d *VEML6075Full) SetIntegrationTime(milliseconds uint16) error {
	for code, ms := range veml6075ITMs {
		if ms == milliseconds {
			if err := d.updateConf(veml6075UVITMask, uint16(code)<<4); err != nil {
				return err
			}
			d.itMs = milliseconds
			return nil
		}
	}
	return ErrVEML6075Argument
}

// GetIntegrationTime reads UV_IT: 50, 100, 200, 400 or 800 ms
// (ErrVEML6075ReservedIT for codes 5–7).
func (d *VEML6075Full) GetIntegrationTime() (uint16, error) {
	conf, err := d.readWord(veml6075RegUVConf)
	if err != nil {
		return 0, err
	}
	code := (conf & veml6075UVITMask) >> 4
	if int(code) >= len(veml6075ITMs) {
		return 0, ErrVEML6075ReservedIT
	}
	d.itMs = veml6075ITMs[code]
	return d.itMs, nil
}

// SetHighDynamic selects the high (true) or normal (false) dynamic setting (HD).
func (d *VEML6075Full) SetHighDynamic(on bool) error {
	return d.updateConf(veml6075HD, veml6075Bit(veml6075HD, on))
}

// PowerOn powers the sensor on (SD = 0); wait one integration time before reading.
func (d *VEML6075Full) PowerOn() error { return d.updateConf(veml6075SD, 0) }

// Shutdown shuts the sensor down (SD = 1, 0.8 µA); the last results are kept.
func (d *VEML6075Full) Shutdown() error { return d.updateConf(veml6075SD, veml6075SD) }

// SetActiveForce selects active-force mode (true, measure only on trigger) or
// continuous mode (UV_AF).
func (d *VEML6075Full) SetActiveForce(on bool) error {
	return d.updateConf(veml6075UVAF, veml6075Bit(veml6075UVAF, on))
}

// Trigger triggers one measurement in active-force mode (UV_TRIG = 1, cleared
// by the chip), waits one integration time and reads the four channels.
func (d *VEML6075Full) Trigger() (VEML6075Channels, error) {
	if err := d.updateConf(veml6075UVTrig, veml6075UVTrig); err != nil {
		return VEML6075Channels{}, err
	}
	veml6075Sleep(d.itMs)
	return d.readChannels()
}

// SetCompensationCoefficients overrides the UV-index coefficients; the
// responses apply at 100 ms and are scaled to the current integration time.
func (d *VEML6075Full) SetCompensationCoefficients(a, b, c, dd, uvaResponse, uvbResponse float32) {
	d.coef = VEML6075Coefficients{A: a, B: b, C: c, D: dd, UVAResponse: uvaResponse, UVBResponse: uvbResponse}
}

// DeviceID reads the ID word (low byte 0x26; the high byte carries the
// company code, slave-address bits and version code).
func (d *VEML6075Full) DeviceID() (uint16, error) { return d.readWord(veml6075RegID) }

func veml6075Bit(bit uint16, on bool) uint16 {
	if on {
		return bit
	}
	return 0
}
