package temperature

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// STDS75 register pointers.
const (
	stds75RegTemp uint8 = 0x00
	stds75RegConf uint8 = 0x01
	stds75RegThys uint8 = 0x02
	stds75RegTos  uint8 = 0x03
)

// CONF (0x01) bits.
const (
	stds75ConfShutdown uint8 = 0x01
	stds75ConfM        uint8 = 0x02
	stds75ConfPol      uint8 = 0x04
	stds75ConfFTShift  uint8 = 3
	stds75ConfFTMask   uint8 = 0x18
	stds75ConfRCShift  uint8 = 5
	stds75ConfRCMask   uint8 = 0x60
	stds75ConfWritable uint8 = 0x7F // bit 7 reserved, kept 0
)

const (
	stds75TempLsb  = 1.0 / 256
	stds75LimitLsb = 0.0625
	stds75LimitMin = -55.0
	stds75LimitMax = 125.0
)

var stds75FaultTolerances = [4]uint8{1, 2, 4, 6}

// stds75ConversionTimes holds the datasheet maximum conversion time in
// seconds for 9, 10, 11 and 12-bit resolution.
var stds75ConversionTimes = [4]float32{0.15, 0.3, 0.6, 1.2}

// STDS75I2CAddress is the default 7-bit I²C address (A2 = A1 = A0 = GND). The
// address pins select any address in 0x48-0x4F.
const STDS75I2CAddress uint8 = 0x48

// ErrSTDS75InvalidFaultTolerance is returned by SetFaultTolerance for a count other
// than 1, 2, 4 or 6.
var ErrSTDS75InvalidFaultTolerance = errors.New("STDS75: fault tolerance must be 1, 2, 4 or 6")

// ErrSTDS75InvalidResolution is returned by SetResolution for a bit count
// outside 9-12.
var ErrSTDS75InvalidResolution = errors.New("STDS75: resolution must be 9..12 bits")

func stds75Signed(value uint16, bits uint) int16 {
	sign := int32(1) << (bits - 1)
	return int16((int32(value) ^ sign) - sign)
}

// stds75EncodeLimit converts °C to a TOS/THYS word: rounded to 0.0625 °C,
// clamped to -55…+125 °C, 12 bits in bits 15:4.
func stds75EncodeLimit(celsius float32) uint16 {
	if celsius < stds75LimitMin {
		celsius = stds75LimitMin
	}
	if celsius > stds75LimitMax {
		celsius = stds75LimitMax
	}
	steps := celsius / stds75LimitLsb
	var counts int32
	if steps >= 0 {
		counts = int32(steps + 0.5)
	} else {
		counts = -int32(-steps + 0.5)
	}
	return uint16((counts & 0xFFF) << 4)
}

// STDS75Minimal is the minimal STDS75 interface: read the temperature.
//
// STDS75 digital temperature sensor and thermal watchdog (STMicroelectronics):
// selectable 9-12-bit resolution (0.5 °C down to 0.0625 °C, default 9 bit),
// continuous conversion (150 ms at 9 bit up to 1200 ms at 12 bit). Registers are
// addressed through a 1-byte pointer; TEMP, THYS and TOS are 16-bit
// big-endian, CONF is one byte.
type STDS75Minimal struct {
	conn connection.RegisterConnection
}

// NewSTDS75Minimal creates an STDS75Minimal. It makes no bus access — the
// power-on default (9-bit, continuous conversion, comparator mode, active low,
// fault tolerance 1, TOS 80 °C, THYS 75 °C) already serves the primary use case.
func NewSTDS75Minimal(conn connection.RegisterConnection) *STDS75Minimal {
	return &STDS75Minimal{conn: conn}
}

func (d *STDS75Minimal) readWord(reg uint8) (uint16, error) {
	b, err := d.conn.ReadReg(uint32(reg), 2)
	if err != nil {
		return 0, err
	}
	return uint16(b[0])<<8 | uint16(b[1]), nil
}

func (d *STDS75Minimal) writeWord(reg uint8, value uint16) error {
	return d.conn.WriteReg(uint32(reg), []byte{byte(value >> 8), byte(value)})
}

func (d *STDS75Minimal) readRaw() (int16, error) {
	w, err := d.readWord(stds75RegTemp)
	if err != nil {
		return 0, err
	}
	return stds75Signed(w, 16), nil
}

