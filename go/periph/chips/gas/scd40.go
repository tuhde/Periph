// SCD40 photoacoustic CO₂, temperature and humidity sensor (Sensirion).
//
// The SCD40 speaks a command protocol on I²C (fixed address 0x62): a 16-bit command is written
// MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a
// separate transaction after the command execution time as 16-bit words, each followed by a
// CRC-8 (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
// Connection. Keep the bus at 100 kHz or below.
//
// Settings commands are only accepted in idle mode; SCD40Full stops (500 ms, the pending
// sample is lost) and restarts a running measurement around every idle-only command. Settings
// live in RAM until PersistSettings stores them in the EEPROM.

package gas

import (
	"encoding/binary"
	"errors"
	"fmt"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

const (
	scd40CmdStartPeriodic         uint16 = 0x21B1
	scd40CmdReadMeasurement       uint16 = 0xEC05
	scd40CmdStopPeriodic          uint16 = 0x3F86
	scd40CmdSetTemperatureOffset  uint16 = 0x241D
	scd40CmdGetTemperatureOffset  uint16 = 0x2318
	scd40CmdSetAltitude           uint16 = 0x2427
	scd40CmdGetAltitude           uint16 = 0x2322
	scd40CmdSetAmbientPressure    uint16 = 0xE000
	scd40CmdForcedRecalibration   uint16 = 0x362F
	scd40CmdSetASC                uint16 = 0x2416
	scd40CmdGetASC                uint16 = 0x2313
	scd40CmdStartLowPowerPeriodic uint16 = 0x21AC
	scd40CmdDataReady             uint16 = 0xE4B8
	scd40CmdPersistSettings       uint16 = 0x3615
	scd40CmdSerialNumber          uint16 = 0x3682
	scd40CmdSelfTest              uint16 = 0x3639
	scd40CmdFactoryReset          uint16 = 0x3632
	scd40CmdReinit                uint16 = 0x3646
)

const (
	scd40CmdTime          = time.Millisecond
	scd40StopTime         = 500 * time.Millisecond
	scd40FRCTime          = 400 * time.Millisecond
	scd40PersistTime      = 800 * time.Millisecond
	scd40SelfTestTime     = 10 * time.Second
	scd40FactoryResetTime = 1200 * time.Millisecond
	scd40ReinitTime       = 20 * time.Millisecond
	scd40Poll             = 100 * time.Millisecond
	scd40Timeout          = 6 * time.Second
	scd40TimeoutLowPower  = 35 * time.Second
)

type scd40Mode int

const (
	scd40Idle scd40Mode = iota
	scd40Periodic
	scd40LowPower
)

// SCD40Address is the fixed 7-bit I²C address.
const SCD40Address uint8 = 0x62

var (
	// ErrSCD40CRC is returned when the CRC-8 of a response word is wrong.
	ErrSCD40CRC = errors.New("scd40: CRC error")
	// ErrSCD40Timeout is returned when no new measurement arrives within the timeout.
	ErrSCD40Timeout = errors.New("scd40: no new measurement")
	// ErrSCD40Argument is returned for an argument out of range.
	ErrSCD40Argument = errors.New("scd40: invalid argument")
	// ErrSCD40Recalibration is returned when a forced recalibration fails (0xFFFF).
	ErrSCD40Recalibration = errors.New("scd40: forced recalibration failed")
)

// SCD40Measurement holds one measurement.
type SCD40Measurement struct {
	CO2Ppm       float64 // CO₂ concentration, ppm
	TemperatureC float64 // temperature, °C (temperature offset applied)
	HumidityRH   float64 // relative humidity, %RH
}

// SCD40CRC8 is the Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
func SCD40CRC8(data []byte) byte {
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

// SCD40Minimal starts the periodic measurement and reads CO₂, temperature and humidity.
// Chip defaults (not rewritten): a sample every 5 s, temperature offset 4 °C, altitude 0 m,
// ASC on. All methods are safe for concurrent use.
type SCD40Minimal struct {
	conn connection.Connection
	mu   sync.Mutex
	mode scd40Mode

	sleep func(time.Duration)
	now   func() time.Time
}

// NewSCD40Minimal creates the driver for a plain I²C Connection bound to 0x62 (no bus access).
func NewSCD40Minimal(conn connection.Connection) (*SCD40Minimal, error) {
	if conn == nil {
		return nil, ErrSCD40Argument
	}
	return &SCD40Minimal{conn: conn, sleep: time.Sleep, now: time.Now}, nil
}

func (d *SCD40Minimal) command(cmd uint16) error {
	return d.conn.Write([]byte{byte(cmd >> 8), byte(cmd)})
}

func (d *SCD40Minimal) commandArg(cmd, arg uint16) error {
	a := []byte{byte(arg >> 8), byte(arg)}
	return d.conn.Write([]byte{byte(cmd >> 8), byte(cmd), a[0], a[1], SCD40CRC8(a)})
}

func (d *SCD40Minimal) readResponse(n int) ([]uint16, error) {
	b, err := d.conn.Read(3 * n)
	if err != nil {
		return nil, err
	}
	if len(b) != 3*n {
		return nil, fmt.Errorf("scd40: short read (%d of %d bytes)", len(b), 3*n)
	}
	words := make([]uint16, n)
	for i := range words {
		if SCD40CRC8(b[3*i:3*i+2]) != b[3*i+2] {
			return nil, ErrSCD40CRC
		}
		words[i] = binary.BigEndian.Uint16(b[3*i:])
	}
	return words, nil
}

func (d *SCD40Minimal) readWords(cmd uint16, n int, wait time.Duration) ([]uint16, error) {
	if err := d.command(cmd); err != nil {
		return nil, err
	}
	d.sleep(wait)
	return d.readResponse(n)
}

func (d *SCD40Minimal) start(mode scd40Mode) error {
	cmd := scd40CmdStartPeriodic
	if mode == scd40LowPower {
		cmd = scd40CmdStartLowPowerPeriodic
	}
	if err := d.command(cmd); err != nil {
		return err
	}
	d.mode = mode
	return nil
}

func (d *SCD40Minimal) stop() error {
	if err := d.command(scd40CmdStopPeriodic); err != nil {
		return err
	}
	d.sleep(scd40StopTime)
	d.mode = scd40Idle
	return nil
}

func (d *SCD40Minimal) dataReady() (bool, error) {
	w, err := d.readWords(scd40CmdDataReady, 1, scd40CmdTime)
	if err != nil {
		return false, err
	}
	return w[0]&0x07FF != 0, nil
}

func (d *SCD40Minimal) readMeasurement() (SCD40Measurement, error) {
	w, err := d.readWords(scd40CmdReadMeasurement, 3, scd40CmdTime)
	if err != nil {
		return SCD40Measurement{}, err
	}
	return SCD40Measurement{
		CO2Ppm:       float64(w[0]),
		TemperatureC: -45 + 175*float64(w[1])/65536,
		HumidityRH:   100 * float64(w[2]) / 65536,
	}, nil
}

// Init stops a running measurement (500 ms), reads the serial number (presence check) and
// starts the standard periodic measurement (a sample every 5 s).
func (d *SCD40Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.mode = scd40Idle
	if err := d.command(scd40CmdStopPeriodic); err != nil {
		return err
	}
	d.sleep(scd40StopTime)
	if _, err := d.readWords(scd40CmdSerialNumber, 3, scd40CmdTime); err != nil {
		return err
	}
	return d.start(scd40Periodic)
}

// Read waits for the next sample (data-ready polled every 100 ms for up to 6 s, 35 s in
// low-power periodic mode), reads the 9-byte measurement and verifies all three CRCs.
func (d *SCD40Minimal) Read() (SCD40Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.read()
}

func (d *SCD40Minimal) read() (SCD40Measurement, error) {
	timeout := scd40Timeout
	if d.mode == scd40LowPower {
		timeout = scd40TimeoutLowPower
	}
	start := d.now()
	for {
		ready, err := d.dataReady()
		if err != nil {
			return SCD40Measurement{}, err
		}
		if ready {
			return d.readMeasurement()
		}
		if d.now().Sub(start) >= timeout {
			return SCD40Measurement{}, ErrSCD40Timeout
		}
		d.sleep(scd40Poll)
	}
}

// SCD40Full extends SCD40Minimal with single values, the data-ready status, standard and
// low-power periodic modes, temperature offset, altitude and ambient pressure compensation,
// automatic self-calibration, forced recalibration, EEPROM persistence, serial number, self
// test, factory reset, reinit and raw command access.
//
// Idle-only commands (every setter and getter except SetAmbientPressure, plus FRC, persist,
// serial number, self test, factory reset and reinit) stop a running measurement first
// (500 ms, the pending sample is lost) and restart it in the same mode afterwards.
type SCD40Full struct {
	*SCD40Minimal
}

// NewSCD40Full creates the driver for a plain I²C Connection bound to 0x62 (no bus access).
func NewSCD40Full(conn connection.Connection) (*SCD40Full, error) {
	m, err := NewSCD40Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &SCD40Full{m}, nil
}

// idle runs fn in idle mode: a running measurement is stopped first and restarted in the same
// mode afterwards (also when fn failed). The caller holds the lock.
func (d *SCD40Full) idle(fn func() error) error {
	mode := d.mode
	if mode != scd40Idle {
		if err := d.stop(); err != nil {
			return err
		}
	}
	err := fn()
	if mode != scd40Idle {
		if rerr := d.start(mode); err == nil {
			err = rerr
		}
	}
	return err
}

func (d *SCD40Full) writeIdle(cmd uint16, arg *uint16, wait time.Duration) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.idle(func() error {
		var err error
		if arg != nil {
			err = d.commandArg(cmd, *arg)
		} else {
			err = d.command(cmd)
		}
		if err == nil {
			d.sleep(wait)
		}
		return err
	})
}

func (d *SCD40Full) readIdle(cmd uint16, n int, wait time.Duration) ([]uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	var w []uint16
	err := d.idle(func() error {
		var err error
		w, err = d.readWords(cmd, n, wait)
		return err
	})
	return w, err
}

// ReadCO2 waits for a fresh sample and returns the CO₂ concentration in ppm.
func (d *SCD40Full) ReadCO2() (float64, error) {
	m, err := d.Read()
	return m.CO2Ppm, err
}

// ReadTemperature waits for a fresh sample and returns the temperature in °C.
func (d *SCD40Full) ReadTemperature() (float64, error) {
	m, err := d.Read()
	return m.TemperatureC, err
}

// ReadHumidity waits for a fresh sample and returns the relative humidity in %RH.
func (d *SCD40Full) ReadHumidity() (float64, error) {
	m, err := d.Read()
	return m.HumidityRH, err
}

// DataReady reports whether a new measurement can be read (0xE4B8, 11 low bits not all 0).
func (d *SCD40Full) DataReady() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.dataReady()
}

