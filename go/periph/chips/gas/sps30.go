// SPS30 laser particulate matter sensor (Sensirion) — I²C driver.
//
// The SPS30 speaks a pointer protocol on I²C (fixed address 0x69, SEL tied to GND before
// power-up): a 16-bit pointer address is written MSB first ("set pointer"), optionally followed
// by data words each with a CRC-8 (polynomial 0x31, init 0xFF); a read returns 16-bit words,
// each followed by a CRC-8. The pointer itself carries no CRC. There is no register file, so
// the driver uses a plain Connection.
//
// In measurement mode the module delivers one sample per second: mass concentrations PM1.0,
// PM2.5, PM4.0, PM10 (µg/m³), cumulative number concentrations PM0.5 … PM10 (1/cm³) and the
// typical particle size (µm), each a big-endian IEEE-754 float.

package gas

import (
	"bytes"
	"encoding/binary"
	"errors"
	"fmt"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	sps30PtrStartMeasurement     uint16 = 0x0010
	sps30PtrStopMeasurement      uint16 = 0x0104
	sps30PtrReadDataReady        uint16 = 0x0202
	sps30PtrReadMeasuredValues   uint16 = 0x0300
	sps30PtrAutoCleaningInterval uint16 = 0x8004
	sps30PtrStartFanCleaning     uint16 = 0x5607
	sps30PtrArticleCode          uint16 = 0xD025
	sps30PtrSerialNumber         uint16 = 0xD033
	sps30PtrReset                uint16 = 0xD304

	sps30MeasurementMode uint16 = 0x0300 // data bytes 0x03 (mode), 0x00 (dummy)
	sps30CommandTime            = 20 * time.Millisecond
	sps30ResetTime              = 100 * time.Millisecond
	sps30FanCleaningTime        = 10 * time.Second
	sps30PollTime               = 100 * time.Millisecond
	sps30PollCount              = 40 // 1 s sampling interval + 3 s margin
	sps30StringWords            = 16 // 32 characters, 2 per word + CRC
)

// SPS30Address is the fixed 7-bit I²C address.
const SPS30Address uint8 = 0x69

var (
	// ErrSPS30CRC is returned when the CRC-8 of a response word is wrong.
	ErrSPS30CRC = errors.New("sps30: CRC error")
	// ErrSPS30Timeout is returned when no new sample becomes ready within 4 s.
	ErrSPS30Timeout = errors.New("sps30: data-ready timeout (is the measurement started?)")
	// ErrSPS30Argument is returned for an argument out of range or a missing connection.
	ErrSPS30Argument = errors.New("sps30: invalid argument")
)

// SPS30Mass holds the four mass concentrations in µg/m³.
type SPS30Mass struct {
	PM1_0 float64 // PM1.0 in µg/m³
	PM2_5 float64 // PM2.5 in µg/m³
	PM4_0 float64 // PM4.0 in µg/m³
	PM10  float64 // PM10 in µg/m³
}

// SPS30NumberConcentration holds the five cumulative number-concentration bins in 1/cm³
// (particles from 0.3 µm up to the bin's size).
type SPS30NumberConcentration struct {
	NC0_5 float64 // 0.3–0.5 µm, 1/cm³
	NC1_0 float64 // 0.3–1.0 µm, 1/cm³
	NC2_5 float64 // 0.3–2.5 µm, 1/cm³
	NC4_0 float64 // 0.3–4.0 µm, 1/cm³
	NC10  float64 // 0.3–10 µm, 1/cm³
}

// SPS30Measurement holds all ten measured values.
type SPS30Measurement struct {
	SPS30Mass
	SPS30NumberConcentration
	TypicalSizeUM float64 // typical particle size in µm
}

