// SCD41 photoacoustic CO₂, temperature and humidity sensor (Sensirion).
//
// The SCD41 speaks a command protocol on I²C (fixed address 0x62): a 16-bit command is written
// MSB first, optionally followed by a 16-bit argument and its CRC-8; a response is read in a
// separate transaction after the command execution time as 16-bit words, each followed by a
// CRC-8 (polynomial 0x31, init 0xFF). There is no register file, so the driver uses a plain
// Connection. Keep the bus at 100 kHz or below.
//
// Settings commands are only accepted in idle mode; SCD41Full stops (500 ms, the pending
// sample is lost) and restarts a running measurement around every idle-only command. Settings
// live in RAM until PersistSettings stores them in the EEPROM.
//
// Unlike the SCD40, the SCD41 also supports on-demand single-shot measurements
// (MeasureSingleShot, 5 s; MeasureSingleShotRHTOnly, 50 ms).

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
	scd41CmdStartPeriodic         uint16 = 0x21B1
	scd41CmdReadMeasurement       uint16 = 0xEC05
	scd41CmdStopPeriodic          uint16 = 0x3F86
	scd41CmdSetTemperatureOffset  uint16 = 0x241D
	scd41CmdGetTemperatureOffset  uint16 = 0x2318
	scd41CmdSetAltitude           uint16 = 0x2427
	scd41CmdGetAltitude           uint16 = 0x2322
	scd41CmdSetAmbientPressure    uint16 = 0xE000
	scd41CmdForcedRecalibration   uint16 = 0x362F
	scd41CmdSetASC                uint16 = 0x2416
	scd41CmdGetASC                uint16 = 0x2313
	scd41CmdStartLowPowerPeriodic uint16 = 0x21AC
	scd41CmdDataReady             uint16 = 0xE4B8
	scd41CmdPersistSettings       uint16 = 0x3615
	scd41CmdSerialNumber          uint16 = 0x3682
	scd41CmdSelfTest              uint16 = 0x3639
	scd41CmdFactoryReset          uint16 = 0x3632
	scd41CmdReinit                uint16 = 0x3646
	scd41CmdMeasureSingleShot     uint16 = 0x219D
	scd41CmdMeasureSingleShotRHT  uint16 = 0x2196
)

const (
	scd41CmdTime          = time.Millisecond
	scd41StopTime         = 500 * time.Millisecond
	scd41FRCTime          = 400 * time.Millisecond
	scd41PersistTime      = 800 * time.Millisecond
	scd41SelfTestTime     = 10 * time.Second
	scd41FactoryResetTime = 1200 * time.Millisecond
	scd41ReinitTime       = 20 * time.Millisecond
	scd41SingleShotTime   = 5 * time.Second
	scd41SingleShotRHTime = 50 * time.Millisecond
	scd41Poll             = 100 * time.Millisecond
	scd41Timeout          = 6 * time.Second
	scd41TimeoutLowPower  = 35 * time.Second
)

type scd41Mode int

const (
	scd41Idle scd41Mode = iota
	scd41Periodic
	scd41LowPower
)

// SCD41Address is the fixed 7-bit I²C address.
const SCD41Address uint8 = 0x62

var (
	// ErrSCD41CRC is returned when the CRC-8 of a response word is wrong.
	ErrSCD41CRC = errors.New("scd41: CRC error")
	// ErrSCD41Timeout is returned when no new measurement arrives within the timeout.
	ErrSCD41Timeout = errors.New("scd41: no new measurement")
	// ErrSCD41Argument is returned for an argument out of range.
	ErrSCD41Argument = errors.New("scd41: invalid argument")
	// ErrSCD41Recalibration is returned when a forced recalibration fails (0xFFFF).
	ErrSCD41Recalibration = errors.New("scd41: forced recalibration failed")
)