// ReadMeasurement reads the measurement without waiting (0xEC05); call after DataReady. Each
// sample can be read only once.
func (d *SCD40Full) ReadMeasurement() (SCD40Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readMeasurement()
}

// StartPeriodic starts the standard periodic measurement (0x21B1, a sample every 5 s); a
// running measurement is stopped first (500 ms).
func (d *SCD40Full) StartPeriodic() error {
	return d.startMode(scd40Periodic)
}

// StartLowPowerPeriodic starts the low-power periodic measurement (0x21AC, about every 30 s);
// a running measurement is stopped first (500 ms).
func (d *SCD40Full) StartLowPowerPeriodic() error {
	return d.startMode(scd40LowPower)
}

func (d *SCD40Full) startMode(mode scd40Mode) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.mode != scd40Idle {
		if err := d.stop(); err != nil {
			return err
		}
	}
	return d.start(mode)
}

// StopPeriodic stops the periodic measurement (0x3F86) and waits 500 ms.
func (d *SCD40Full) StopPeriodic() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.stop()
}

// SetTemperatureOffset sets the temperature offset in K (0x241D, idle only); only temperature
// and humidity are affected. Sent as round(kelvin × 65536 / 175); the chip default is 4 K.
func (d *SCD40Full) SetTemperatureOffset(kelvin float64) error {
	if !(kelvin >= 0) {
		return ErrSCD40Argument
	}
	raw := kelvin*65536/175 + 0.5
	if raw >= 65536 {
		return ErrSCD40Argument
	}
	v := uint16(raw)
	return d.writeIdle(scd40CmdSetTemperatureOffset, &v, scd40CmdTime)
}

