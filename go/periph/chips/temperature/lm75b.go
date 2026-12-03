package temperature

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// LM75B register pointers.
const (
	lm75bRegTemp  uint8 = 0x00
	lm75bRegConf  uint8 = 0x01
	lm75bRegThyst uint8 = 0x02
	lm75bRegTos   uint8 = 0x03
)

// Conf (0x01) bits.
const (
	lm75bConfShutdown    uint8 = 0x01
	lm75bConfOSCompInt   uint8 = 0x02
	lm75bConfOSPol       uint8 = 0x04
	lm75bConfOSFQueShift uint8 = 3
	lm75bConfOSFQueMask  uint8 = 0x18
	lm75bConfWritable    uint8 = 0x1F // bits 7:5 reserved, kept 0
)

const (
	lm75bTempLsb  = 0.125
	lm75bLimitLsb = 0.5
	lm75bLimitMin = -55.0
	lm75bLimitMax = 125.0
)

var lm75bFaultQueues = [4]uint8{1, 2, 4, 6}

// LM75BI2CAddress is the default 7-bit I²C address (A2 = A1 = A0 = GND). The
// address pins select any address in 0x48-0x4F.
const LM75BI2CAddress uint8 = 0x48

// ErrLM75BInvalidFaultQueue is returned by SetFaultQueue for a count other
// than 1, 2, 4 or 6.
var ErrLM75BInvalidFaultQueue = errors.New("LM75B: fault queue must be 1, 2, 4 or 6")

func lm75bSigned(value uint16, bits uint) int16 {
	sign := int32(1) << (bits - 1)
	return int16((int32(value) ^ sign) - sign)
}

// lm75bEncodeLimit converts °C to a Tos/Thyst word: rounded to 0.5 °C,
// clamped to -55…+125 °C, 9 bits in bits 15:7.
func lm75bEncodeLimit(celsius float32) uint16 {
	if celsius < lm75bLimitMin {
		celsius = lm75bLimitMin
	}
	if celsius > lm75bLimitMax {
		celsius = lm75bLimitMax
	}
	steps := celsius / lm75bLimitLsb
	var counts int32
	if steps >= 0 {
		counts = int32(steps + 0.5)
	} else {
		counts = -int32(-steps + 0.5)
	}
	return uint16((counts & 0x1FF) << 7)
}

// LM75BMinimal is the minimal LM75B interface: read the temperature.
//
// LM75B digital temperature sensor and thermal watchdog (NXP): 11-bit two's
// complement, 0.125 °C per LSB, one conversion every 100 ms. Registers are
// addressed through a 1-byte pointer; Temp, Thyst and Tos are 16-bit
// big-endian, Conf is one byte.
type LM75BMinimal struct {
	conn connection.RegisterConnection
}

// NewLM75BMinimal creates an LM75BMinimal. It makes no bus access — the
// power-on default (normal mode, comparator OS active low, fault queue 1,
// Tos 80 °C, Thyst 75 °C) already serves the primary use case.
func NewLM75BMinimal(conn connection.RegisterConnection) *LM75BMinimal {
	return &LM75BMinimal{conn: conn}
}

func (d *LM75BMinimal) readWord(reg uint8) (uint16, error) {
	b, err := d.conn.ReadReg(uint32(reg), 2)
	if err != nil {
		return 0, err
	}
	return uint16(b[0])<<8 | uint16(b[1]), nil
}

func (d *LM75BMinimal) writeWord(reg uint8, value uint16) error {
	return d.conn.WriteReg(uint32(reg), []byte{byte(value >> 8), byte(value)})
}

func (d *LM75BMinimal) readRaw() (int16, error) {
	w, err := d.readWord(lm75bRegTemp)
	if err != nil {
		return 0, err
	}
	return lm75bSigned(w>>5, 11), nil
}

// ReadTemperature reads the temperature in °C (11-bit two's complement,
// 0.125 °C per LSB).
func (d *LM75BMinimal) ReadTemperature() (float32, error) {
	raw, err := d.readRaw()
	if err != nil {
		return 0, err
	}
	return float32(raw) * lm75bTempLsb, nil
}