// SCD41Measurement holds one measurement.
type SCD41Measurement struct {
	CO2Ppm       float64 // CO₂ concentration, ppm
	TemperatureC float64 // temperature, °C (temperature offset applied)
	HumidityRH   float64 // relative humidity, %RH
}

// SCD41CRC8 is the Sensirion CRC-8 (polynomial 0x31, init 0xFF; CRC(0xBEEF) = 0x92).
func SCD41CRC8(data []byte) byte {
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

// SCD41Minimal starts the periodic measurement and reads CO₂, temperature and humidity.
// Chip defaults (not rewritten): a sample every 5 s, temperature offset 4 °C, altitude 0 m,
// ASC on. All methods are safe for concurrent use.
type SCD41Minimal struct {
	conn connection.Connection
	mu   sync.Mutex
	mode scd41Mode

	sleep func(time.Duration)
	now   func() time.Time
}

// NewSCD41Minimal creates the driver for a plain I²C Connection bound to 0x62 (no bus access).
func NewSCD41Minimal(conn connection.Connection) (*SCD41Minimal, error) {
	if conn == nil {
		return nil, ErrSCD41Argument
	}
	return &SCD41Minimal{conn: conn, sleep: time.Sleep, now: time.Now}, nil
}

func (d *SCD41Minimal) command(cmd uint16) error {
	return d.conn.Write([]byte{byte(cmd >> 8), byte(cmd)})
}

func (d *SCD41Minimal) commandArg(cmd, arg uint16) error {
	a := []byte{byte(arg >> 8), byte(arg)}
	return d.conn.Write([]byte{byte(cmd >> 8), byte(cmd), a[0], a[1], SCD41CRC8(a)})
}

func (d *SCD41Minimal) readResponse(n int) ([]uint16, error) {
	b, err := d.conn.Read(3 * n)
	if err != nil {
		return nil, err
	}
	if len(b) != 3*n {
		return nil, fmt.Errorf("scd41: short read (%d of %d bytes)", len(b), 3*n)
	}
	words := make([]uint16, n)
	for i := range words {
		if SCD41CRC8(b[3*i:3*i+2]) != b[3*i+2] {
			return nil, ErrSCD41CRC
		}
		words[i] = binary.BigEndian.Uint16(b[3*i:])
	}
	return words, nil
}

func (d *SCD41Minimal) readWords(cmd uint16, n int, wait time.Duration) ([]uint16, error) {
	if err := d.command(cmd); err != nil {
		return nil, err
	}
	d.sleep(wait)
	return d.readResponse(n)
}

func (d *SCD41Minimal) start(mode scd41Mode) error {
	cmd := scd41CmdStartPeriodic
	if mode == scd41LowPower {
		cmd = scd41CmdStartLowPowerPeriodic
	}
	if err := d.command(cmd); err != nil {
		return err
	}
	d.mode = mode
	return nil
}

func (d *SCD41Minimal) stop() error {
	if err := d.command(scd41CmdStopPeriodic); err != nil {
		return err
	}
	d.sleep(scd41StopTime)
	d.mode = scd41Idle
	return nil
}

func (d *SCD41Minimal) dataReady() (bool, error) {
	w, err := d.readWords(scd41CmdDataReady, 1, scd41CmdTime)
	if err != nil {
		return false, err
	}
	return w[0]&0x07FF != 0, nil
}

func (d *SCD41Minimal) readMeasurement() (SCD41Measurement, error) {
	w, err := d.readWords(scd41CmdReadMeasurement, 3, scd41CmdTime)
	if err != nil {
		return SCD41Measurement{}, err
	}
	return SCD41Measurement{
		CO2Ppm:       float64(w[0]),
		TemperatureC: -45 + 175*float64(w[1])/65536,
		HumidityRH:   100 * float64(w[2]) / 65536,
	}, nil
}

// Init stops a running measurement (500 ms), reads the serial number (presence check) and
// starts the standard periodic measurement (a sample every 5 s).
func (d *SCD41Minimal) Init() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.mode = scd41Idle
	if err := d.command(scd41CmdStopPeriodic); err != nil {
		return err
	}
	d.sleep(scd41StopTime)
	if _, err := d.readWords(scd41CmdSerialNumber, 3, scd41CmdTime); err != nil {
		return err
	}
	return d.start(scd41Periodic)
}