// SPS30CRC8 is the Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
func SPS30CRC8(data []byte) byte {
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

// SPS30Minimal reads the four mass concentrations. Init reads the article code (presence
// check) and starts the measurement; the auto-cleaning interval is left at the stored value
// (default 7 days, not rewritten). All methods are safe for concurrent use.
type SPS30Minimal struct {
	conn  connection.Connection
	mu    sync.Mutex
	sleep func(time.Duration)
}

// NewSPS30Minimal creates the driver for a plain I²C Connection bound to 0x69 (no bus access).
func NewSPS30Minimal(conn connection.Connection) (*SPS30Minimal, error) {
	if conn == nil {
		return nil, ErrSPS30Argument
	}
	return &SPS30Minimal{conn: conn, sleep: time.Sleep}, nil
}

func (d *SPS30Minimal) writePointer(pointer uint16, words ...uint16) error {
	b := []byte{byte(pointer >> 8), byte(pointer)}
	for _, w := range words {
		p := []byte{byte(w >> 8), byte(w)}
		b = append(b, p[0], p[1], SPS30CRC8(p))
	}
	return d.conn.Write(b)
}

func (d *SPS30Minimal) command(pointer uint16, words ...uint16) error {
	if err := d.writePointer(pointer, words...); err != nil {
		return err
	}
	d.sleep(sps30CommandTime)
	return nil
}

// readBytes sets the pointer and reads n CRC-checked words; returns their data bytes.
func (d *SPS30Minimal) readBytes(pointer uint16, n int) ([]byte, error) {
	if err := d.writePointer(pointer); err != nil {
		return nil, err
	}
	b, err := d.conn.Read(3 * n)
	if err != nil {
		return nil, err
	}
	if len(b) != 3*n {
		return nil, fmt.Errorf("sps30: short read (%d of %d bytes)", len(b), 3*n)
	}
	out := make([]byte, 0, 2*n)
	for i := 0; i < n; i++ {
		if SPS30CRC8(b[3*i:3*i+2]) != b[3*i+2] {
			return nil, ErrSPS30CRC
		}
		out = append(out, b[3*i], b[3*i+1])
	}
	return out, nil
}

func (d *SPS30Minimal) readString(pointer uint16) (string, error) {
	raw, err := d.readBytes(pointer, sps30StringWords)
	if err != nil {
		return "", err
	}
	if i := bytes.IndexByte(raw, 0); i >= 0 {
		raw = raw[:i]
	}
	return string(raw), nil
}

func (d *SPS30Minimal) isReady() (bool, error) {
	b, err := d.readBytes(sps30PtrReadDataReady, 1)
	if err != nil {
		return false, err
	}
	return b[1] == 0x01, nil
}

func (d *SPS30Minimal) readValues() (SPS30Measurement, error) {
	ready := false
	for i := 0; i < sps30PollCount; i++ {
		r, err := d.isReady()
		if err != nil {
			return SPS30Measurement{}, err
		}
		if r {
			ready = true
			break
		}
		d.sleep(sps30PollTime)
	}
	if !ready {
		return SPS30Measurement{}, ErrSPS30Timeout
	}
	raw, err := d.readBytes(sps30PtrReadMeasuredValues, 20)
	if err != nil {
		return SPS30Measurement{}, err
	}
	f := func(i int) float64 {
		return float64(math.Float32frombits(binary.BigEndian.Uint32(raw[4*i:])))
	}
	return SPS30Measurement{
		SPS30Mass:                SPS30Mass{PM1_0: f(0), PM2_5: f(1), PM4_0: f(2), PM10: f(3)},
		SPS30NumberConcentration: SPS30NumberConcentration{NC0_5: f(4), NC1_0: f(5), NC2_5: f(6), NC4_0: f(7), NC10: f(8)},
		TypicalSizeUM:            f(9),
	}, nil
}

// Init reads the article code (presence check) and starts the measurement (0x0010, 20 ms);
// the fan starts and the first valid values appear after < 8 s.
func (d *SPS30Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if _, err := d.readString(sps30PtrArticleCode); err != nil {
		return err
	}
	return d.command(sps30PtrStartMeasurement, sps30MeasurementMode)
}

// Read waits for the next sample and returns the mass concentrations in µg/m³. It polls the
// data-ready flag (0x0202) every 100 ms for up to 4 s (the 1 s sampling interval plus 3 s),
// then reads 0x0300 (60 bytes, 20 CRCs).
func (d *SPS30Minimal) Read() (SPS30Mass, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	m, err := d.readValues()
	return m.SPS30Mass, err
}

// SPS30Full extends SPS30Minimal with all ten measured values, the data-ready flag,
// start/stop, the auto-cleaning interval, manual fan cleaning, article code, serial number,
// reset and raw pointer access.
type SPS30Full struct {
	*SPS30Minimal
}

// NewSPS30Full creates the driver for a plain I²C Connection bound to 0x69 (no bus access).
func NewSPS30Full(conn connection.Connection) (*SPS30Full, error) {
	m, err := NewSPS30Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &SPS30Full{m}, nil
}

// ReadAll waits for the next sample and returns all ten values.
func (d *SPS30Full) ReadAll() (SPS30Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readValues()
}

// ReadNumberConcentration waits for the next sample and returns the five number-concentration
// bins in 1/cm³.
func (d *SPS30Full) ReadNumberConcentration() (SPS30NumberConcentration, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	m, err := d.readValues()
	return m.SPS30NumberConcentration, err
}

// DataReady reads the data-ready flag (0x0202); true if a new measurement is ready.
func (d *SPS30Full) DataReady() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.isReady()
}

