// SCD30 NDIR CO₂, temperature and humidity sensor module (Sensirion).
//
// The SCD30 speaks a command protocol on I²C (fixed address 0x61): a 16-bit command is written
// MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a
// separate transaction at least 3 ms later as 16-bit words, each followed by a CRC-8
// (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
// Connection. The module stretches SCL for up to about 150 ms; the I²C master must support
// clock stretching (otherwise lower the bus to 50 kHz). Settings written by the setters are
// stored in non-volatile memory and never rewritten by Init.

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
	scd30CmdStart             uint16 = 0x0010
	scd30CmdStop              uint16 = 0x0104
	scd30CmdInterval          uint16 = 0x4600
	scd30CmdDataReady         uint16 = 0x0202
	scd30CmdReadMeasurement   uint16 = 0x0300
	scd30CmdASC               uint16 = 0x5306
	scd30CmdFRC               uint16 = 0x5204
	scd30CmdTemperatureOffset uint16 = 0x5403
	scd30CmdAltitude          uint16 = 0x5102
	scd30CmdFirmware          uint16 = 0xD100
	scd30CmdSoftReset         uint16 = 0xD304
)

// SCD30Address is the fixed 7-bit I²C address.
const SCD30Address uint8 = 0x61

var (
	// ErrSCD30CRC is returned when the CRC-8 of a response word is wrong.
	ErrSCD30CRC = errors.New("scd30: CRC error")
	// ErrSCD30Timeout is returned when no new measurement arrives within the interval plus 1 s.
	ErrSCD30Timeout = errors.New("scd30: no new measurement")
	// ErrSCD30Argument is returned for an argument out of range.
	ErrSCD30Argument = errors.New("scd30: invalid argument")
)

// SCD30Measurement holds one measurement.
type SCD30Measurement struct {
	CO2Ppm       float64 // CO₂ concentration, ppm
	TemperatureC float64 // temperature, °C (temperature offset applied)
	HumidityRH   float64 // relative humidity, %RH
}

