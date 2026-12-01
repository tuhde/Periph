package rtc

import (
	"errors"
	"fmt"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// MCP7940N register addresses.
const (
	mcp7940nRegRTCSEC   uint8 = 0x00
	mcp7940nRegRTCWKDAY uint8 = 0x03
	mcp7940nRegRTCMTH   uint8 = 0x05
	mcp7940nRegControl  uint8 = 0x07
	mcp7940nRegOSCTRIM  uint8 = 0x08
	mcp7940nRegAlm0     uint8 = 0x0A
	mcp7940nRegAlm1     uint8 = 0x11
	mcp7940nRegPwrDn    uint8 = 0x18
	mcp7940nRegSRAM     uint8 = 0x20
)

// MCP7940N register bits.
const (
	mcp7940nST      uint8 = 0x80
	mcp7940nOSCRUN  uint8 = 0x20
	mcp7940nPWRFAIL uint8 = 0x10
	mcp7940nVBATEN  uint8 = 0x08
	mcp7940nLPYR    uint8 = 0x20

	mcp7940nCtrlOUT     uint8 = 0x80
	mcp7940nCtrlSQWEN   uint8 = 0x40
	mcp7940nCtrlALM1EN  uint8 = 0x20
	mcp7940nCtrlALM0EN  uint8 = 0x10
	mcp7940nCtrlEXTOSC  uint8 = 0x08
	mcp7940nCtrlCRSTRIM uint8 = 0x04
	mcp7940nCtrlSQWFS   uint8 = 0x03

	mcp7940nALMPOL   uint8 = 0x80
	mcp7940nALMMSK   uint8 = 0x70
	mcp7940nALMIF    uint8 = 0x08
	mcp7940nTrimSign uint8 = 0x80
)

// MCP7940NAddress is the fixed 7-bit I²C address.
const MCP7940NAddress uint8 = 0x6F

// MCP7940N interrupt sources (alarm flags).
const (
	// MCP7940NSourceAlarm0 is the alarm 0 match flag (ALM0IF).
	MCP7940NSourceAlarm0 uint8 = 0x01
	// MCP7940NSourceAlarm1 is the alarm 1 match flag (ALM1IF).
	MCP7940NSourceAlarm1 uint8 = 0x02
)

// MCP7940N alarm match modes (ALMxMSK).
const (
	// MCP7940NMatchSeconds compares the seconds.
	MCP7940NMatchSeconds = 0
	// MCP7940NMatchMinutes compares the minutes.
	MCP7940NMatchMinutes = 1
	// MCP7940NMatchHours compares the hours.
	MCP7940NMatchHours = 2
	// MCP7940NMatchWeekday compares the day of week.
	MCP7940NMatchWeekday = 3
	// MCP7940NMatchDate compares the date.
	MCP7940NMatchDate = 4
	// MCP7940NMatchAll compares seconds, minutes, hours, weekday, date and month.
	MCP7940NMatchAll = 7
)

// MCP7940NSRAMSize is the size of the battery-backed SRAM in bytes.
const MCP7940NSRAMSize = 64

// MCP7940NTrimFinePPM is the fine trim step in ppm (2 clocks per minute of 32768 Hz).
const MCP7940NTrimFinePPM = 2.0 / (60 * 32768) * 1e6

// MCP7940NTrimCoarsePPM is the coarse trim step in ppm (2 clocks 128 times per second).
const MCP7940NTrimCoarsePPM = 2.0 * 128 / 32768 * 1e6

// ErrMCP7940NArgument is returned when an argument is out of range; nothing was written.
var ErrMCP7940NArgument = errors.New("MCP7940N: argument out of range")

func mcp7940nBCDToInt(b uint8) int { return int(b>>4)*10 + int(b&0x0F) }

func mcp7940nIntToBCD(v int) uint8 { return uint8(v/10)<<4 | uint8(v%10) }

func mcp7940nHour(b uint8) int {
	if b&0x40 != 0 { // 12-hour mode, bit 5 = PM
		h := mcp7940nBCDToInt(b&0x1F) % 12
		if b&0x20 != 0 {
			h += 12
		}
		return h
	}
	return mcp7940nBCDToInt(b & 0x3F)
}

func mcp7940nWeekday(b uint8) int { return (int(b&0x07) + 6) % 7 }

// MCP7940NAlarm holds the alarm settings. All fields are written; only those selected by Match
// (MCP7940NMatch*) are compared. Flag and Enabled are filled by GetAlarm and ignored by SetAlarm.
type MCP7940NAlarm struct {
	Second, Minute, Hour int // 0-59, 0-59, 0-23
	Weekday              int // 0=Sunday..6=Saturday
	Date, Month          int // 1-31, 1-12
	Match                int // MCP7940NMatch* (GetAlarm returns the raw ALMxMSK code)
	ActiveHigh           bool
	Flag                 bool
	Enabled              bool
}

// MCP7940NPowerFailTime is one power-fail time-stamp (minute resolution).
type MCP7940NPowerFailTime struct {
	Month, Day, Hour, Minute int
}

// MCP7940NMinimal is the minimal interface of the MCP7940N battery-backed I²C real-time
// clock/calendar with SRAM (Microchip): read and set the calendar.
//
// A BCD calendar clock (years 2000-2099) with two alarms, a multifunction pin (MFP), digital
// trimming, a VBAT backup switch-over with a power-fail time-stamp and 64 bytes of SRAM. The
// oscillator is off after power-up; SetDatetime starts it. weekday is 0=Sunday..6=Saturday
// (stored as weekday + 1). Writing RTCWKDAY always clears PWRFAIL and the time-stamps.
type MCP7940NMinimal struct {
	conn connection.RegisterConnection
}

// NewMCP7940NMinimal creates an MCP7940NMinimal and reads RTCSEC and RTCWKDAY once to confirm
// the chip answers; it writes nothing.
func NewMCP7940NMinimal(conn connection.RegisterConnection) (*MCP7940NMinimal, error) {
	d := &MCP7940NMinimal{conn: conn}
	if _, err := d.readReg(mcp7940nRegRTCSEC); err != nil {
		return nil, fmt.Errorf("MCP7940N: device not responding: %w", err)
	}
	if _, err := d.readReg(mcp7940nRegRTCWKDAY); err != nil {
		return nil, fmt.Errorf("MCP7940N: device not responding: %w", err)
	}
	return d, nil
}

func (d *MCP7940NMinimal) readReg(reg uint8) (uint8, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *MCP7940NMinimal) writeReg(reg, val uint8) error {
	return d.conn.WriteReg(uint32(reg), []byte{val})
}

func (d *MCP7940NMinimal) updateReg(reg, clear, set uint8) error {
	v, err := d.readReg(reg)
	if err != nil {
		return err
	}
	return d.writeReg(reg, v&^clear|set)
}

// GetDatetime reads the clock in one burst (0x00-0x06). year is 2000-2099, hour 0-23 (a 12-hour
// setting is converted), weekday 0=Sunday..6=Saturday.
func (d *MCP7940NMinimal) GetDatetime() (year, month, day, weekday, hour, minute, second int, err error) {
	b, err := d.conn.ReadReg(uint32(mcp7940nRegRTCSEC), 7)
	if err != nil {
		return
	}
	second = mcp7940nBCDToInt(b[0] & 0x7F)
	minute = mcp7940nBCDToInt(b[1] & 0x7F)
	hour = mcp7940nHour(b[2])
	weekday = mcp7940nWeekday(b[3])
	day = mcp7940nBCDToInt(b[4] & 0x3F)
	month = mcp7940nBCDToInt(b[5] & 0x1F)
	year = 2000 + mcp7940nBCDToInt(b[6])
	return
}

// SetDatetime writes 0x00-0x06 in one transaction in 24-hour mode and starts the oscillator
// (ST = 1). VBATEN is kept; writing RTCWKDAY clears PWRFAIL and the time-stamps. Returns
// ErrMCP7940NArgument (nothing written) if a field is out of range.
func (d *MCP7940NMinimal) SetDatetime(year, month, day, weekday, hour, minute, second int) error {
	if year < 2000 || year > 2099 || month < 1 || month > 12 || day < 1 || day > 31 ||
		weekday < 0 || weekday > 6 || hour < 0 || hour > 23 || minute < 0 || minute > 59 ||
		second < 0 || second > 59 {
		return ErrMCP7940NArgument
	}
	wk, err := d.readReg(mcp7940nRegRTCWKDAY)
	if err != nil {
		return err
	}
	return d.conn.WriteReg(uint32(mcp7940nRegRTCSEC), []byte{
		mcp7940nST | mcp7940nIntToBCD(second), mcp7940nIntToBCD(minute), mcp7940nIntToBCD(hour),
		wk&mcp7940nVBATEN | uint8(weekday+1), mcp7940nIntToBCD(day), mcp7940nIntToBCD(month),
		mcp7940nIntToBCD(year - 2000),
	})
}

// MCP7940NFull extends MCP7940NMinimal with the oscillator and battery control, the power-fail
// time-stamps, both alarms, the MFP modes (square wave, general-purpose output), trimming, the
// external clock input, the SRAM and the interrupt API.
type MCP7940NFull struct {
	*MCP7940NMinimal

	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewMCP7940NFull creates an MCP7940NFull (same reads as Minimal).
func NewMCP7940NFull(conn connection.RegisterConnection) (*MCP7940NFull, error) {
	m, err := NewMCP7940NMinimal(conn)
	if err != nil {
		return nil, err
	}
	return &MCP7940NFull{MCP7940NMinimal: m}, nil
}

func mcp7940nAlarmRegs(index int) (base, enable uint8, err error) {
	switch index {
	case 0:
		return mcp7940nRegAlm0, mcp7940nCtrlALM0EN, nil
	case 1:
		return mcp7940nRegAlm1, mcp7940nCtrlALM1EN, nil
	}
	return 0, 0, ErrMCP7940NArgument
}

// OscillatorRunning reports OSCRUN: true if the oscillator is enabled and running.
func (d *MCP7940NFull) OscillatorRunning() (bool, error) {
	v, err := d.readReg(mcp7940nRegRTCWKDAY)
	return v&mcp7940nOSCRUN != 0, err
}

// StartOscillator sets ST = 1; the seconds are kept.
func (d *MCP7940NFull) StartOscillator() error {
	return d.updateReg(mcp7940nRegRTCSEC, 0, mcp7940nST)
}

// StopOscillator sets ST = 0; the clock stops counting.
func (d *MCP7940NFull) StopOscillator() error {
	return d.updateReg(mcp7940nRegRTCSEC, mcp7940nST, 0)
}

// EnableBattery sets or clears VBATEN (switch to VBAT when VCC fails); keeps WKDAY, clears PWRFAIL.
func (d *MCP7940NFull) EnableBattery(on bool) error {
	var set uint8
	if on {
		set = mcp7940nVBATEN
	}
	return d.updateReg(mcp7940nRegRTCWKDAY, mcp7940nVBATEN|mcp7940nPWRFAIL, set)
}

// PowerFailed reports PWRFAIL: true if primary power was lost and the time-stamps were logged.
func (d *MCP7940NFull) PowerFailed() (bool, error) {
	v, err := d.readReg(mcp7940nRegRTCWKDAY)
	return v&mcp7940nPWRFAIL != 0, err
}

// ReadPowerFailTimes reads the power-down and power-up time-stamps (0x18-0x1F); all zero when
// PWRFAIL is clear.
func (d *MCP7940NFull) ReadPowerFailTimes() (powerDown, powerUp MCP7940NPowerFailTime, err error) {
	b, err := d.conn.ReadReg(uint32(mcp7940nRegPwrDn), 8)
	if err != nil {
		return
	}
	stamp := func(r []byte) MCP7940NPowerFailTime {
		return MCP7940NPowerFailTime{
			Month:  mcp7940nBCDToInt(r[3] & 0x1F),
			Day:    mcp7940nBCDToInt(r[2] & 0x3F),
			Hour:   mcp7940nHour(r[1]),
			Minute: mcp7940nBCDToInt(r[0] & 0x7F),
		}
	}
	return stamp(b[0:4]), stamp(b[4:8]), nil
}

// ClearPowerFail clears PWRFAIL, which also resets the time-stamps to 0.
func (d *MCP7940NFull) ClearPowerFail() error {
	return d.updateReg(mcp7940nRegRTCWKDAY, mcp7940nPWRFAIL, 0)
}

// IsLeapYear reports LPYR: true if the current year is a leap year.
func (d *MCP7940NFull) IsLeapYear() (bool, error) {
	v, err := d.readReg(mcp7940nRegRTCMTH)
	return v&mcp7940nLPYR != 0, err
}

// SetAlarm programs alarm index (0 or 1), clears its flag and enables it (ALMxEN = 1,
// SQWEN = 0). ActiveHigh sets ALMPOL, which is shared by both alarms (stored in alarm 0's
// weekday register). Returns ErrMCP7940NArgument (nothing written) on a bad index or field.
func (d *MCP7940NFull) SetAlarm(index int, a MCP7940NAlarm) error {
	base, enable, err := mcp7940nAlarmRegs(index)
	if err != nil {
		return err
	}
	if a.Second < 0 || a.Second > 59 || a.Minute < 0 || a.Minute > 59 || a.Hour < 0 || a.Hour > 23 ||
		a.Weekday < 0 || a.Weekday > 6 || a.Date < 1 || a.Date > 31 || a.Month < 1 || a.Month > 12 ||
		a.Match < 0 || (a.Match > MCP7940NMatchDate && a.Match != MCP7940NMatchAll) {
		return ErrMCP7940NArgument
	}
	var pol uint8
	if a.ActiveHigh {
		pol = mcp7940nALMPOL
	}
	wkday := uint8(a.Match)<<4 | uint8(a.Weekday+1)
	if index == 0 {
		wkday |= pol
	} else if err := d.updateReg(mcp7940nRegAlm0+3, mcp7940nALMPOL, pol); err != nil {
		return err
	}
	if err := d.conn.WriteReg(uint32(base), []byte{
		mcp7940nIntToBCD(a.Second), mcp7940nIntToBCD(a.Minute), mcp7940nIntToBCD(a.Hour), wkday,
		mcp7940nIntToBCD(a.Date), mcp7940nIntToBCD(a.Month),
	}); err != nil {
		return err
	}
	return d.updateReg(mcp7940nRegControl, mcp7940nCtrlSQWEN, enable)
}

// GetAlarm decodes alarm index (0 or 1), its flag and its enable bit.
func (d *MCP7940NFull) GetAlarm(index int) (MCP7940NAlarm, error) {
	base, enable, err := mcp7940nAlarmRegs(index)
	if err != nil {
		return MCP7940NAlarm{}, err
	}
	b, err := d.conn.ReadReg(uint32(base), 6)
	if err != nil {
		return MCP7940NAlarm{}, err
	}
	ctrl, err := d.readReg(mcp7940nRegControl)
	if err != nil {
		return MCP7940NAlarm{}, err
	}
	return MCP7940NAlarm{
		Second:     mcp7940nBCDToInt(b[0] & 0x7F),
		Minute:     mcp7940nBCDToInt(b[1] & 0x7F),
		Hour:       mcp7940nHour(b[2]),
		Weekday:    mcp7940nWeekday(b[3]),
		Date:       mcp7940nBCDToInt(b[4] & 0x3F),
		Month:      mcp7940nBCDToInt(b[5] & 0x1F),
		Match:      int(b[3]&mcp7940nALMMSK) >> 4,
		ActiveHigh: b[3]&mcp7940nALMPOL != 0,
		Flag:       b[3]&mcp7940nALMIF != 0,
		Enabled:    ctrl&enable != 0,
	}, nil
}

// DisableAlarm clears ALMxEN of alarm index (0 or 1).
func (d *MCP7940NFull) DisableAlarm(index int) error {
	_, enable, err := mcp7940nAlarmRegs(index)
	if err != nil {
		return err
	}
	return d.updateReg(mcp7940nRegControl, enable, 0)
}

// AlarmFlag reports ALMxIF of alarm index (0 or 1) without clearing it.
func (d *MCP7940NFull) AlarmFlag(index int) (bool, error) {
	base, _, err := mcp7940nAlarmRegs(index)
	if err != nil {
		return false, err
	}
	v, err := d.readReg(base + 3)
	return v&mcp7940nALMIF != 0, err
}

// ClearAlarmFlag clears ALMxIF of alarm index (0 or 1), keeping the other bits; the flag sets
// again while the match persists.
func (d *MCP7940NFull) ClearAlarmFlag(index int) error {
	base, _, err := mcp7940nAlarmRegs(index)
	if err != nil {
		return err
	}
	return d.updateReg(base+3, mcp7940nALMIF, 0)
}

// SetSquareWave outputs a square wave on MFP: frequencyHz 1, 4096, 8192, 32768 or 64 (coarse-trim
// output, CRSTRIM = 1; the other rates clear CRSTRIM); 0 sets SQWEN = 0. Enabling clears both
// alarm enables. Returns ErrMCP7940NArgument for another rate.
func (d *MCP7940NFull) SetSquareWave(frequencyHz int) error {
	var bits uint8
	switch frequencyHz {
	case 0:
		return d.updateReg(mcp7940nRegControl, mcp7940nCtrlSQWEN, 0)
	case 1:
		bits = mcp7940nCtrlSQWEN
	case 4096:
		bits = mcp7940nCtrlSQWEN | 0x01
	case 8192:
		bits = mcp7940nCtrlSQWEN | 0x02
	case 32768:
		bits = mcp7940nCtrlSQWEN | 0x03
	case 64:
		bits = mcp7940nCtrlSQWEN | mcp7940nCtrlCRSTRIM
	default:
		return ErrMCP7940NArgument
	}
	return d.updateReg(mcp7940nRegControl,
		mcp7940nCtrlSQWEN|mcp7940nCtrlALM0EN|mcp7940nCtrlALM1EN|mcp7940nCtrlCRSTRIM|mcp7940nCtrlSQWFS, bits)
}

// SetOutput sets the MFP general-purpose output level (OUT); only effective with the square wave
// and both alarms disabled.
func (d *MCP7940NFull) SetOutput(level bool) error {
	var set uint8
	if level {
		set = mcp7940nCtrlOUT
	}
	return d.updateReg(mcp7940nRegControl, mcp7940nCtrlOUT, set)
}

// SetTrim sets digital trimming to the nearest achievable correction: positive ppm adds clocks
// (SIGN = 1), 0 disables trimming; coarse selects coarse mode (CRSTRIM = 1). Returns
// ErrMCP7940NArgument (nothing written) if ppm needs more than 127 steps.
func (d *MCP7940NFull) SetTrim(ppm float64, coarse bool) error {
	step := MCP7940NTrimFinePPM
	if coarse {
		step = MCP7940NTrimCoarsePPM
	}
	n := math.Floor(math.Abs(ppm)/step + 0.5)
	if !(n <= 127) {
		return ErrMCP7940NArgument
	}
	v := uint8(n)
	if ppm > 0 {
		v |= mcp7940nTrimSign
	}
	if err := d.writeReg(mcp7940nRegOSCTRIM, v); err != nil {
		return err
	}
	var set uint8
	if coarse {
		set = mcp7940nCtrlCRSTRIM
	}
	return d.updateReg(mcp7940nRegControl, mcp7940nCtrlCRSTRIM, set)
}

// GetTrim reads the trim correction in ppm (positive = clocks added), using the CRSTRIM mode.
func (d *MCP7940NFull) GetTrim() (float64, error) {
	t, err := d.readReg(mcp7940nRegOSCTRIM)
	if err != nil {
		return 0, err
	}
	ctrl, err := d.readReg(mcp7940nRegControl)
	if err != nil {
		return 0, err
	}
	step := MCP7940NTrimFinePPM
	if ctrl&mcp7940nCtrlCRSTRIM != 0 {
		step = MCP7940NTrimCoarsePPM
	}
	sign := -1.0
	if t&mcp7940nTrimSign != 0 {
		sign = 1.0
	}
	return sign * float64(t&0x7F) * step, nil
}

// UseExternalClock selects an external 32.768 kHz clock on X1 (EXTOSC; false = crystal).
func (d *MCP7940NFull) UseExternalClock(on bool) error {
	var set uint8
	if on {
		set = mcp7940nCtrlEXTOSC
	}
	return d.updateReg(mcp7940nRegControl, mcp7940nCtrlEXTOSC, set)
}

// ReadSRAM reads length bytes from the SRAM at address (0-63) in one burst. Returns
// ErrMCP7940NArgument if the range is empty or leaves the SRAM.
func (d *MCP7940NFull) ReadSRAM(address, length int) ([]byte, error) {
	if address < 0 || address >= MCP7940NSRAMSize || length < 1 || length > MCP7940NSRAMSize-address {
		return nil, ErrMCP7940NArgument
	}
	return d.conn.ReadReg(uint32(mcp7940nRegSRAM)+uint32(address), length)
}

// WriteSRAM writes data to the SRAM at address (0-63) in one transaction. Returns
// ErrMCP7940NArgument if the range is empty or leaves the SRAM.
func (d *MCP7940NFull) WriteSRAM(address int, data []byte) error {
	if address < 0 || address >= MCP7940NSRAMSize || len(data) < 1 || len(data) > MCP7940NSRAMSize-address {
		return ErrMCP7940NArgument
	}
	return d.conn.WriteReg(uint32(mcp7940nRegSRAM)+uint32(address), data)
}

// OnInterrupt subscribes to alarm interrupts: an edge on the connection's IntPin (MFP; rising
// when ALMPOL = 1, falling otherwise), or a 1 s polling goroutine without one. callback receives
// the MCP7940NSourceAlarm* bitmask of the alarms that fired (their flags are cleared).
func (d *MCP7940NFull) OnInterrupt(callback func(uint8)) error {
	_ = d.OffInterrupt()
	trigger := connection.Falling
	pin := d.conn.IntPin()
	if pin != nil {
		v, err := d.readReg(mcp7940nRegAlm0 + 3)
		if err != nil {
			return err
		}
		if v&mcp7940nALMPOL != 0 {
			trigger = connection.Rising
		}
	}
	d.mu.Lock()
	d.callback = callback
	if pin == nil {
		poll := connection.NewPollingInputPin(time.Second)
		d.pollPin = poll
		pin = poll
	}
	d.mu.Unlock()

	unsub := pin.OnEdge(trigger, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops delivery.
func (d *MCP7940NFull) OffInterrupt() error {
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

// PollInterrupt reads both alarm flags, clears the ones that are set and returns their
// MCP7940NSourceAlarm* bitmask.
func (d *MCP7940NFull) PollInterrupt() (uint8, error) {
	var flags uint8
	for i, reg := range [2]uint8{mcp7940nRegAlm0 + 3, mcp7940nRegAlm1 + 3} {
		v, err := d.readReg(reg)
		if err != nil {
			return flags, err
		}
		if v&mcp7940nALMIF != 0 {
			flags |= 1 << uint(i)
			if err := d.writeReg(reg, v&^mcp7940nALMIF); err != nil {
				return flags, err
			}
		}
	}
	return flags, nil
}

func (d *MCP7940NFull) handleEdge() {
	flags, err := d.PollInterrupt()
	if err != nil {
		return
	}
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if flags != 0 && cb != nil {
		cb(flags)
	}
}

func mcp7940nEnableBits(source uint8) (uint8, error) {
	if source == 0 || source&^(MCP7940NSourceAlarm0|MCP7940NSourceAlarm1) != 0 {
		return 0, ErrMCP7940NArgument
	}
	var bits uint8
	if source&MCP7940NSourceAlarm0 != 0 {
		bits |= mcp7940nCtrlALM0EN
	}
	if source&MCP7940NSourceAlarm1 != 0 {
		bits |= mcp7940nCtrlALM1EN
	}
	return bits, nil
}

// EnableInterrupt sets ALMxEN for the given MCP7940NSourceAlarm* bits and SQWEN = 0. Returns
// ErrMCP7940NArgument if source is empty or has unknown bits.
func (d *MCP7940NFull) EnableInterrupt(source uint8) error {
	bits, err := mcp7940nEnableBits(source)
	if err != nil {
		return err
	}
	return d.updateReg(mcp7940nRegControl, mcp7940nCtrlSQWEN, bits)
}

// DisableInterrupt clears ALMxEN for the given MCP7940NSourceAlarm* bits and SQWEN. Returns
// ErrMCP7940NArgument if source is empty or has unknown bits.
func (d *MCP7940NFull) DisableInterrupt(source uint8) error {
	bits, err := mcp7940nEnableBits(source)
	if err != nil {
		return err
	}
	return d.updateReg(mcp7940nRegControl, mcp7940nCtrlSQWEN|bits, 0)
}
