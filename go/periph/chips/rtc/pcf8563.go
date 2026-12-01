package rtc

import (
	"errors"
	"fmt"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCF8563 register addresses (0x00-0x0F).
const (
	pcf8563RegControlStatus1 uint8 = 0x00
	pcf8563RegControlStatus2 uint8 = 0x01
	pcf8563RegVLSeconds      uint8 = 0x02
	pcf8563RegCenturyMonths  uint8 = 0x07
	pcf8563RegMinuteAlarm    uint8 = 0x09
	pcf8563RegClkoutControl  uint8 = 0x0D
	pcf8563RegTimerControl   uint8 = 0x0E
	pcf8563RegTimer          uint8 = 0x0F
)

// Control_status_1/Control_status_2 and register bit fields.
const (
	pcf8563CS1Stop  uint8 = 0x20
	pcf8563CS1TestC uint8 = 0x08

	pcf8563CS2TITP   uint8 = 0x10
	pcf8563CS2AF     uint8 = 0x08
	pcf8563CS2TF     uint8 = 0x04
	pcf8563CS2AIE    uint8 = 0x02
	pcf8563CS2TIE    uint8 = 0x01
	pcf8563CS2Flags  uint8 = 0x0C // AF|TF: write 0 clears, 1 keeps
	pcf8563CS2Config uint8 = 0x13 // TI_TP|AIE|TIE

	pcf8563VL            uint8 = 0x80
	pcf8563Century       uint8 = 0x80
	pcf8563AlarmAE       uint8 = 0x80
	pcf8563ClkoutFE      uint8 = 0x80
	pcf8563TimerTE       uint8 = 0x80
	pcf8563TimerTD1_60Hz uint8 = 0x03
)

// PCF8563Address is the fixed 7-bit I²C address.
const PCF8563Address uint8 = 0x51

// PCF8563 interrupt sources for PollInterrupt/EnableInterrupt/
// DisableInterrupt; combine with bitwise OR. The values equal the AF / TF
// bits of Control_status_2.
const (
	PCF8563SourceAlarm uint8 = 0x08
	PCF8563SourceTimer uint8 = 0x04
)

// PCF8563AlarmDisabled marks an alarm field that is ignored in the match.
const PCF8563AlarmDisabled = -1

// Errors returned by the PCF8563 driver for out-of-range arguments; nothing
// is written when they are returned.
var (
	ErrPCF8563Year      = errors.New("PCF8563: year must be 2000-2099")
	ErrPCF8563Timer     = errors.New("PCF8563: timer value must be 1-255")
	ErrPCF8563Frequency = errors.New("PCF8563: CLKOUT frequency must be 32768, 1024, 32, 1 or 0 (off)")
)

// PCF8563Alarm is the alarm configuration. A field set to
// PCF8563AlarmDisabled is ignored; the alarm fires when every enabled field
// matches (minute resolution). Weekday is 0=Sunday..6=Saturday.
type PCF8563Alarm struct {
	Minute, Hour, Day, Weekday int
}

// PCF8563SourceClock is a timer source clock (TD encoding).
type PCF8563SourceClock uint8

// PCF8563SourceClock values.
const (
	PCF8563Clock4096Hz PCF8563SourceClock = 0x00 // 244 µs … 62.256 ms
	PCF8563Clock64Hz   PCF8563SourceClock = 0x01 // 15.625 ms … 3.984 s
	PCF8563Clock1Hz    PCF8563SourceClock = 0x02 // 1 s … 255 s
	PCF8563Clock1_60Hz PCF8563SourceClock = 0x03 // 1 min … 4 h 15 min
)

// PCF8563Minimal is the PCF8563 real-time clock/calendar — minimal
// interface.
//
// Reads and sets the BCD calendar clock (24-hour, 2000-2099) with no
// configuration beyond the connection, which must already be bound to the
// fixed address 0x51. The constructor reads the two control registers as a
// bus check and writes nothing. The time registers are frozen during an
// access, so the driver always transfers 0x02-0x08 as one burst (it must
// finish within 1 s). There is no battery switch-over circuit.
//
// weekday is 0=Sunday..6=Saturday; the chip does not derive it from the date.
type PCF8563Minimal struct {
	conn connection.RegisterConnection
}

// NewPCF8563Minimal creates a PCF8563Minimal and confirms the device
// answers (reads Control_status_1/2 — no identity register). It writes
// nothing.
func NewPCF8563Minimal(conn connection.RegisterConnection) (*PCF8563Minimal, error) {
	d := &PCF8563Minimal{conn: conn}
	if _, err := conn.ReadReg(uint32(pcf8563RegControlStatus1), 2); err != nil {
		return nil, fmt.Errorf("PCF8563: device not responding: %w", err)
	}
	return d, nil
}

func (d *PCF8563Minimal) readReg(reg uint8) (uint8, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *PCF8563Minimal) writeReg(reg, val uint8) error {
	return d.conn.WriteReg(uint32(reg), []byte{val})
}

// GetDatetime reads the calendar clock (one 7-byte burst from 0x02). year
// is 2000-2099 (century bit ignored); hour is 0-23; weekday is
// 0=Sunday..6=Saturday.
func (d *PCF8563Minimal) GetDatetime() (year, month, day, weekday, hour, minute, second int, err error) {
	raw, err := d.conn.ReadReg(uint32(pcf8563RegVLSeconds), 7)
	if err != nil {
		return
	}
	second = bcdToInt(raw[0] & 0x7F)
	minute = bcdToInt(raw[1] & 0x7F)
	hour = bcdToInt(raw[2] & 0x3F)
	day = bcdToInt(raw[3] & 0x3F)
	weekday = int(raw[4] & 0x07)
	month = bcdToInt(raw[5] & 0x1F)
	year = 2000 + bcdToInt(raw[6])
	return
}

// SetDatetime writes the calendar clock in one transaction (0x02-0x08),
// with VL=0 (clock integrity guaranteed) and the century bit C=0. It
// returns ErrPCF8563Year, writing nothing, for a year outside 2000-2099.
func (d *PCF8563Minimal) SetDatetime(year, month, day, weekday, hour, minute, second int) error {
	if year < 2000 || year > 2099 {
		return ErrPCF8563Year
	}
	return d.conn.WriteReg(uint32(pcf8563RegVLSeconds), []byte{
		intToBCD(second) & 0x7F, // VL = 0
		intToBCD(minute) & 0x7F,
		intToBCD(hour) & 0x3F,
		intToBCD(day) & 0x3F,
		uint8(weekday) & 0x07,
		intToBCD(month) & 0x1F, // C = 0
		intToBCD(year - 2000),
	})
}

// PCF8563Full extends PCF8563Minimal with the voltage-low flag, clock
// stop/start, the minute/hour/day/weekday alarm, the countdown timer,
// programmable CLKOUT, the century bit, the alarm/timer flags and the
// interrupt API.
//
// The INT pin is open-drain and active-low; CLKOUT is a separate pin.
type PCF8563Full struct {
	*PCF8563Minimal

	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewPCF8563Full creates a PCF8563Full. See NewPCF8563Minimal.
func NewPCF8563Full(conn connection.RegisterConnection) (*PCF8563Full, error) {
	m, err := NewPCF8563Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &PCF8563Full{PCF8563Minimal: m}, nil
}

// updateControl1 keeps STOP and TESTC; TEST1 and the N bits are written 0.
func (d *PCF8563Full) updateControl1(clearMask, setBits uint8) error {
	reg, err := d.readReg(pcf8563RegControlStatus1)
	if err != nil {
		return err
	}
	reg &= pcf8563CS1Stop | pcf8563CS1TestC
	return d.writeReg(pcf8563RegControlStatus1, (reg&^clearMask)|setBits)
}

// updateControl2 writes AF and TF as 1 (unchanged) unless listed in clearFlags.
func (d *PCF8563Full) updateControl2(clearMask, setBits, clearFlags uint8) error {
	reg, err := d.readReg(pcf8563RegControlStatus2)
	if err != nil {
		return err
	}
	value := (reg&pcf8563CS2Config)&^clearMask | setBits
	return d.writeReg(pcf8563RegControlStatus2, value|(pcf8563CS2Flags&^clearFlags))
}

// ClockValid reads the voltage-low flag: true if clock integrity is
// guaranteed (VL=0); false after power-up, a brown-out or an oscillator stop.
func (d *PCF8563Full) ClockValid() (bool, error) {
	v, err := d.readReg(pcf8563RegVLSeconds)
	return v&pcf8563VL == 0, err
}

// ClearVL clears VL without changing the time (the seconds value is
// rewritten unchanged).
func (d *PCF8563Full) ClearVL() error {
	sec, err := d.readReg(pcf8563RegVLSeconds)
	if err != nil {
		return err
	}
	return d.writeReg(pcf8563RegVLSeconds, sec&0x7F)
}

// Stop stops the RTC divider chain (STOP=1); CLKOUT at 32.768 kHz stays
// available.
func (d *PCF8563Full) Stop() error {
	return d.updateControl1(0, pcf8563CS1Stop)
}

// Start releases the RTC divider chain (STOP=0); the first increment
// follows within one 8.192 kHz cycle.
func (d *PCF8563Full) Start() error {
	return d.updateControl1(pcf8563CS1Stop, 0)
}

// SetAlarm writes the alarm registers (0x09-0x0C) and clears AF. Fields set
// to PCF8563AlarmDisabled are ignored (AE_x=1).
func (d *PCF8563Full) SetAlarm(a PCF8563Alarm) error {
	enc := func(v int, mask uint8) uint8 {
		if v < 0 {
			return pcf8563AlarmAE
		}
		return intToBCD(v) & mask
	}
	wd := pcf8563AlarmAE
	if a.Weekday >= 0 {
		wd = uint8(a.Weekday) & 0x07
	}
	if err := d.conn.WriteReg(uint32(pcf8563RegMinuteAlarm),
		[]byte{enc(a.Minute, 0x7F), enc(a.Hour, 0x3F), enc(a.Day, 0x3F), wd}); err != nil {
		return err
	}
	return d.updateControl2(0, 0, pcf8563CS2AF)
}

// GetAlarm decodes the alarm registers (0x09-0x0C); disabled fields read as
// PCF8563AlarmDisabled.
func (d *PCF8563Full) GetAlarm() (PCF8563Alarm, error) {
	raw, err := d.conn.ReadReg(uint32(pcf8563RegMinuteAlarm), 4)
	if err != nil {
		return PCF8563Alarm{}, err
	}
	field := func(b, mask uint8) int {
		if b&0x80 != 0 {
			return PCF8563AlarmDisabled
		}
		return bcdToInt(b & mask)
	}
	wd := PCF8563AlarmDisabled
	if raw[3]&0x80 == 0 {
		wd = int(raw[3] & 0x07)
	}
	return PCF8563Alarm{Minute: field(raw[0], 0x7F), Hour: field(raw[1], 0x3F), Day: field(raw[2], 0x3F), Weekday: wd}, nil
}

// DisableAlarm disables all four alarm fields (AE_x=1) and the alarm
// interrupt (AIE=0).
func (d *PCF8563Full) DisableAlarm() error {
	ae := pcf8563AlarmAE
	if err := d.conn.WriteReg(uint32(pcf8563RegMinuteAlarm), []byte{ae, ae, ae, ae}); err != nil {
		return err
	}
	return d.updateControl2(pcf8563CS2AIE, 0, 0)
}

// ConfigureTimer configures and starts the countdown timer: it stops the
// timer, loads value (1-255), then sets sourceClock and TE. TF is set at the
// end of every period (value / source clock); pulsed makes INT pulse per
// period (TI_TP=1) instead of following TF. It does not set TIE — use
// EnableInterrupt with PCF8563SourceTimer. It returns ErrPCF8563Timer,
// writing nothing, for value 0.
func (d *PCF8563Full) ConfigureTimer(value uint8, sourceClock PCF8563SourceClock, pulsed bool) error {
	if value == 0 {
		return ErrPCF8563Timer
	}
	td := uint8(sourceClock) & 0x03
	if err := d.writeReg(pcf8563RegTimerControl, td); err != nil {
		return err
	}
	if err := d.writeReg(pcf8563RegTimer, value); err != nil {
		return err
	}
	var tp uint8
	if pulsed {
		tp = pcf8563CS2TITP
	}
	if err := d.updateControl2(pcf8563CS2TITP, tp, 0); err != nil {
		return err
	}
	return d.writeReg(pcf8563RegTimerControl, pcf8563TimerTE|td)
}

// DisableTimer stops the timer (TE=0) and selects the 1/60 Hz source for
// power saving.
func (d *PCF8563Full) DisableTimer() error {
	return d.writeReg(pcf8563RegTimerControl, pcf8563TimerTD1_60Hz)
}

// ReadTimer reads the live countdown value, repeating until two consecutive
// reads agree (the counter cannot be frozen).
func (d *PCF8563Full) ReadTimer() (uint8, error) {
	prev, err := d.readReg(pcf8563RegTimer)
	if err != nil {
		return 0, err
	}
	for {
		cur, err := d.readReg(pcf8563RegTimer)
		if err != nil {
			return 0, err
		}
		if cur == prev {
			return cur, nil
		}
		prev = cur
	}
}

// SetClockOutput drives CLKOUT at frequencyHz (32768, 1024, 32 or 1);
// 0 disables CLKOUT (high impedance). It returns ErrPCF8563Frequency,
// writing nothing, for any other value.
func (d *PCF8563Full) SetClockOutput(frequencyHz int) error {
	var value uint8
	switch frequencyHz {
	case 0:
		value = 0x00
	case 32768:
		value = pcf8563ClkoutFE
	case 1024:
		value = pcf8563ClkoutFE | 0x01
	case 32:
		value = pcf8563ClkoutFE | 0x02
	case 1:
		value = pcf8563ClkoutFE | 0x03
	default:
		return ErrPCF8563Frequency
	}
	return d.writeReg(pcf8563RegClkoutControl, value)
}

// SetCentury writes the century bit C (bit 7 of Century_months; value 0 or
// 1). The chip toggles it at the 99 → 00 rollover.
func (d *PCF8563Full) SetCentury(value int) error {
	reg, err := d.readReg(pcf8563RegCenturyMonths)
	if err != nil {
		return err
	}
	reg &= 0x1F
	if value != 0 {
		reg |= pcf8563Century
	}
	return d.writeReg(pcf8563RegCenturyMonths, reg)
}

// AlarmFlag reads the alarm flag AF.
func (d *PCF8563Full) AlarmFlag() (bool, error) {
	v, err := d.readReg(pcf8563RegControlStatus2)
	return v&pcf8563CS2AF != 0, err
}

// TimerFlag reads the timer flag TF.
func (d *PCF8563Full) TimerFlag() (bool, error) {
	v, err := d.readReg(pcf8563RegControlStatus2)
	return v&pcf8563CS2TF != 0, err
}

// ClearAlarmFlag clears AF (written 0; TF is written 1 and stays unchanged).
func (d *PCF8563Full) ClearAlarmFlag() error {
	return d.updateControl2(0, 0, pcf8563CS2AF)
}

// ClearTimerFlag clears TF (written 0; AF is written 1 and stays unchanged).
func (d *PCF8563Full) ClearTimerFlag() error {
	return d.updateControl2(0, 0, pcf8563CS2TF)
}

// OnInterrupt subscribes callback to be invoked with the AF/TF bitmask
// (PCF8563SourceAlarm / PCF8563SourceTimer) on each interrupt. It uses
// intPin if given, else the connection's IntPin (falling edge), and
// otherwise falls back to a 1 s polling goroutine.
func (d *PCF8563Full) OnInterrupt(callback func(uint8), intPin ...connection.InputPin) error {
	_ = d.OffInterrupt()
	var pin connection.InputPin
	if len(intPin) > 0 && intPin[0] != nil {
		pin = intPin[0]
	} else {
		pin = d.conn.IntPin()
	}
	d.mu.Lock()
	d.callback = callback
	if pin == nil {
		poll := connection.NewPollingInputPin(time.Second)
		d.pollPin = poll
		pin = poll
	}
	d.mu.Unlock()

	unsub := pin.OnEdge(connection.Falling, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops delivery.
func (d *PCF8563Full) OffInterrupt() error {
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

func (d *PCF8563Full) handleEdge() {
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

// PollInterrupt reads Control_status_2, clears the reported AF/TF flags
// (TI_TP, AIE and TIE preserved) and returns them — PCF8563SourceAlarm
// and/or PCF8563SourceTimer (0 if none).
func (d *PCF8563Full) PollInterrupt() (uint8, error) {
	reg, err := d.readReg(pcf8563RegControlStatus2)
	if err != nil {
		return 0, err
	}
	flags := reg & pcf8563CS2Flags
	if flags != 0 {
		// Write 0 only to the flags seen set, 1 to the other.
		if err := d.writeReg(pcf8563RegControlStatus2, (reg&pcf8563CS2Config)|(pcf8563CS2Flags&^flags)); err != nil {
			return 0, err
		}
	}
	return flags, nil
}

func pcf8563EnableBits(source uint8) uint8 {
	var bits uint8
	if source&PCF8563SourceAlarm != 0 {
		bits |= pcf8563CS2AIE
	}
	if source&PCF8563SourceTimer != 0 {
		bits |= pcf8563CS2TIE
	}
	return bits
}

// EnableInterrupt enables one or more interrupt sources (bitwise OR of
// PCF8563SourceAlarm / PCF8563SourceTimer): AIE / TIE.
func (d *PCF8563Full) EnableInterrupt(source uint8) error {
	return d.updateControl2(0, pcf8563EnableBits(source), 0)
}

// DisableInterrupt disables one or more interrupt sources (bitwise OR of
// PCF8563SourceAlarm / PCF8563SourceTimer).
func (d *PCF8563Full) DisableInterrupt(source uint8) error {
	return d.updateControl2(pcf8563EnableBits(source), 0, 0)
}
