// SGP30 MOx gas sensor (Sensirion) — TVOC and CO₂eq.
//
// The SGP30 speaks a command protocol on I²C (fixed address 0x58): a 16-bit command is written
// MSB first, optionally followed by parameter words each with a CRC-8 (polynomial 0x31, init
// 0xFF); the response is read in a separate transaction after the measurement duration as
// 16-bit words, each followed by a CRC-8. There is no register file, so the driver uses a plain
// Connection.
//
// The SGP30 is a 1.8 V device (VDD and VDDH 1.62–1.98 V). The on-chip air-quality algorithm
// needs Read once per second; the caller owns that cadence. The first 15 s after
// Init_air_quality return 400 ppm / 0 ppb.

package gas

import (
	"encoding/binary"
	"errors"
	"fmt"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	sgp30CmdInitAirQuality    uint16 = 0x2003
	sgp30CmdMeasureAirQuality uint16 = 0x2008
	sgp30CmdGetBaseline       uint16 = 0x2015
	sgp30CmdSetBaseline       uint16 = 0x201E
	sgp30CmdSetHumidity       uint16 = 0x2061
	sgp30CmdMeasureTest       uint16 = 0x2032
	sgp30CmdGetFeatureSet     uint16 = 0x202F
	sgp30CmdMeasureRaw        uint16 = 0x2050
	sgp30CmdGetSerialID       uint16 = 0x3682
	sgp30GeneralCallReset     byte   = 0x06
	sgp30SelfTestPassed       uint16 = 0xD400
)

const (
	sgp30InitTime     = 10 * time.Millisecond
	sgp30MeasureTime  = 12 * time.Millisecond
	sgp30RawTime      = 25 * time.Millisecond
	sgp30BaselineTime = 10 * time.Millisecond
	sgp30HumidityTime = 10 * time.Millisecond
	sgp30TestTime     = 220 * time.Millisecond
	sgp30FeatureTime  = 10 * time.Millisecond
	sgp30SerialTime   = time.Millisecond
	sgp30ResetTime    = time.Millisecond
	sgp30CmdTime      = 10 * time.Millisecond
)

// SGP30Address is the fixed 7-bit I²C address.
const SGP30Address uint8 = 0x58

var (
	// ErrSGP30CRC is returned when the CRC-8 of a response word is wrong.
	ErrSGP30CRC = errors.New("sgp30: CRC error")
	// ErrSGP30Argument is returned for an argument out of range or a missing connection.
	ErrSGP30Argument = errors.New("sgp30: invalid argument")
)

// SGP30Measurement holds one air-quality measurement.
type SGP30Measurement struct {
	CO2eqPpm uint16 // CO₂ equivalent, ppm (400–60000)
	TVOCPpb  uint16 // total VOC, ppb (0–60000)
}

// SGP30CRC8 is the Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
func SGP30CRC8(data []byte) byte {
	crc := byte(0xFF)
	for _, b := range data {
		crc ^= b
		for i := 0; i < 8; i++ {
			if crc&0x80 != 0 {
				crc = crc<<1 ^ 0x31
			} else {
				crc <<= 1
			}
		}
	}
	return crc
}

// SGP30AbsoluteHumidity returns the absolute humidity in g/m³ for a relative humidity (%RH)
// and temperature (°C): 216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T).
func SGP30AbsoluteHumidity(humidityRH, temperatureC float64) float64 {
	t := temperatureC
	return 216.7 * (humidityRH / 100 * 6.112 * math.Exp(17.62*t/(243.12+t))) / (273.15 + t)
}

// SGP30Minimal starts the air-quality algorithm and reads CO₂eq and TVOC. Chip defaults (not
// rewritten): humidity compensation with the on-chip default 11.57 g/m³, no baseline restore.
// All methods are safe for concurrent use.
type SGP30Minimal struct {
	conn connection.Connection
	mu   sync.Mutex

	sleep func(time.Duration)
}

// NewSGP30Minimal creates the driver for a plain I²C Connection bound to 0x58 (no bus access).
func NewSGP30Minimal(conn connection.Connection) (*SGP30Minimal, error) {
	if conn == nil {
		return nil, ErrSGP30Argument
	}
	return &SGP30Minimal{conn: conn, sleep: time.Sleep}, nil
}