// LM75BFull extends LM75BMinimal with the raw count, the Conf register, the
// Tos/Thyst thresholds, fault queue, OS polarity and mode, shutdown/wake and
// the OS interrupt API. Every configuration change is a read-modify-write on
// a shadow copy of Conf, so unrelated bits are preserved.
type LM75BFull struct {
	*LM75BMinimal

	mu          sync.Mutex
	conf        uint8
	osActive    bool
	callback    func(float32)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewLM75BFull creates an LM75BFull and reads Conf once to initialise the
// shadow copy.
func NewLM75BFull(conn connection.RegisterConnection) (*LM75BFull, error) {
	d := &LM75BFull{LM75BMinimal: NewLM75BMinimal(conn)}
	if _, err := d.ReadConfig(); err != nil {
		return nil, err
	}
	return d, nil
}

// ReadRaw reads the raw signed 11-bit count (temperature = count × 0.125 °C).
func (d *LM75BFull) ReadRaw() (int16, error) { return d.readRaw() }

// ReadConfig reads the Conf register (reset value 0x00) and refreshes the
// shadow copy.
func (d *LM75BFull) ReadConfig() (uint8, error) {
	b, err := d.conn.ReadReg(uint32(lm75bRegConf), 1)
	if err != nil {
		return 0, err
	}
	d.mu.Lock()
	d.conf = b[0] & lm75bConfWritable
	d.mu.Unlock()
	return b[0], nil
}

// WriteConfig writes the Conf register; the reserved bits 7:5 are forced to 0.
func (d *LM75BFull) WriteConfig(value uint8) error {
	value &= lm75bConfWritable
	if err := d.conn.WriteReg(uint32(lm75bRegConf), []byte{value}); err != nil {
		return err
	}
	d.mu.Lock()
	d.conf = value
	d.mu.Unlock()
	return nil
}

func (d *LM75BFull) updateConf(clear, set uint8) error {
	d.mu.Lock()
	value := (d.conf &^ clear) | set
	d.mu.Unlock()
	return d.WriteConfig(value)
}

func (d *LM75BFull) getLimit(reg uint8) (float32, error) {
	w, err := d.readWord(reg)
	if err != nil {
		return 0, err
	}
	return float32(lm75bSigned(w>>7, 9)) * lm75bLimitLsb, nil
}

// SetTos sets the overtemperature shutdown threshold Tos (reset 80 °C),
// rounded to 0.5 °C and clamped to -55…+125 °C.
func (d *LM75BFull) SetTos(celsius float32) error {
	return d.writeWord(lm75bRegTos, lm75bEncodeLimit(celsius))
}

// GetTos reads the overtemperature shutdown threshold Tos in °C.
func (d *LM75BFull) GetTos() (float32, error) { return d.getLimit(lm75bRegTos) }

// SetThyst sets the hysteresis threshold Thyst (reset 75 °C), rounded to
// 0.5 °C and clamped to -55…+125 °C.
func (d *LM75BFull) SetThyst(celsius float32) error {
	return d.writeWord(lm75bRegThyst, lm75bEncodeLimit(celsius))
}

// GetThyst reads the hysteresis threshold Thyst in °C.
func (d *LM75BFull) GetThyst() (float32, error) { return d.getLimit(lm75bRegThyst) }

// SetFaultQueue sets the number of consecutive faults (1, 2, 4 or 6
// conversions of 100 ms) that activate OS; any other count returns
// ErrLM75BInvalidFaultQueue.
func (d *LM75BFull) SetFaultQueue(count uint8) error {
	for code, c := range lm75bFaultQueues {
		if c == count {
			return d.updateConf(lm75bConfOSFQueMask, uint8(code)<<lm75bConfOSFQueShift)
		}
	}
	return ErrLM75BInvalidFaultQueue
}

// SetOSPolarity sets the OS output polarity (OS_POL): true for active high,
// false for active low (default).
func (d *LM75BFull) SetOSPolarity(activeHigh bool) error {
	var set uint8
	if activeHigh {
		set = lm75bConfOSPol
	}
	return d.updateConf(lm75bConfOSPol, set)
}

// SetOSMode selects the OS output mode (OS_COMP_INT): true for interrupt
// mode, false for comparator mode (default).
func (d *LM75BFull) SetOSMode(interrupt bool) error {
	var set uint8
	if interrupt {
		set = lm75bConfOSCompInt
	}
	return d.updateConf(lm75bConfOSCompInt, set)
}

// Shutdown enters shutdown mode (SHUTDOWN = 1); it also resets an
// interrupt-mode OS output.
func (d *LM75BFull) Shutdown() error { return d.updateConf(0, lm75bConfShutdown) }

// Wake returns to normal mode (SHUTDOWN = 0); the next result is ready after
// at most 100 ms.
func (d *LM75BFull) Wake() error { return d.updateConf(lm75bConfShutdown, 0) }

// IsShutdown reads Conf and reports whether SHUTDOWN (bit 0) is set.
func (d *LM75BFull) IsShutdown() (bool, error) {
	c, err := d.ReadConfig()
	if err != nil {
		return false, err
	}
	return c&lm75bConfShutdown != 0, nil
}

// PollInterrupt reads Temp (which also resets an interrupt-mode OS output),
// then Tos and Thyst, and updates the driver's OS model: active when the
// temperature exceeds Tos, inactive again once it falls to or below Thyst
// (the fault queue is not modelled). It reports the modelled state.
func (d *LM75BFull) PollInterrupt() (bool, error) {
	t, err := d.ReadTemperature()
	if err != nil {
		return false, err
	}
	tos, err := d.GetTos()
	if err != nil {
		return false, err
	}
	thyst, err := d.GetThyst()
	if err != nil {
		return false, err
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if t > tos {
		d.osActive = true
	} else if t <= thyst {
		d.osActive = false
	}
	return d.osActive, nil
}

// OnInterrupt subscribes callback to OS events; it receives the temperature
// in °C. With the connection's IntPin wired, it fires on every active OS edge
// (falling for active low, rising for active high, following OS_POL).
// Otherwise a 1 s polling goroutine calls back while PollInterrupt reports an
// active OS state.
func (d *LM75BFull) OnInterrupt(callback func(temperatureC float32)) error {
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
	activeHigh := d.conf&lm75bConfOSPol != 0
	d.mu.Unlock()

	trigger := connection.Falling
	pin := d.conn.IntPin()
	if pin == nil {
		poll := connection.NewPollingInputPin(time.Second)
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
func (d *LM75BFull) OffInterrupt() error {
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

func (d *LM75BFull) handleEdge() {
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