// SCD30CRC8 is the Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
func SCD30CRC8(data []byte) byte {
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

// SCD30Minimal starts the continuous measurement and reads CO₂, temperature and humidity.
// Module defaults: interval 2 s, ASC off, no altitude or pressure compensation, temperature
// offset 0. All methods are safe for concurrent use.
type SCD30Minimal struct {
	conn       connection.Connection
	mu         sync.Mutex
	interval   uint16
	pressurePa uint32
	running    bool

	readDelay time.Duration
	poll      time.Duration
	margin    time.Duration
	resetTime time.Duration
}

// NewSCD30Minimal creates the driver for a plain I²C Connection bound to 0x61 (no bus access).
func NewSCD30Minimal(conn connection.Connection) (*SCD30Minimal, error) {
	if conn == nil {
		return nil, ErrSCD30Argument
	}
	return &SCD30Minimal{
		conn: conn, interval: 2,
		readDelay: 3 * time.Millisecond, poll: 100 * time.Millisecond,
		margin: time.Second, resetTime: 2 * time.Second,
	}, nil
}

func (d *SCD30Minimal) command(cmd uint16) error {
	return d.conn.Write([]byte{byte(cmd >> 8), byte(cmd)})
}

func (d *SCD30Minimal) commandArg(cmd, arg uint16) error {
	a := []byte{byte(arg >> 8), byte(arg)}
	return d.conn.Write([]byte{byte(cmd >> 8), byte(cmd), a[0], a[1], SCD30CRC8(a)})
}

func (d *SCD30Minimal) readWords(cmd uint16, n int) ([]uint16, error) {
	if err := d.command(cmd); err != nil {
		return nil, err
	}
	time.Sleep(d.readDelay)
	b, err := d.conn.Read(3 * n)
	if err != nil {
		return nil, err
	}
	if len(b) != 3*n {
		return nil, fmt.Errorf("scd30: short read (%d of %d bytes)", len(b), 3*n)
	}
	words := make([]uint16, n)
	for i := range words {
		if SCD30CRC8(b[3*i:3*i+2]) != b[3*i+2] {
			return nil, ErrSCD30CRC
		}
		words[i] = binary.BigEndian.Uint16(b[3*i:])
	}
	return words, nil
}

func (d *SCD30Minimal) readWord(cmd uint16) (uint16, error) {
	w, err := d.readWords(cmd, 1)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

func (d *SCD30Minimal) start(pressurePa uint32) error {
	var mbar uint16
	if pressurePa != 0 {
		mbar = uint16((pressurePa + 50) / 100)
	}
	if err := d.commandArg(scd30CmdStart, mbar); err != nil {
		return err
	}
	d.pressurePa = pressurePa
	d.running = true
	return nil
}

func (d *SCD30Minimal) dataReady() (bool, error) {
	w, err := d.readWord(scd30CmdDataReady)
	return w == 1, err
}

func (d *SCD30Minimal) readMeasurement() (SCD30Measurement, error) {
	w, err := d.readWords(scd30CmdReadMeasurement, 6)
	if err != nil {
		return SCD30Measurement{}, err
	}
	f := func(hi, lo uint16) float64 { return float64(math.Float32frombits(uint32(hi)<<16 | uint32(lo))) }
	return SCD30Measurement{CO2Ppm: f(w[0], w[1]), TemperatureC: f(w[2], w[3]), HumidityRH: f(w[4], w[5])}, nil
}

// Init reads the firmware version (presence check) and the stored interval, then starts the
// continuous measurement without pressure compensation.
func (d *SCD30Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if _, err := d.readWord(scd30CmdFirmware); err != nil {
		return err
	}
	interval, err := d.readWord(scd30CmdInterval)
	if err != nil {
		return err
	}
	if interval < 2 || interval > 1800 {
		interval = 2
	}
	d.interval = interval
	return d.start(0)
}

// Read waits for the next sample (data-ready polled every 100 ms for up to the interval plus
// 1 s), reads the 18-byte measurement and verifies all six CRCs.
func (d *SCD30Minimal) Read() (SCD30Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.read()
}

func (d *SCD30Minimal) read() (SCD30Measurement, error) {
	deadline := time.Now().Add(time.Duration(d.interval)*time.Second + d.margin)
	for {
		ready, err := d.dataReady()
		if err != nil {
			return SCD30Measurement{}, err
		}
		if ready {
			return d.readMeasurement()
		}
		if !time.Now().Before(deadline) {
			return SCD30Measurement{}, ErrSCD30Timeout
		}
		time.Sleep(d.poll)
	}
}

// SCD30Full extends SCD30Minimal with single values, the data-ready status, start/stop with
// ambient-pressure compensation, the measurement interval, automatic self-calibration, forced
// recalibration, the temperature offset, altitude compensation, the firmware version, soft
// reset and raw command access.
type SCD30Full struct {
	*SCD30Minimal
}

// NewSCD30Full creates the driver for a plain I²C Connection bound to 0x61 (no bus access).
func NewSCD30Full(conn connection.Connection) (*SCD30Full, error) {
	m, err := NewSCD30Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &SCD30Full{m}, nil
}

// ReadCO2 waits for a fresh sample and returns the CO₂ concentration in ppm.
func (d *SCD30Full) ReadCO2() (float64, error) {
	m, err := d.Read()
	return m.CO2Ppm, err
}

// ReadTemperature waits for a fresh sample and returns the temperature in °C.
func (d *SCD30Full) ReadTemperature() (float64, error) {
	m, err := d.Read()
	return m.TemperatureC, err
}

// ReadHumidity waits for a fresh sample and returns the relative humidity in %RH.
func (d *SCD30Full) ReadHumidity() (float64, error) {
	m, err := d.Read()
	return m.HumidityRH, err
}

// DataReady reports whether a new measurement can be read (0x0202).
func (d *SCD30Full) DataReady() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.dataReady()
}

// ReadMeasurement reads the current measurement without waiting (0x0300); call after DataReady.
func (d *SCD30Full) ReadMeasurement() (SCD30Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readMeasurement()
}

// Start starts the continuous measurement (0x0010). pressurePa is the ambient pressure in Pa
// (70000–140000) for pressure compensation, or 0 to disable it; it is sent as mbar rounded to
// the nearest 100 Pa.
func (d *SCD30Full) Start(pressurePa uint32) error {
	if pressurePa != 0 && (pressurePa < 70000 || pressurePa > 140000) {
		return ErrSCD30Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.start(pressurePa)
}

// Stop stops the continuous measurement (0x0104).
func (d *SCD30Full) Stop() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(scd30CmdStop); err != nil {
		return err
	}
	d.running = false
	return nil
}

// SetInterval sets the measurement interval, 2–1800 s (0x4600, stored in non-volatile memory).
func (d *SCD30Full) SetInterval(seconds uint16) error {
	if seconds < 2 || seconds > 1800 {
		return ErrSCD30Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.commandArg(scd30CmdInterval, seconds); err != nil {
		return err
	}
	d.interval = seconds
	return nil
}

// GetInterval reads the measurement interval in s.
func (d *SCD30Full) GetInterval() (uint16, error) {
	return d.ReadWord(scd30CmdInterval)
}

// SetAutoCalibration enables or disables automatic self-calibration (0x5306); ASC needs fresh
// air at least once a week.
func (d *SCD30Full) SetAutoCalibration(enabled bool) error {
	var v uint16
	if enabled {
		v = 1
	}
	return d.WriteWord(scd30CmdASC, v)
}

// GetAutoCalibration reports whether automatic self-calibration is active.
func (d *SCD30Full) GetAutoCalibration() (bool, error) {
	w, err := d.ReadWord(scd30CmdASC)
	return w == 1, err
}

// SetForcedCalibration applies a forced recalibration against a reference of 400–2000 ppm
// (0x5204); run the sensor for at least 2 minutes at the reference first.
func (d *SCD30Full) SetForcedCalibration(ppm uint16) error {
	if ppm < 400 || ppm > 2000 {
		return ErrSCD30Argument
	}
	return d.WriteWord(scd30CmdFRC, ppm)
}

// GetForcedCalibration reads the forced recalibration reference value in ppm (default 400).
func (d *SCD30Full) GetForcedCalibration() (uint16, error) {
	return d.ReadWord(scd30CmdFRC)
}

// SetTemperatureOffset sets the self-heating offset, 0–655.35 K rounded to 0.01 K (0x5403); a
// positive offset lowers the reported temperature.
func (d *SCD30Full) SetTemperatureOffset(kelvin float64) error {
	if !(kelvin >= 0) || math.Floor(kelvin*100+0.5) > 0xFFFF {
		return ErrSCD30Argument
	}
	return d.WriteWord(scd30CmdTemperatureOffset, uint16(math.Floor(kelvin*100+0.5)))
}

// GetTemperatureOffset reads the temperature offset in K.
func (d *SCD30Full) GetTemperatureOffset() (float64, error) {
	w, err := d.ReadWord(scd30CmdTemperatureOffset)
	return float64(w) / 100, err
}

// SetAltitude sets the altitude compensation in m above sea level (0x5102); a non-zero start
// pressure overrides it.
func (d *SCD30Full) SetAltitude(metres uint16) error {
	return d.WriteWord(scd30CmdAltitude, metres)
}

// GetAltitude reads the altitude compensation in m.
func (d *SCD30Full) GetAltitude() (uint16, error) {
	return d.ReadWord(scd30CmdAltitude)
}

// FirmwareVersion reads the firmware version (0xD100) as major, minor.
func (d *SCD30Full) FirmwareVersion() (uint8, uint8, error) {
	w, err := d.ReadWord(scd30CmdFirmware)
	return uint8(w >> 8), uint8(w), err
}

// SoftReset restarts the module (0xD304), waits 2 s and restarts a running measurement with
// the same ambient pressure. Stored settings survive.
func (d *SCD30Full) SoftReset() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.command(scd30CmdSoftReset); err != nil {
		return err
	}
	time.Sleep(d.resetTime)
	if d.running {
		return d.start(d.pressurePa)
	}
	return nil
}

// ReadWord writes a 16-bit command, waits 3 ms and reads one CRC-checked word.
func (d *SCD30Full) ReadWord(command uint16) (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readWord(command)
}

// WriteWord writes a 16-bit command with a 16-bit argument and its CRC.
func (d *SCD30Full) WriteWord(command, value uint16) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.commandArg(command, value)
}
