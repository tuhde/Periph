package rtc

import (
	"errors"
	"fmt"
	"sync"

	"github.com/tuhde/Periph/go/periph/connection"
)

// DS1371 register addresses.
const (
	ds1371RegTOD0    uint8 = 0x00
	ds1371RegWDALM0  uint8 = 0x04
	ds1371RegControl uint8 = 0x07
	ds1371RegStatus  uint8 = 0x08
)

// DS1371 CONTROL bit fields.
const (
	ds1371CtrlEOSC  uint8 = 0x80
	ds1371CtrlWACE  uint8 = 0x40
	ds1371CtrlWDALM uint8 = 0x20
	ds1371CtrlINTCN uint8 = 0x08
	ds1371CtrlRS    uint8 = 0x06
	ds1371CtrlAIE   uint8 = 0x01
)

// DS1371Address is the fixed 7-bit I²C address.
const DS1371Address uint8 = 0x68

// DS1371 interrupt sources and STATUS bits.
const (
	// DS1371SourceAlarm selects the periodic alarm (WD/ALM = 0, one-second tick).
	DS1371SourceAlarm uint8 = 0x01
	// DS1371SourceWatchdog selects the watchdog (WD/ALM = 1, 1/4096 s tick, 250 ms pulse).
	DS1371SourceWatchdog uint8 = 0x02
	// DS1371StatusOscStop is STATUS bit 7, the oscillator stop flag.
	DS1371StatusOscStop uint8 = 0x80
	// DS1371StatusAlarm is STATUS bit 0, the alarm/watchdog flag.
	DS1371StatusAlarm uint8 = 0x01
)

// DS1371CounterMax is the largest value of the 24-bit watchdog/alarm counter.
const DS1371CounterMax = 0xFFFFFF

// DS1371RAMSize is the size of the counter RAM in bytes.
const DS1371RAMSize = 3

// ErrDS1371Argument is returned for an out-of-range argument; nothing is written.
var ErrDS1371Argument = errors.New("DS1371: argument out of range")

var ds1371DaysInMonth = [12]int{31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31}

// DS1371SecondsToDatetime converts a Unix-time counter value to a UTC calendar date/time;
// weekday is ISO 8601 (1=Monday..7=Sunday).
func DS1371SecondsToDatetime(seconds uint32) (year, month, day, weekday, hour, minute, second int) {
	days := int64(seconds / 86400)
	rem := int(seconds % 86400)
	// Civil-from-days (H. Hinnant); all values are non-negative here.
	z := days + 719468
	era := z / 146097
	doe := z - era*146097
	yoe := (doe - doe/1460 + doe/36524 - doe/146096) / 365
	doy := doe - (365*yoe + yoe/4 - yoe/100)
	mp := (5*doy + 2) / 153
	month = int(mp + 3)
	if mp >= 10 {
		month = int(mp - 9)
	}
	year = int(yoe + era*400)
	if month <= 2 {
		year++
	}
	day = int(doy - (153*mp+2)/5 + 1)
	weekday = int((days+3)%7) + 1 // 1970-01-01 was a Thursday
	return year, month, day, weekday, rem / 3600, rem / 60 % 60, rem % 60
}

// DS1371DatetimeToSeconds converts a UTC calendar date/time to the Unix-time counter value.
// Returns ErrDS1371Argument if a field is out of range or the result is after
// 2106-02-07 06:28:15.
func DS1371DatetimeToSeconds(year, month, day, hour, minute, second int) (uint32, error) {
	if year < 1970 || year > 2106 || month < 1 || month > 12 {
		return 0, ErrDS1371Argument
	}
	dim := ds1371DaysInMonth[month-1]
	if month == 2 && year%4 == 0 && (year%100 != 0 || year%400 == 0) {
		dim = 29
	}
	if day < 1 || day > dim || hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59 {
		return 0, ErrDS1371Argument
	}
	y := int64(year)
	if month <= 2 {
		y--
	}
	era := y / 400
	yoe := y - era*400
	m := int64(month) + 9
	if month > 2 {
		m = int64(month) - 3
	}
	doy := (153*m+2)/5 + int64(day) - 1
	doe := yoe*365 + yoe/4 - yoe/100 + doy
	days := era*146097 + doe - 719468
	total := days*86400 + int64(hour)*3600 + int64(minute)*60 + int64(second)
	if total > 0xFFFFFFFF {
		return 0, ErrDS1371Argument
	}
	return uint32(total), nil
}