func (d *SGP30Minimal) command(cmd uint16, words ...uint16) error {
	b := []byte{byte(cmd >> 8), byte(cmd)}
	for _, w := range words {
		p := []byte{byte(w >> 8), byte(w)}
		b = append(b, p[0], p[1], SGP30CRC8(p))
	}
	return d.conn.Write(b)
}

func (d *SGP30Minimal) readWords(cmd uint16, n int, wait time.Duration) ([]uint16, error) {
	if err := d.command(cmd); err != nil {
		return nil, err
	}
	d.sleep(wait)
	b, err := d.conn.Read(3 * n)
	if err != nil {
		return nil, err
	}
	if len(b) != 3*n {
		return nil, fmt.Errorf("sgp30: short read (%d of %d bytes)", len(b), 3*n)
	}
	words := make([]uint16, n)
	for i := range words {
		if SGP30CRC8(b[3*i:3*i+2]) != b[3*i+2] {
			return nil, ErrSGP30CRC
		}
		words[i] = binary.BigEndian.Uint16(b[3*i:])
	}
	return words, nil
}

func (d *SGP30Minimal) initAirQuality() error {
	if err := d.command(sgp30CmdInitAirQuality); err != nil {
		return err
	}
	d.sleep(sgp30InitTime)
	return nil
}

func (d *SGP30Minimal) read() (SGP30Measurement, error) {
	w, err := d.readWords(sgp30CmdMeasureAirQuality, 2, sgp30MeasureTime)
	if err != nil {
		return SGP30Measurement{}, err
	}
	return SGP30Measurement{CO2eqPpm: w[0], TVOCPpb: w[1]}, nil
}

// Init reads the serial ID (presence check) and sends Init_air_quality (10 ms).
func (d *SGP30Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if _, err := d.readWords(sgp30CmdGetSerialID, 3, sgp30SerialTime); err != nil {
		return err
	}
	return d.initAirQuality()
}

// Read measures the air quality (Measure_air_quality, 0x2008, 12 ms) and returns CO₂eq and
// TVOC with both CRCs checked. Call once per second.
func (d *SGP30Minimal) Read() (SGP30Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.read()
}

// SGP30Full extends SGP30Minimal with single values, the raw H₂/ethanol signals, baseline
// read-out and restore, absolute-humidity compensation (direct or from relative humidity and
// temperature), the self-test, feature set, serial ID, the general-call soft reset and raw
// command access.
type SGP30Full struct {
	*SGP30Minimal
}

// NewSGP30Full creates the driver for a plain I²C Connection bound to 0x58 (no bus access).
func NewSGP30Full(conn connection.Connection) (*SGP30Full, error) {
	m, err := NewSGP30Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &SGP30Full{m}, nil
}

// ReadCO2eq measures and returns the CO₂ equivalent in ppm (one air-quality measurement).
func (d *SGP30Full) ReadCO2eq() (uint16, error) {
	m, err := d.Read()
	return m.CO2eqPpm, err
}

// ReadTVOC measures and returns the total VOC in ppb (one air-quality measurement).
func (d *SGP30Full) ReadTVOC() (uint16, error) {
	m, err := d.Read()
	return m.TVOCPpb, err
}

// ReadRaw reads the raw signals (Measure_raw_signals, 0x2050, 25 ms) as (h2, ethanol) ticks;
// ln(c / c_ref) = (s_ref - s_out) / 512.
func (d *SGP30Full) ReadRaw() (h2, ethanol uint16, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp30CmdMeasureRaw, 2, sgp30RawTime)
	if err != nil {
		return 0, 0, err
	}
	return w[0], w[1], nil
}

// GetBaseline reads the algorithm baseline (Get_baseline, 0x2015, 10 ms). Store it in
// non-volatile memory and restore it with SetBaseline after InitAirQuality.
func (d *SGP30Full) GetBaseline() (co2eq, tvoc uint16, err error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp30CmdGetBaseline, 2, sgp30BaselineTime)
	if err != nil {
		return 0, 0, err
	}
	return w[0], w[1], nil
}