// Start starts the measurement (0x0010, argument 0x03 0x00); the fan starts.
func (d *SPS30Full) Start() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.command(sps30PtrStartMeasurement, sps30MeasurementMode)
}

// Stop stops the measurement (0x0104); the module returns to Idle mode.
func (d *SPS30Full) Stop() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.command(sps30PtrStopMeasurement)
}

// SetCleaningInterval writes the auto-cleaning interval in seconds (0x8004; 0 disables auto
// cleaning). The value is stored permanently in non-volatile memory — call rarely. A read
// returns the old value until the next start or reset.
func (d *SPS30Full) SetCleaningInterval(seconds uint32) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.command(sps30PtrAutoCleaningInterval, uint16(seconds>>16), uint16(seconds))
}

// GetCleaningInterval reads the auto-cleaning interval in seconds (0x8004; 0 = disabled,
// default 604800).
func (d *SPS30Full) GetCleaningInterval() (uint32, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	b, err := d.readBytes(sps30PtrAutoCleaningInterval, 2)
	if err != nil {
		return 0, err
	}
	return binary.BigEndian.Uint32(b), nil
}

// StartFanCleaning starts a manual fan cleaning (0x5607) and waits 10 s. Only valid in
// measurement mode; the values are not updated while the fan runs at maximum speed.
func (d *SPS30Full) StartFanCleaning() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.writePointer(sps30PtrStartFanCleaning); err != nil {
		return err
	}
	d.sleep(sps30FanCleaningTime)
	return nil
}

// ArticleCode reads the article code (0xD025), up to 32 ASCII characters.
func (d *SPS30Full) ArticleCode() (string, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readString(sps30PtrArticleCode)
}

// SerialNumber reads the serial number (0xD033), up to 32 ASCII characters.
func (d *SPS30Full) SerialNumber() (string, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readString(sps30PtrSerialNumber)
}

// Reset sends the software reset (0xD304), waits 100 ms and leaves the module in Idle mode.
func (d *SPS30Full) Reset() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.writePointer(sps30PtrReset); err != nil {
		return err
	}
	d.sleep(sps30ResetTime)
	return nil
}

// ReadWord is a raw read: it sets a 16-bit pointer and reads one CRC-checked word, returning
// its two data bytes.
func (d *SPS30Full) ReadWord(pointer uint16) ([]byte, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readBytes(pointer, 1)
}

// WriteCommand is a raw write: a 16-bit pointer followed by data words (MSB first, without
// CRCs; an even number of bytes), each with its CRC appended by the driver; waits 20 ms.
func (d *SPS30Full) WriteCommand(pointer uint16, data []byte) error {
	if len(data)%2 != 0 {
		return ErrSPS30Argument
	}
	words := make([]uint16, len(data)/2)
	for i := range words {
		words[i] = binary.BigEndian.Uint16(data[2*i:])
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.command(pointer, words...)
}