// DS1371Minimal is the minimal driver for the Maxim DS1371 I²C 32-bit binary counter watchdog
// clock.
//
// A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter that works as a
// periodic alarm, a watchdog or three bytes of RAM. Fixed I²C address 0x68 (shared with the
// DS1307, DS3231 and PCF8523 — there is no identity register). The constructor reads STATUS once
// and writes nothing; the power-up defaults (oscillator running, 32.768 kHz square wave, counter
// disabled) are left as found.
//
// Epoch convention: the counter is treated as Unix time (seconds since 1970-01-01 00:00:00 UTC),
// valid until 2106-02-07 06:28:15; calendar conversion is done by the driver (UTC, no leap
// seconds). weekday is ISO 8601 (1=Monday..7=Sunday).
type DS1371Minimal struct {
	conn connection.RegisterConnection
}

// NewDS1371Minimal creates a DS1371Minimal and confirms the device answers by reading STATUS
// (no identity register, no writes).
func NewDS1371Minimal(conn connection.RegisterConnection) (*DS1371Minimal, error) {
	d := &DS1371Minimal{conn: conn}
	if _, err := conn.ReadReg(uint32(ds1371RegStatus), 1); err != nil {
		return nil, fmt.Errorf("DS1371: device not responding: %w", err)
	}
	return d, nil
}

// GetSeconds reads the 32-bit time-of-day counter in one 4-byte burst: seconds since the Unix
// epoch. Check DS1371Full.OscillatorStopped to know whether the value is valid.
func (d *DS1371Minimal) GetSeconds() (uint32, error) {
	b, err := d.conn.ReadReg(uint32(ds1371RegTOD0), 4)
	if err != nil {
		return 0, err
	}
	return uint32(b[0]) | uint32(b[1])<<8 | uint32(b[2])<<16 | uint32(b[3])<<24, nil
}

// SetSeconds writes the 32-bit counter in one transaction and clears OSF. The write resets the
// divider chain; the next increment follows one second later.
func (d *DS1371Minimal) SetSeconds(seconds uint32) error {
	b := []byte{byte(seconds), byte(seconds >> 8), byte(seconds >> 16), byte(seconds >> 24)}
	if err := d.conn.WriteReg(uint32(ds1371RegTOD0), b); err != nil {
		return err
	}
	// OSF <- 0; writing AF = 1 leaves AF unchanged.
	return d.conn.WriteReg(uint32(ds1371RegStatus), []byte{DS1371StatusAlarm})
}

// GetDatetime reads the counter and converts it to a UTC calendar date/time (OSF is not
// checked). hour is 0-23; weekday is 1=Monday..7=Sunday.
func (d *DS1371Minimal) GetDatetime() (year, month, day, weekday, hour, minute, second int, err error) {
	s, err := d.GetSeconds()
	if err != nil {
		return
	}
	year, month, day, weekday, hour, minute, second = DS1371SecondsToDatetime(s)
	return
}

// SetDatetime converts a UTC calendar date/time to seconds and writes the counter (clears
// OSF). weekday is range-checked (1-7) but otherwise ignored. Returns ErrDS1371Argument
// (writing nothing) if any field is out of range or the time is after 2106-02-07 06:28:15.
func (d *DS1371Minimal) SetDatetime(year, month, day, weekday, hour, minute, second int) error {
	if weekday < 1 || weekday > 7 {
		return ErrDS1371Argument
	}
	s, err := DS1371DatetimeToSeconds(year, month, day, hour, minute, second)
	if err != nil {
		return err
	}
	return d.SetSeconds(s)
}