// Read waits for the next sample (data-ready polled every 100 ms for up to 6 s, 35 s in
// low-power periodic mode), reads the 9-byte measurement and verifies all three CRCs.
func (d *SCD41Minimal) Read() (SCD41Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.read()
}

func (d *SCD41Minimal) read() (SCD41Measurement, error) {
	timeout := scd41Timeout
	if d.mode == scd41LowPower {
		timeout = scd41TimeoutLowPower
	}
	start := d.now()
	for {
		ready, err := d.dataReady()
		if err != nil {
			return SCD41Measurement{}, err
		}
		if ready {
			return d.readMeasurement()
		}
		if d.now().Sub(start) >= timeout {
			return SCD41Measurement{}, ErrSCD41Timeout
		}
		d.sleep(scd41Poll)
	}
}

// SCD41Full extends SCD41Minimal with single values, the data-ready status, standard and
// low-power periodic modes, single-shot measurements, temperature offset, altitude and ambient
// pressure compensation, automatic self-calibration, forced recalibration, EEPROM persistence,
// serial number, self test, factory reset, reinit and raw command access.
//
// Idle-only commands (every setter and getter except SetAmbientPressure, plus FRC, persist,
// serial number, self test, factory reset, reinit and the single-shot measurements) stop a running measurement first
// (500 ms, the pending sample is lost) and restart it in the same mode afterwards.
type SCD41Full struct {
	*SCD41Minimal
}

// NewSCD41Full creates the driver for a plain I²C Connection bound to 0x62 (no bus access).
func NewSCD41Full(conn connection.Connection) (*SCD41Full, error) {
	m, err := NewSCD41Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &SCD41Full{m}, nil
}

// idle runs fn in idle mode: a running measurement is stopped first and restarted in the same
// mode afterwards (also when fn failed). The caller holds the lock.
func (d *SCD41Full) idle(fn func() error) error {
	mode := d.mode
	if mode != scd41Idle {
		if err := d.stop(); err != nil {
			return err
		}
	}
	err := fn()
	if mode != scd41Idle {
		if rerr := d.start(mode); err == nil {
			err = rerr
		}
	}
	return err
}