// SetBaseline restores the algorithm baseline (Set_baseline, 0x201E, 10 ms); only valid after
// Init_air_quality. The chip takes (TVOC, CO₂eq); the driver hides the swap.
func (d *SGP30Full) SetBaseline(co2eq, tvoc uint16) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(sgp30CmdSetBaseline, tvoc, co2eq); err != nil {
		return err
	}
	d.sleep(sgp30BaselineTime)
	return nil
}

// SetHumidity sets the absolute humidity in g/m³ for compensation (Set_humidity, 0x2061),
// sent as round(g/m³ × 256) (8.8 fixed point); 0 turns the compensation off. Valid 0 or
// 1/256–255.996, otherwise ErrSGP30Argument.
func (d *SGP30Full) SetHumidity(absoluteHumidityGM3 float64) error {
	if !(absoluteHumidityGM3 >= 0) {
		return ErrSGP30Argument
	}
	scaled := math.Floor(absoluteHumidityGM3*256 + 0.5)
	if scaled > 0xFFFF {
		return ErrSGP30Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(sgp30CmdSetHumidity, uint16(scaled)); err != nil {
		return err
	}
	d.sleep(sgp30HumidityTime)
	return nil
}

// SetHumidityFromRH converts relative humidity (%RH) and temperature (°C) to absolute humidity
// (SGP30AbsoluteHumidity), sets it and returns the value sent in g/m³.
func (d *SGP30Full) SetHumidityFromRH(humidityRH, temperatureC float64) (float64, error) {
	ah := SGP30AbsoluteHumidity(humidityRH, temperatureC)
	return ah, d.SetHumidity(ah)
}

// InitAirQuality sends Init_air_quality (0x2003, 10 ms); restarts the 15 s initialisation
// phase.
func (d *SGP30Full) InitAirQuality() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.initAirQuality()
}

// SelfTest runs the on-chip self-test (Measure_test, 0x2032, 220 ms); true when the result is
// 0xD400. Production test — it disturbs the running algorithm, so call InitAirQuality
// afterwards.
func (d *SGP30Full) SelfTest() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp30CmdMeasureTest, 1, sgp30TestTime)
	if err != nil {
		return false, err
	}
	return w[0] == sgp30SelfTestPassed, nil
}

// FeatureSet reads the feature-set version (0x202F, 10 ms), e.g. 0x0020.
func (d *SGP30Full) FeatureSet() (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp30CmdGetFeatureSet, 1, sgp30FeatureTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// SerialID reads the 48-bit serial ID (0x3682, 0.5 ms): word0 << 32 | word1 << 16 | word2.
func (d *SGP30Full) SerialID() (uint64, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(sgp30CmdGetSerialID, 3, sgp30SerialTime)
	if err != nil {
		return 0, err
	}
	return uint64(w[0])<<32 | uint64(w[1])<<16 | uint64(w[2]), nil
}

// SoftReset sends the general-call soft reset (0x06 to address 0x00) over generalCall, a plain
// Connection bound to I²C address 0x00, waits 1 ms and re-runs InitAirQuality. The reset
// reaches every device on the bus that supports the general call — use a dedicated bus.
func (d *SGP30Full) SoftReset(generalCall connection.Connection) error {
	if generalCall == nil {
		return ErrSGP30Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := generalCall.Write([]byte{sgp30GeneralCallReset}); err != nil {
		return err
	}
	d.sleep(sgp30ResetTime)
	return d.initAirQuality()
}

// ReadWord is a raw read: write a 16-bit command, wait 10 ms and read one CRC-checked word.
func (d *SGP30Full) ReadWord(command uint16) (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(command, 1, sgp30CmdTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// WriteCommand is a raw write: a 16-bit command followed by data (MSB-first parameter words
// without CRCs, even length); the driver appends a CRC to every word and waits 10 ms.
func (d *SGP30Full) WriteCommand(command uint16, data []byte) error {
	if len(data)%2 != 0 {
		return ErrSGP30Argument
	}
	words := make([]uint16, len(data)/2)
	for i := range words {
		words[i] = binary.BigEndian.Uint16(data[2*i:])
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(command, words...); err != nil {
		return err
	}
	d.sleep(sgp30CmdTime)
	return nil
}