// ReadTemperature reads the temperature in °C (two's-complement TEMP word / 256;
// the LSB follows the resolution, 0.5 °C at the default 9 bit).
func (d *STDS75Minimal) ReadTemperature() (float32, error) {
	raw, err := d.readRaw()
	if err != nil {
		return 0, err
	}
	return float32(raw) * stds75TempLsb, nil
}

// STDS75Full extends STDS75Minimal with the raw value, the CONF register,
// the resolution, the TOS/THYS limits, fault tolerance, polarity, thermostat
// mode, shutdown/wake and the OS/INT interrupt API. Every configuration change is a read-modify-write on
// a shadow copy of CONF, so unrelated bits are preserved.
type STDS75Full struct {
	*STDS75Minimal

	mu          sync.Mutex
	conf        uint8
	alertActive bool
	callback    func(float32)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewSTDS75Full creates an STDS75Full and reads CONF once to initialise the
// shadow copy.
func NewSTDS75Full(conn connection.RegisterConnection) (*STDS75Full, error) {
	d := &STDS75Full{STDS75Minimal: NewSTDS75Minimal(conn)}
	if _, err := d.ReadConfig(); err != nil {
		return nil, err
	}
	return d, nil
}

// ReadRaw reads the raw signed 16-bit register value (temperature = raw / 256 °C).
func (d *STDS75Full) ReadRaw() (int16, error) { return d.readRaw() }

// ReadConfig reads the CONF register (reset value 0x00) and refreshes the
// shadow copy.
func (d *STDS75Full) ReadConfig() (uint8, error) {
	b, err := d.conn.ReadReg(uint32(stds75RegConf), 1)
	if err != nil {
		return 0, err
	}
	d.mu.Lock()
	d.conf = b[0] & stds75ConfWritable
	d.mu.Unlock()
	return b[0], nil
}

// WriteConfig writes the CONF register; the reserved bit 7 is forced to 0.
func (d *STDS75Full) WriteConfig(value uint8) error {
	value &= stds75ConfWritable
	if err := d.conn.WriteReg(uint32(stds75RegConf), []byte{value}); err != nil {
		return err
	}
	d.mu.Lock()
	d.conf = value
	d.mu.Unlock()
	return nil
}

func (d *STDS75Full) updateConf(clear, set uint8) error {
	d.mu.Lock()
	value := (d.conf &^ clear) | set
	d.mu.Unlock()
	return d.WriteConfig(value)
}

func (d *STDS75Full) getLimit(reg uint8) (float32, error) {
	w, err := d.readWord(reg)
	if err != nil {
		return 0, err
	}
	return float32(stds75Signed(w>>4, 12)) * stds75LimitLsb, nil
}

// SetResolution sets the temperature resolution (RC1:RC0) to 9, 10, 11 or 12
// bits (LSB 0.5 / 0.25 / 0.125 / 0.0625 °C). The conversion time follows the
// setting; see ConversionTime. Any other value returns ErrSTDS75InvalidResolution.
func (d *STDS75Full) SetResolution(bits uint8) error {
	if bits < 9 || bits > 12 {
		return ErrSTDS75InvalidResolution
	}
	return d.updateConf(stds75ConfRCMask, (bits-9)<<stds75ConfRCShift)
}

// GetResolution reads CONF and returns the configured resolution in bits (9-12).
func (d *STDS75Full) GetResolution() (uint8, error) {
	c, err := d.ReadConfig()
	if err != nil {
		return 0, err
	}
	return 9 + (c&stds75ConfRCMask)>>stds75ConfRCShift, nil
}

// ConversionTime returns the conversion time in seconds for the configured
// resolution (datasheet maximum: 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 /
// 12 bit) from the CONF shadow; no bus access.
func (d *STDS75Full) ConversionTime() float32 {
	d.mu.Lock()
	defer d.mu.Unlock()
	return stds75ConversionTimes[(d.conf&stds75ConfRCMask)>>stds75ConfRCShift]
}

// SetTos sets the over-temperature limit TOS (reset 80 °C),
// rounded to 0.0625 °C and clamped to -55…+125 °C.
func (d *STDS75Full) SetTos(celsius float32) error {
	return d.writeWord(stds75RegTos, stds75EncodeLimit(celsius))
}

// GetTos reads the over-temperature limit TOS in °C.
func (d *STDS75Full) GetTos() (float32, error) { return d.getLimit(stds75RegTos) }

// SetThys sets the hysteresis limit THYS (reset 75 °C), rounded to
// 0.0625 °C and clamped to -55…+125 °C.
func (d *STDS75Full) SetThys(celsius float32) error {
	return d.writeWord(stds75RegThys, stds75EncodeLimit(celsius))
}

// GetThys reads the hysteresis limit THYS in °C.
func (d *STDS75Full) GetThys() (float32, error) { return d.getLimit(stds75RegThys) }

// SetFaultTolerance sets the number of consecutive faults (1, 2, 4 or 6
// conversions) that activate OS/INT; any other count returns
// ErrSTDS75InvalidFaultTolerance.
func (d *STDS75Full) SetFaultTolerance(count uint8) error {
	for code, c := range stds75FaultTolerances {
		if c == count {
			return d.updateConf(stds75ConfFTMask, uint8(code)<<stds75ConfFTShift)
		}
	}
	return ErrSTDS75InvalidFaultTolerance
}

// SetPolarity sets the OS/INT output polarity (POL): true for active high,
// false for active low (default).
func (d *STDS75Full) SetPolarity(activeHigh bool) error {
	var set uint8
	if activeHigh {
		set = stds75ConfPol
	}
	return d.updateConf(stds75ConfPol, set)
}

// SetThermostatMode selects the thermostat mode (M): true for interrupt
// mode, false for comparator mode (default).
func (d *STDS75Full) SetThermostatMode(interrupt bool) error {
	var set uint8
	if interrupt {
		set = stds75ConfM
	}
	return d.updateConf(stds75ConfM, set)
}

// Shutdown enters shutdown mode (SD = 1); it also clears an
// interrupt-mode alert.
func (d *STDS75Full) Shutdown() error { return d.updateConf(0, stds75ConfShutdown) }

// Wake returns to continuous conversion (SD = 0); the first result is
// available after one conversion time.
func (d *STDS75Full) Wake() error { return d.updateConf(stds75ConfShutdown, 0) }

// IsShutdown reads CONF and reports whether SD (bit 0) is set.
func (d *STDS75Full) IsShutdown() (bool, error) {
	c, err := d.ReadConfig()
	if err != nil {
		return false, err
	}
	return c&stds75ConfShutdown != 0, nil
}

// PollInterrupt reads TEMP (which also clears an interrupt-mode alert),
// then TOS and THYS, and updates the driver's alert model: active when the
// temperature exceeds TOS, inactive again once it falls to or below THYS
// (the fault tolerance is not modelled). It reports the modelled state.
func (d *STDS75Full) PollInterrupt() (bool, error) {
	t, err := d.ReadTemperature()
	if err != nil {
		return false, err
	}
	tos, err := d.GetTos()
	if err != nil {
		return false, err
	}
	thys, err := d.GetThys()
	if err != nil {
		return false, err
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if t > tos {
		d.alertActive = true
	} else if t <= thys {
		d.alertActive = false
	}
	return d.alertActive, nil
}

// OnInterrupt subscribes callback to OS/INT events; it receives the temperature
// in °C. With the connection's IntPin wired, it fires on every active OS edge
// (falling for active low, rising for active high, following POL).
// Otherwise a polling goroutine (one conversion time per poll) calls back while PollInterrupt reports an
// active alert state.
func (d *STDS75Full) OnInterrupt(callback func(temperatureC float32)) error {
	d.mu.Lock()
	if d.unsubscribe != nil {
		d.unsubscribe()
		d.unsubscribe = nil
	}
	if d.pollPin != nil {
		_ = d.pollPin.Close()
		d.pollPin = nil
	}
	d.callback = callback
	activeHigh := d.conf&stds75ConfPol != 0
	d.mu.Unlock()

	trigger := connection.Falling
	pin := d.conn.IntPin()
	if pin == nil {
		poll := connection.NewPollingInputPin(time.Duration(d.ConversionTime() * float32(time.Second)))
		d.mu.Lock()
		d.pollPin = poll
		d.mu.Unlock()
		pin = poll
	} else if activeHigh {
		trigger = connection.Rising
	}
	unsub := pin.OnEdge(trigger, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops delivery.
func (d *STDS75Full) OffInterrupt() error {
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

func (d *STDS75Full) handleEdge() {
	d.mu.Lock()
	cb := d.callback
	polling := d.pollPin != nil
	d.mu.Unlock()
	if cb == nil {
		return
	}
	if polling {
		active, err := d.PollInterrupt()
		if err != nil || !active {
			return
		}
	}
	t, err := d.ReadTemperature()
	if err != nil {
		return
	}
	cb(t)
}