// DS1371Full extends DS1371Minimal with oscillator control, the square wave, the periodic
// alarm, the watchdog, the 3-byte RAM and the interrupt API.
//
// SQW/INT is either the square wave (INTCN = 0) or the interrupt (INTCN = 1); SetSquareWave and
// the alarm/watchdog/interrupt methods switch it, whichever call happens last wins.
type DS1371Full struct {
	*DS1371Minimal

	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewDS1371Full creates a DS1371Full (same presence check as Minimal).
func NewDS1371Full(conn connection.RegisterConnection) (*DS1371Full, error) {
	m, err := NewDS1371Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &DS1371Full{DS1371Minimal: m}, nil
}

func (d *DS1371Full) readReg(reg uint8) (uint8, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *DS1371Full) writeReg(reg, val uint8) error {
	return d.conn.WriteReg(uint32(reg), []byte{val})
}

func (d *DS1371Full) writeCounter(value uint32) error {
	return d.conn.WriteReg(uint32(ds1371RegWDALM0), []byte{byte(value), byte(value >> 8), byte(value >> 16)})
}

func (d *DS1371Full) updateControl(clear, set uint8) error {
	c, err := d.readReg(ds1371RegControl)
	if err != nil {
		return err
	}
	return d.writeReg(ds1371RegControl, c&^clear|set)
}

// OscillatorStopped reports OSF: true if the oscillator is or was stopped since OSF was last
// cleared (first power-up, low VCC, StopOscillator); the counter is then not valid.
func (d *DS1371Full) OscillatorStopped() (bool, error) {
	s, err := d.readReg(ds1371RegStatus)
	return s&DS1371StatusOscStop != 0, err
}

// ClearOscillatorFlag clears OSF (AF is left unchanged).
func (d *DS1371Full) ClearOscillatorFlag() error {
	return d.writeReg(ds1371RegStatus, DS1371StatusAlarm)
}

// StartOscillator starts the oscillator (EOSC = 0).
func (d *DS1371Full) StartOscillator() error {
	return d.updateControl(ds1371CtrlEOSC, 0)
}

// StopOscillator stops the oscillator (EOSC = 1) for low-power standby; the counter halts and
// OSF is set.
func (d *DS1371Full) StopOscillator() error {
	return d.updateControl(0, ds1371CtrlEOSC)
}

// SetSquareWave outputs a square wave on SQW/INT at 1, 4096, 8192 or 32768 Hz (INTCN = 0,
// RS2:RS1); 0 selects the interrupt mode with AIE = 0 so the pin stays high impedance. Returns
// ErrDS1371Argument (writing nothing) for any other value.
func (d *DS1371Full) SetSquareWave(frequencyHz int) error {
	var rs uint8
	switch frequencyHz {
	case 0:
		return d.updateControl(ds1371CtrlAIE, ds1371CtrlINTCN)
	case 1:
		rs = 0x00
	case 4096:
		rs = 0x02
	case 8192:
		rs = 0x04
	case 32768:
		rs = 0x06
	default:
		return ErrDS1371Argument
	}
	return d.updateControl(ds1371CtrlINTCN|ds1371CtrlRS, rs)
}

// SetAlarm starts the periodic alarm: AF is set every seconds seconds (1-16777215). Clears WACE
// and WD/ALM, writes the 24-bit value, then sets WACE = 1. With enableInterrupt also sets
// INTCN = AIE = 1 (SQW/INT low until AF is cleared), otherwise AIE = 0. Returns
// ErrDS1371Argument (writing nothing) if seconds is out of range.
func (d *DS1371Full) SetAlarm(seconds uint32, enableInterrupt bool) error {
	if seconds < 1 || seconds > DS1371CounterMax {
		return ErrDS1371Argument
	}
	c, err := d.readReg(ds1371RegControl)
	if err != nil {
		return err
	}
	c &^= ds1371CtrlWACE | ds1371CtrlWDALM
	if err := d.writeReg(ds1371RegControl, c); err != nil {
		return err
	}
	if err := d.writeCounter(seconds); err != nil {
		return err
	}
	c |= ds1371CtrlWACE
	if enableInterrupt {
		c |= ds1371CtrlINTCN | ds1371CtrlAIE
	} else {
		c &^= ds1371CtrlAIE
	}
	return d.writeReg(ds1371RegControl, c)
}

// SetWatchdog arms the watchdog: timeout = ticks / 4096 s (ticks 1-16777215). Clears WACE, sets
// WD/ALM, writes the 24-bit value (WDS must be low meanwhile), then toggles WACE 0 -> 1 with
// INTCN = AIE = 1. On timeout AF is set and SQW/INT pulses low for 250 ms. Keep it alive with
// FeedWatchdog or a rising edge on WDS. Returns ErrDS1371Argument (writing nothing) if ticks is
// out of range.
func (d *DS1371Full) SetWatchdog(ticks uint32) error {
	if ticks < 1 || ticks > DS1371CounterMax {
		return ErrDS1371Argument
	}
	c, err := d.readReg(ds1371RegControl)
	if err != nil {
		return err
	}
	c = c&^ds1371CtrlWACE | ds1371CtrlWDALM
	if err := d.writeReg(ds1371RegControl, c); err != nil {
		return err
	}
	if err := d.writeCounter(ticks); err != nil {
		return err
	}
	return d.writeReg(ds1371RegControl, c|ds1371CtrlWACE|ds1371CtrlINTCN|ds1371CtrlAIE)
}

// FeedWatchdog reloads and restarts the watchdog by reading one counter byte.
func (d *DS1371Full) FeedWatchdog() error {
	_, err := d.readReg(ds1371RegWDALM0)
	return err
}

// GetWatchdog reads the 24-bit watchdog/alarm counter seed (seconds in alarm mode, 1/4096 s
// ticks in watchdog mode). Reading the counter reloads it, so in watchdog mode this also feeds
// the watchdog.
func (d *DS1371Full) GetWatchdog() (uint32, error) {
	b, err := d.conn.ReadReg(uint32(ds1371RegWDALM0), 3)
	if err != nil {
		return 0, err
	}
	return uint32(b[0]) | uint32(b[1])<<8 | uint32(b[2])<<16, nil
}

// DisableAlarm stops the alarm or watchdog (WACE = 0, AIE = 0).
func (d *DS1371Full) DisableAlarm() error {
	return d.updateControl(ds1371CtrlWACE|ds1371CtrlAIE, 0)
}

// AlarmFlag reports AF: true when the counter reached zero.
func (d *DS1371Full) AlarmFlag() (bool, error) {
	s, err := d.readReg(ds1371RegStatus)
	return s&DS1371StatusAlarm != 0, err
}

// ClearAlarmFlag clears AF (OSF is written back unchanged); a watchdog pulse is not shortened.
func (d *DS1371Full) ClearAlarmFlag() error {
	s, err := d.readReg(ds1371RegStatus)
	if err != nil {
		return err
	}
	return d.writeReg(ds1371RegStatus, s&DS1371StatusOscStop)
}

// ReadRAM reads the three watchdog/alarm bytes as RAM (only meaningful while WACE = 0).
func (d *DS1371Full) ReadRAM() ([]byte, error) {
	return d.conn.ReadReg(uint32(ds1371RegWDALM0), DS1371RAMSize)
}

// WriteRAM writes the three watchdog/alarm bytes as RAM in one transaction (only while
// WACE = 0). Returns ErrDS1371Argument (writing nothing) unless data is exactly 3 bytes.
func (d *DS1371Full) WriteRAM(data []byte) error {
	if len(data) != DS1371RAMSize {
		return ErrDS1371Argument
	}
	return d.conn.WriteReg(uint32(ds1371RegWDALM0), data)
}

// GetControl returns the raw CONTROL byte (EOSC bit 7, WACE 6, WD/ALM 5, INTCN 3, RS2:RS1 2:1,
// AIE 0).
func (d *DS1371Full) GetControl() (uint8, error) {
	return d.readReg(ds1371RegControl)
}

// OnInterrupt subscribes to alarm/watchdog interrupts (falling edge on SQW/INT). Uses the
// connection's IntPin if wired, otherwise falls back to a polling goroutine. The callback gets
// the pre-clear STATUS byte when AF was set.
func (d *DS1371Full) OnInterrupt(callback func(uint8)) error {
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
	pin := d.conn.IntPin()
	if pin == nil {
		poll := connection.NewDefaultPollingInputPin()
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
func (d *DS1371Full) OffInterrupt() error {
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

// PollInterrupt reads STATUS and clears AF if it is set; returns the pre-clear byte (mask with
// DS1371StatusAlarm / DS1371StatusOscStop).
func (d *DS1371Full) PollInterrupt() (uint8, error) {
	s, err := d.readReg(ds1371RegStatus)
	if err != nil {
		return 0, err
	}
	if s&DS1371StatusAlarm != 0 {
		if err := d.writeReg(ds1371RegStatus, s&DS1371StatusOscStop); err != nil {
			return 0, err
		}
	}
	return s, nil
}

func (d *DS1371Full) handleEdge() {
	status, err := d.PollInterrupt()
	if err != nil || status&DS1371StatusAlarm == 0 {
		return
	}
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if cb != nil {
		cb(status)
	}
}

// EnableInterrupt selects the counter mode for source (DS1371SourceAlarm or
// DS1371SourceWatchdog), sets INTCN = AIE = 1 and toggles WACE 0 -> 1 so a value written
// earlier runs. Returns ErrDS1371Argument (writing nothing) for any other source.
func (d *DS1371Full) EnableInterrupt(source uint8) error {
	if source != DS1371SourceAlarm && source != DS1371SourceWatchdog {
		return ErrDS1371Argument
	}
	c, err := d.readReg(ds1371RegControl)
	if err != nil {
		return err
	}
	c &^= ds1371CtrlWACE | ds1371CtrlWDALM
	if source == DS1371SourceWatchdog {
		c |= ds1371CtrlWDALM
	}
	if err := d.writeReg(ds1371RegControl, c); err != nil {
		return err
	}
	return d.writeReg(ds1371RegControl, c|ds1371CtrlWACE|ds1371CtrlINTCN|ds1371CtrlAIE)
}

// DisableInterrupt disables the alarm/watchdog interrupt (AIE = WACE = INTCN = 0); SQW/INT
// returns to the square wave. Returns ErrDS1371Argument (writing nothing) unless source is
// DS1371SourceAlarm or DS1371SourceWatchdog.
func (d *DS1371Full) DisableInterrupt(source uint8) error {
	if source != DS1371SourceAlarm && source != DS1371SourceWatchdog {
		return ErrDS1371Argument
	}
	return d.updateControl(ds1371CtrlAIE|ds1371CtrlWACE|ds1371CtrlINTCN, 0)
}
