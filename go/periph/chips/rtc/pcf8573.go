package rtc

import (
	"errors"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// PCF8573 mode pointers: control nibble in bits 6:4, address nibble in bits 2:0.
const (
	pcf8573MPTime           uint8 = 0x00 // execute address, time hours (auto-increments)
	pcf8573MPTimeDays       uint8 = 0x02 // execute address, time days
	pcf8573MPAlarm          uint8 = 0x04 // execute address, alarm hours
	pcf8573MPFlags          uint8 = 0x10 // read control/status flags
	pcf8573MPResetPrescaler uint8 = 0x20
	pcf8573MPTimeAdjust     uint8 = 0x30
	pcf8573MPResetNODA      uint8 = 0x40
	pcf8573MPSetNODA        uint8 = 0x50
	pcf8573MPResetCOMP      uint8 = 0x60
)

// PCF8573Address is the default 7-bit I²C address (A1 = A0 = 0); 0x68-0x6B
// are selectable.
const PCF8573Address uint8 = 0x68

// PCF8573 flags byte bits (mode pointer 0x10).
const (
	PCF8573FlagPOWF uint8 = 0x01 // power failure (latched)
	PCF8573FlagCOMP uint8 = 0x02 // alarm matched (latched)
	PCF8573FlagNODA uint8 = 0x04 // alarm compares hours and minutes only
	PCF8573FlagSEC  uint8 = 0x08 // level of the SEC output
	PCF8573FlagMIN  uint8 = 0x10 // level of the MIN output
)

// ErrPCF8573Range is returned (and nothing is written) when a month, day,
// hour or minute is out of range.
var ErrPCF8573Range = errors.New("PCF8573: month must be 1-12, day 1-31, hour 0-23, minute 0-59")

// PCF8573Time is a time counter or alarm value (24-hour).
type PCF8573Time struct {
	Month, Day, Hour, Minute int
}

// PCF8573Flags is the decoded flags byte.
type PCF8573Flags struct {
	NODA, COMP, POWF, SecLevel, MinLevel bool
}

func pcf8573Encode(t PCF8573Time) ([]byte, error) {
	if t.Month < 1 || t.Month > 12 || t.Day < 1 || t.Day > 31 ||
		t.Hour < 0 || t.Hour > 23 || t.Minute < 0 || t.Minute > 59 {
		return nil, ErrPCF8573Range
	}
	return []byte{intToBCD(t.Hour), intToBCD(t.Minute), intToBCD(t.Day), intToBCD(t.Month)}, nil
}

func pcf8573Decode(b []byte) PCF8573Time {
	return PCF8573Time{
		Month:  bcdToInt(b[3] & 0x1F),
		Day:    bcdToInt(b[2] & 0x3F),
		Hour:   bcdToInt(b[0] & 0x3F),
		Minute: bcdToInt(b[1] & 0x7F),
	}
}

// PCF8573Minimal is the PCF8573 clock/calendar with power-fail detector
// (NXP / Philips) — minimal interface.
//
// BCD time counter with minutes, hours, days and months only (no seconds,
// weekday or year register). Every transfer starts with a mode-pointer byte
// 0 C2 C1 C0 0 B2 B1 B0, passed as the register argument; only control 000
// (execute address) takes data bytes. The connection must be bound to
// 0x68-0x6B. The constructor does no bus access.
type PCF8573Minimal struct {
	conn connection.RegisterConnection
}

// NewPCF8573Minimal creates a PCF8573Minimal. No bus access.
func NewPCF8573Minimal(conn connection.RegisterConnection) *PCF8573Minimal {
	return &PCF8573Minimal{conn: conn}
}

func (d *PCF8573Minimal) command(modePointer uint8) error {
	return d.conn.WriteReg(uint32(modePointer), nil)
}

func (d *PCF8573Minimal) readTime(modePointer uint8) (PCF8573Time, error) {
	b, err := d.conn.ReadReg(uint32(modePointer), 4)
	if err != nil {
		return PCF8573Time{}, err
	}
	return pcf8573Decode(b), nil
}

func (d *PCF8573Minimal) writeTime(modePointer uint8, t PCF8573Time) error {
	b, err := pcf8573Encode(t)
	if err != nil {
		return err
	}
	return d.conn.WriteReg(uint32(modePointer), b)
}

func (d *PCF8573Minimal) readFlagsByte() (uint8, error) {
	b, err := d.conn.ReadReg(uint32(pcf8573MPFlags), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

// GetTime reads the time counter (mode pointer 0x00, one 4-byte read).
func (d *PCF8573Minimal) GetTime() (PCF8573Time, error) {
	return d.readTime(pcf8573MPTime)
}

// SetTime writes the time counter (execute address 0x00, also clears POWF)
// and resets the prescaler (0x20) so the seconds restart at 0. It returns
// ErrPCF8573Range (nothing written) if a field is out of range.
func (d *PCF8573Minimal) SetTime(t PCF8573Time) error {
	if err := d.writeTime(pcf8573MPTime, t); err != nil {
		return err
	}
	return d.command(pcf8573MPResetPrescaler)
}

// PCF8573Full is the PCF8573 full interface — extends PCF8573Minimal with
// the power-fail flag, the flags byte, the alarm register, NODA, the COMP
// flag, time adjust, prescaler reset, the leap-day write and the interrupt
// API. The COMP output is high while the COMP flag is set.
type PCF8573Full struct {
	*PCF8573Minimal

	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewPCF8573Full creates a PCF8573Full. No bus access.
func NewPCF8573Full(conn connection.RegisterConnection) *PCF8573Full {
	return &PCF8573Full{PCF8573Minimal: NewPCF8573Minimal(conn)}
}

// PowerFailed reads POWF: true after a power failure (the counters are then
// undefined).
func (d *PCF8573Full) PowerFailed() (bool, error) {
	f, err := d.readFlagsByte()
	return f&PCF8573FlagPOWF != 0, err
}

// ClearPowerFailed clears POWF by rewriting the current time counter
// unchanged.
func (d *PCF8573Full) ClearPowerFailed() error {
	b, err := d.conn.ReadReg(uint32(pcf8573MPTime), 4)
	if err != nil {
		return err
	}
	return d.conn.WriteReg(uint32(pcf8573MPTime), b)
}

// ReadFlags reads and decodes the flags byte (mode pointer 0x10).
func (d *PCF8573Full) ReadFlags() (PCF8573Flags, error) {
	f, err := d.readFlagsByte()
	if err != nil {
		return PCF8573Flags{}, err
	}
	return PCF8573Flags{
		NODA:     f&PCF8573FlagNODA != 0,
		COMP:     f&PCF8573FlagCOMP != 0,
		POWF:     f&PCF8573FlagPOWF != 0,
		SecLevel: f&PCF8573FlagSEC != 0,
		MinLevel: f&PCF8573FlagMIN != 0,
	}, nil
}

// SetAlarm writes the alarm register (0x04-0x07, auto-increment). It
// returns ErrPCF8573Range (nothing written) if a field is out of range.
func (d *PCF8573Full) SetAlarm(a PCF8573Time) error {
	return d.writeTime(pcf8573MPAlarm, a)
}

// GetAlarm reads the alarm register.
func (d *PCF8573Full) GetAlarm() (PCF8573Time, error) {
	return d.readTime(pcf8573MPAlarm)
}

// SetCompareDate selects whether the alarm compares the date: true resets
// NODA (0x40: month, day, hour and minute compared), false sets NODA (0x50:
// hours and minutes only, every day).
func (d *PCF8573Full) SetCompareDate(compareDate bool) error {
	if compareDate {
		return d.command(pcf8573MPResetNODA)
	}
	return d.command(pcf8573MPSetNODA)
}

// AlarmFlag reads the alarm flag COMP.
func (d *PCF8573Full) AlarmFlag() (bool, error) {
	f, err := d.readFlagsByte()
	return f&PCF8573FlagCOMP != 0, err
}

// ClearAlarmFlag clears COMP (control 0x60); the COMP output goes low.
func (d *PCF8573Full) ClearAlarmFlag() error {
	return d.command(pcf8573MPResetCOMP)
}

// AdjustTime rounds the time to the nearest minute (control 0x30): seconds
// below 30 are reset without a carry, 30 or more carry into the minutes.
func (d *PCF8573Full) AdjustTime() error {
	return d.command(pcf8573MPTimeAdjust)
}

// ResetPrescaler restarts the seconds count from 0 without a minute carry
// (control 0x20).
func (d *PCF8573Full) ResetPrescaler() error {
	return d.command(pcf8573MPResetPrescaler)
}

// SetDay writes only the days counter (execute address 0x02), e.g. to
// insert 29 February in a leap year. It returns ErrPCF8573Range (nothing
// written) if day is outside 1-31.
func (d *PCF8573Full) SetDay(day int) error {
	if day < 1 || day > 31 {
		return ErrPCF8573Range
	}
	return d.conn.WriteReg(uint32(pcf8573MPTimeDays), []byte{intToBCD(day)})
}

// OnInterrupt subscribes callback to be invoked with the flags byte each
// time the alarm fires (COMP is cleared). It uses intPin if given, else the
// connection's IntPin (rising edge on COMP), and otherwise falls back to a
// 1 s polling goroutine.
func (d *PCF8573Full) OnInterrupt(callback func(uint8), intPin ...connection.InputPin) error {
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

	unsub := pin.OnEdge(connection.Rising, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops delivery.
func (d *PCF8573Full) OffInterrupt() error {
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

func (d *PCF8573Full) pollFlags() (uint8, error) {
	f, err := d.readFlagsByte()
	if err != nil || f&PCF8573FlagCOMP == 0 {
		return 0, err
	}
	if err := d.command(pcf8573MPResetCOMP); err != nil {
		return 0, err
	}
	return f, nil
}

func (d *PCF8573Full) handleEdge() {
	flags, err := d.pollFlags()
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

// PollInterrupt reads the flags; if COMP is set it clears it and returns
// true.
func (d *PCF8573Full) PollInterrupt() (bool, error) {
	f, err := d.pollFlags()
	return f != 0, err
}