func (d *SCD41Full) writeIdle(cmd uint16, arg *uint16, wait time.Duration) error {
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

func (d *SCD41Full) readIdle(cmd uint16, n int, wait time.Duration) ([]uint16, error) {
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
func (d *SCD41Full) ReadCO2() (float64, error) {
	m, err := d.Read()
	return m.CO2Ppm, err
}

// ReadTemperature waits for a fresh sample and returns the temperature in °C.
func (d *SCD41Full) ReadTemperature() (float64, error) {
	m, err := d.Read()
	return m.TemperatureC, err
}

// ReadHumidity waits for a fresh sample and returns the relative humidity in %RH.
func (d *SCD41Full) ReadHumidity() (float64, error) {
	m, err := d.Read()
	return m.HumidityRH, err
}

// DataReady reports whether a new measurement can be read (0xE4B8, 11 low bits not all 0).
func (d *SCD41Full) DataReady() (bool, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.dataReady()
}

// ReadMeasurement reads the measurement without waiting (0xEC05); call after DataReady. Each
// sample can be read only once.
func (d *SCD41Full) ReadMeasurement() (SCD41Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.readMeasurement()
}

// StartPeriodic starts the standard periodic measurement (0x21B1, a sample every 5 s); a
// running measurement is stopped first (500 ms).
func (d *SCD41Full) StartPeriodic() error {
	return d.startMode(scd41Periodic)
}

// StartLowPowerPeriodic starts the low-power periodic measurement (0x21AC, about every 30 s);
// a running measurement is stopped first (500 ms).
func (d *SCD41Full) StartLowPowerPeriodic() error {
	return d.startMode(scd41LowPower)
}

func (d *SCD41Full) startMode(mode scd41Mode) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.mode != scd41Idle {
		if err := d.stop(); err != nil {
			return err
		}
	}
	return d.start(mode)
}

// StopPeriodic stops the periodic measurement (0x3F86) and waits 500 ms.
func (d *SCD41Full) StopPeriodic() error {
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.stop()
}

func (d *SCD41Full) singleShot(cmd uint16, wait time.Duration) (SCD41Measurement, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	var m SCD41Measurement
	err := d.idle(func() error {
		if err := d.command(cmd); err != nil {
			return err
		}
		d.sleep(wait)
		var err error
		m, err = d.readMeasurement()
		return err
	})
	if err != nil {
		return SCD41Measurement{}, err
	}
	return m, nil
}

// MeasureSingleShot takes an on-demand CO₂, temperature and humidity measurement (0x219D,
// idle only). A running periodic measurement is stopped first (500 ms) and restarted
// afterwards. Waits 5 s, then reads the measurement. Discard the first two single-shot
// readings after a power-up.
func (d *SCD41Full) MeasureSingleShot() (SCD41Measurement, error) {
	return d.singleShot(scd41CmdMeasureSingleShot, scd41SingleShotTime)
}

// MeasureSingleShotRHTOnly takes an on-demand temperature and humidity measurement (0x2196,
// idle only). A running periodic measurement is stopped first (500 ms) and restarted
// afterwards. Waits 50 ms, then reads the measurement and returns the temperature in °C and
// the relative humidity in %RH (the CO₂ word is 0 and is dropped).
func (d *SCD41Full) MeasureSingleShotRHTOnly() (temperatureC, humidityRH float64, err error) {
	m, err := d.singleShot(scd41CmdMeasureSingleShotRHT, scd41SingleShotRHTime)
	return m.TemperatureC, m.HumidityRH, err
}

// SetTemperatureOffset sets the temperature offset in K (0x241D, idle only); only temperature
// and humidity are affected. Sent as round(kelvin × 65536 / 175); the chip default is 4 K.
func (d *SCD41Full) SetTemperatureOffset(kelvin float64) error {
	if !(kelvin >= 0) {
		return ErrSCD41Argument
	}
	raw := kelvin*65536/175 + 0.5
	if raw >= 65536 {
		return ErrSCD41Argument
	}
	v := uint16(raw)
	return d.writeIdle(scd41CmdSetTemperatureOffset, &v, scd41CmdTime)
}

// GetTemperatureOffset reads the temperature offset in K (0x2318, idle only).
func (d *SCD41Full) GetTemperatureOffset() (float64, error) {
	w, err := d.readIdle(scd41CmdGetTemperatureOffset, 1, scd41CmdTime)
	if err != nil {
		return 0, err
	}
	return 175 * float64(w[0]) / 65536, nil
}

// SetAltitude sets the sensor altitude in m above sea level (0x2427, idle only).
func (d *SCD41Full) SetAltitude(metres uint16) error {
	return d.writeIdle(scd41CmdSetAltitude, &metres, scd41CmdTime)
}

// GetAltitude reads the sensor altitude in m (0x2322, idle only).
func (d *SCD41Full) GetAltitude() (uint16, error) {
	w, err := d.readIdle(scd41CmdGetAltitude, 1, scd41CmdTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// SetAmbientPressure sets the ambient pressure in Pa (0xE000, allowed during measurement); it
// overrides the altitude compensation until the next power cycle or Reinit. Sent as
// round(pressurePa / 100) hPa, so 0–6 553 549 Pa is accepted.
func (d *SCD41Full) SetAmbientPressure(pressurePa uint32) error {
	if pressurePa > 6553549 {
		return ErrSCD41Argument
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.commandArg(scd41CmdSetAmbientPressure, uint16((pressurePa+50)/100)); err != nil {
		return err
	}
	d.sleep(scd41CmdTime)
	return nil
}

// SetAutoCalibration enables or disables automatic self-calibration (0x2416, idle only); ASC
// is on by default and needs fresh air at least once a week.
func (d *SCD41Full) SetAutoCalibration(enabled bool) error {
	var v uint16
	if enabled {
		v = 1
	}
	return d.writeIdle(scd41CmdSetASC, &v, scd41CmdTime)
}

// GetAutoCalibration reports whether automatic self-calibration is enabled (0x2313, idle only).
func (d *SCD41Full) GetAutoCalibration() (bool, error) {
	w, err := d.readIdle(scd41CmdGetASC, 1, scd41CmdTime)
	if err != nil {
		return false, err
	}
	return w[0] != 0, nil
}

// ForceRecalibration performs a forced recalibration to ppm (0x362F, idle only, 400 ms) after
// > 3 minutes in the target mode at a homogeneous, known concentration. It returns the FRC
// correction in ppm (response word − 0x8000), or ErrSCD41Recalibration when the chip answers
// 0xFFFF.
func (d *SCD41Full) ForceRecalibration(ppm uint16) (int, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	var word uint16
	err := d.idle(func() error {
		if err := d.commandArg(scd41CmdForcedRecalibration, ppm); err != nil {
			return err
		}
		d.sleep(scd41FRCTime)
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
		return 0, ErrSCD41Recalibration
	}
	return int(word) - 0x8000, nil
}

// PersistSettings stores offset, altitude and ASC in the EEPROM (0x3615, idle only, 800 ms);
// the EEPROM endures at least 2000 write cycles.
func (d *SCD41Full) PersistSettings() error {
	return d.writeIdle(scd41CmdPersistSettings, nil, scd41PersistTime)
}

// SerialNumber reads the 48-bit serial number word0<<32 | word1<<16 | word2 (0x3682, idle
// only).
func (d *SCD41Full) SerialNumber() (uint64, error) {
	w, err := d.readIdle(scd41CmdSerialNumber, 3, scd41CmdTime)
	if err != nil {
		return 0, err
	}
	return uint64(w[0])<<32 | uint64(w[1])<<16 | uint64(w[2]), nil
}

// SelfTest runs the self test (0x3639, idle only, blocks 10 s) and reports true when no
// malfunction was detected.
func (d *SCD41Full) SelfTest() (bool, error) {
	w, err := d.readIdle(scd41CmdSelfTest, 1, scd41SelfTestTime)
	if err != nil {
		return false, err
	}
	return w[0] == 0, nil
}

// FactoryReset resets the EEPROM settings and the FRC/ASC history (0x3632, idle only, 1.2 s).
func (d *SCD41Full) FactoryReset() error {
	return d.writeIdle(scd41CmdFactoryReset, nil, scd41FactoryResetTime)
}

// Reinit reloads the settings from the EEPROM (0x3646, idle only, 20 ms).
func (d *SCD41Full) Reinit() error {
	return d.writeIdle(scd41CmdReinit, nil, scd41ReinitTime)
}

// ReadWord is a raw read: write a 16-bit command, wait 1 ms and read one CRC-checked word.
// No idle handling.
func (d *SCD41Full) ReadWord(command uint16) (uint16, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	w, err := d.readWords(command, 1, scd41CmdTime)
	if err != nil {
		return 0, err
	}
	return w[0], nil
}

// WriteWord is a raw write: a 16-bit command with a 16-bit argument and its CRC. No idle
// handling.
func (d *SCD41Full) WriteWord(command, value uint16) error {
	d.mu.Lock()
	defer d.mu.Unlock()
	if err := d.commandArg(command, value); err != nil {
		return err
	}
	d.sleep(scd41CmdTime)
	return nil
}