// GetTemperatureOffset reads the temperature offset in K (0x2318, idle only).
func (d *SCD40Full) GetTemperatureOffset() (float64, error) {
	w, err := d.readIdle(scd40CmdGetTemperatureOffset, 1, scd40CmdTime)
	if err != nil {
		return 0, err
	}
	return 175 * float64(w[0]) / 65536, nil
}

// SetAltitude sets the sensor altitude in m above sea level (0x2427, idle only).
func (d *SCD40Full) SetAltitude(metres uint16) error {
	return d.writeIdle(scd40CmdSetAltitude, &metres, scd40CmdTime)
}

// GetAltitude reads the sensor altitude in m (0x2322, idle only).
func (d *SCD40Full) GetAltitude() (uint16, error) {
	w, err := d.readIdle(scd40CmdGetAltitude, 1, scd40CmdTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// SetAmbientPressure sets the ambient pressure in Pa (0xE000, allowed during measurement); it
// overrides the altitude compensation until the next power cycle or Reinit. Sent as
// round(pressurePa / 100) hPa, so 0–6 553 549 Pa is accepted.
func (d *SCD40Full) SetAmbientPressure(pressurePa uint32) error {
	if pressurePa > 6553549 {
		return ErrSCD40Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.commandArg(scd40CmdSetAmbientPressure, uint16((pressurePa+50)/100)); err != nil {
		return err
	}
	d.sleep(scd40CmdTime)
	return nil
}

// SetAutoCalibration enables or disables automatic self-calibration (0x2416, idle only); ASC
// is on by default and needs fresh air at least once a week.
func (d *SCD40Full) SetAutoCalibration(enabled bool) error {
	var v uint16
	if enabled {
		v = 1
	}
	return d.writeIdle(scd40CmdSetASC, &v, scd40CmdTime)
}

// GetAutoCalibration reports whether automatic self-calibration is enabled (0x2313, idle only).
func (d *SCD40Full) GetAutoCalibration() (bool, error) {
	w, err := d.readIdle(scd40CmdGetASC, 1, scd40CmdTime)
	if err != nil {
		return false, err
	}
	return w[0] != 0, nil
}

// ForceRecalibration performs a forced recalibration to ppm (0x362F, idle only, 400 ms) after
// > 3 minutes in the target mode at a homogeneous, known concentration. It returns the FRC
// correction in ppm (response word − 0x8000), or ErrSCD40Recalibration when the chip answers
// 0xFFFF.
func (d *SCD40Full) ForceRecalibration(ppm uint16) (int, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	var word uint16
	err := d.idle(func() error {
		if err := d.commandArg(scd40CmdForcedRecalibration, ppm); err != nil {
			return err
		}
		d.sleep(scd40FRCTime)
		w, err := d.readResponse(1)
		if err != nil {
			return err
		}
		word = w[0]
		return nil
	})
	if err != nil {
		return 0, err
	}
	if word == 0xFFFF {
		return 0, ErrSCD40Recalibration
	}
	return int(word) - 0x8000, nil
}

// PersistSettings stores offset, altitude and ASC in the EEPROM (0x3615, idle only, 800 ms);
// the EEPROM endures at least 2000 write cycles.
func (d *SCD40Full) PersistSettings() error {
	return d.writeIdle(scd40CmdPersistSettings, nil, scd40PersistTime)
}

// SerialNumber reads the 48-bit serial number word0<<32 | word1<<16 | word2 (0x3682, idle
// only).
func (d *SCD40Full) SerialNumber() (uint64, error) {
	w, err := d.readIdle(scd40CmdSerialNumber, 3, scd40CmdTime)
	if err != nil {
		return 0, err
	}
	return uint64(w[0])<<32 | uint64(w[1])<<16 | uint64(w[2]), nil
}

// SelfTest runs the self test (0x3639, idle only, blocks 10 s) and reports true when no
// malfunction was detected.
func (d *SCD40Full) SelfTest() (bool, error) {
	w, err := d.readIdle(scd40CmdSelfTest, 1, scd40SelfTestTime)
	if err != nil {
		return false, err
	}
	return w[0] == 0, nil
}

// FactoryReset resets the EEPROM settings and the FRC/ASC history (0x3632, idle only, 1.2 s).
func (d *SCD40Full) FactoryReset() error {
	return d.writeIdle(scd40CmdFactoryReset, nil, scd40FactoryResetTime)
}

// Reinit reloads the settings from the EEPROM (0x3646, idle only, 20 ms).
func (d *SCD40Full) Reinit() error {
	return d.writeIdle(scd40CmdReinit, nil, scd40ReinitTime)
}

// ReadWord is a raw read: write a 16-bit command, wait 1 ms and read one CRC-checked word.
// No idle handling.
func (d *SCD40Full) ReadWord(command uint16) (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(command, 1, scd40CmdTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// WriteWord is a raw write: a 16-bit command with a 16-bit argument and its CRC. No idle
// handling.
func (d *SCD40Full) WriteWord(command, value uint16) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.commandArg(command, value); err != nil {
		return err
	}
	d.sleep(scd40CmdTime)
	return nil
}
