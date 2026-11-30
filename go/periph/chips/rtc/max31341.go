package rtc

import (
	"errors"
	"fmt"
	"math"
	"sync"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// MAX31341 register addresses.
const (
	max31341RegConfig1     uint8 = 0x00
	max31341RegConfig2     uint8 = 0x01
	max31341RegIntPolarity uint8 = 0x02
	max31341RegTimerConfig uint8 = 0x03
	max31341RegIntEn       uint8 = 0x04
	max31341RegIntStatus   uint8 = 0x05
	max31341RegSeconds     uint8 = 0x06
	max31341RegAlm1Sec     uint8 = 0x0D
	max31341RegAlm2Min     uint8 = 0x11
	max31341RegTimerCount  uint8 = 0x14
	max31341RegTimerInit   uint8 = 0x15
	max31341RegRAM         uint8 = 0x16
	max31341RegPwrMgmt     uint8 = 0x56
	max31341RegTrickle     uint8 = 0x57
	max31341RegClockSync   uint8 = 0x58
	max31341RegRevID       uint8 = 0x59
)

// MAX31341 bit fields.
const (
	max31341Cfg1ECLK   uint8 = 0x80
	max31341Cfg1INTCN  uint8 = 0x40
	max31341Cfg1CLKSEL uint8 = 0x30
	max31341Cfg1OSCONZ uint8 = 0x08
	max31341Cfg1RS     uint8 = 0x06
	max31341Cfg1SWRSTN uint8 = 0x01

	max31341Cfg2DataReten  uint8 = 0x40
	max31341Cfg2BREF       uint8 = 0x30
	max31341Cfg2I2CTimeout uint8 = 0x08
	max31341Cfg2RdRTC      uint8 = 0x04
	max31341Cfg2SetRTC     uint8 = 0x02

	max31341PolAIP  uint8 = 0x40
	max31341PolEIP1 uint8 = 0x20

	max31341TmrTPAUSE uint8 = 0x20
	max31341TmrTE     uint8 = 0x10
	max31341TmrTRPT   uint8 = 0x04

	max31341SyncExt1Hz   uint8 = 0x00
	max31341SyncExtFast  uint8 = 0x01
	max31341SyncInternal uint8 = 0x02

	max31341TrickleDiode uint8 = 0x04
	max31341SourceMask   uint8 = 0x37
	max31341RevID        uint8 = 0x1
	max31341SetRTCTime         = 10 * time.Millisecond
)

// MAX31341Address is the fixed 7-bit I²C address.
const MAX31341Address uint8 = 0x69

// MAX31341 interrupt sources (Int_en_reg / Int_status_reg bits) and status flags.
const (
	// MAX31341SourceAlarm1 is the alarm 1 match.
	MAX31341SourceAlarm1 uint8 = 0x01
	// MAX31341SourceAlarm2 is the alarm 2 match.
	MAX31341SourceAlarm2 uint8 = 0x02
	// MAX31341SourceTimer is the countdown timer reaching zero.
	MAX31341SourceTimer uint8 = 0x04
	// MAX31341SourceDigital is an edge on D1.
	MAX31341SourceDigital uint8 = 0x10
	// MAX31341SourceAnalog is AIN crossing the threshold (power-fail flag in power-management mode).
	MAX31341SourceAnalog uint8 = 0x20
	// MAX31341StatusLossOfSignal flags an external clock out of range.
	MAX31341StatusLossOfSignal uint8 = 0x80
	// MAX31341StatusOscStop flags a stopped oscillator.
	MAX31341StatusOscStop uint8 = 0x40
)

// MAX31341RAMSize is the size of the RAM in bytes.
const MAX31341RAMSize = 64

// MAX31341Any marks an alarm field as masked (don't care).
const MAX31341Any = -1

// SetPowerManagement supply selections.
const (
	// MAX31341SupplyAuto selects the supply automatically.
	MAX31341SupplyAuto = -1
	// MAX31341SupplyVCC runs from VCC (manual).
	MAX31341SupplyVCC = 0
	// MAX31341SupplyBackup runs from AIN, the backup supply (manual).
	MAX31341SupplyBackup = 1
)

// ErrMAX31341Argument is returned (and nothing is written) for an out-of-range argument.
var ErrMAX31341Argument = errors.New("MAX31341: argument out of range")

var (
	max31341SqwRates   = map[int]uint8{1: 0x00, 4096: 0x02, 8192: 0x04, 32768: 0x06}
	max31341TimerRates = map[int]uint8{1024: 0x00, 256: 0x01, 64: 0x02, 16: 0x03}
	max31341ExtClocks  = map[int]uint8{1: 0x00, 50: 0x10, 60: 0x20, 32768: 0x30}
	max31341TrickleRs  = map[int]uint8{3: 0x08, 6: 0x0A, 11: 0x0B}
	max31341Thresholds = []float64{1.3, 1.7, 2.0, 2.2}
)

func max31341BCDToInt(b uint8) int { return int(b>>4)*10 + int(b&0x0F) }

func max31341IntToBCD(v int) uint8 { return uint8(v/10)<<4 | uint8(v%10) }

// MAX31341Alarm holds alarm fields; MAX31341Any (-1) masks a field. Day (weekday 1-7) and Date
// (1-31) are exclusive; alarm 2 has no Second. NewMAX31341Alarm returns one with every field
// masked.
type MAX31341Alarm struct {
	Second, Minute, Hour, Day, Date int
}

// NewMAX31341Alarm returns an alarm with every field set to MAX31341Any (every second for
// alarm 1, every minute for alarm 2); set the fields to match.
func NewMAX31341Alarm() MAX31341Alarm {
	return MAX31341Alarm{MAX31341Any, MAX31341Any, MAX31341Any, MAX31341Any, MAX31341Any}
}

// MAX31341Minimal is the minimal interface of the MAX31341 low-current I²C real-time clock: a
// BCD calendar (24-hour only, century bit, years 2000-2199). Fixed address 0x69.
//
// The chip powers up with its digital block in reset and the oscillator off; the constructor
// checks RevID_reg (upper nibble 0x1), writes SWRSTN = 1 / OSCONZ = 0 only if the chip is still
// in that state (a running clock is never reset) and keeps Rd_RTC = 1. weekday is
// 1=Monday..7=Sunday (the chip's Day register has no fixed meaning).
type MAX31341Minimal struct {
	conn  connection.RegisterConnection
	sleep func(time.Duration)
}

// NewMAX31341Minimal creates a MAX31341Minimal, checks the revision and starts the chip if it is
// still in its power-up state.
func NewMAX31341Minimal(conn connection.RegisterConnection) (*MAX31341Minimal, error) {
	d := &MAX31341Minimal{conn: conn, sleep: time.Sleep}
	rev, err := d.readReg(max31341RegRevID)
	if err != nil {
		return nil, fmt.Errorf("MAX31341: device not responding: %w", err)
	}
	if rev>>4 != max31341RevID {
		return nil, fmt.Errorf("MAX31341: unexpected REVID 0x%X", rev>>4)
	}
	cfg1, err := d.readReg(max31341RegConfig1)
	if err != nil {
		return nil, err
	}
	if cfg1&max31341Cfg1SWRSTN == 0 || cfg1&max31341Cfg1OSCONZ != 0 {
		if err := d.writeReg(max31341RegConfig1, (cfg1|max31341Cfg1SWRSTN)&^max31341Cfg1OSCONZ); err != nil {
			return nil, err
		}
	}
	cfg2, err := d.readReg(max31341RegConfig2)
	if err != nil {
		return nil, err
	}
	if cfg2&max31341Cfg2RdRTC == 0 {
		if err := d.writeReg(max31341RegConfig2, cfg2|max31341Cfg2RdRTC); err != nil {
			return nil, err
		}
	}
	return d, nil
}

func (d *MAX31341Minimal) readReg(reg uint8) (uint8, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *MAX31341Minimal) writeReg(reg, val uint8) error {
	return d.conn.WriteReg(uint32(reg), []byte{val})
}

func (d *MAX31341Minimal) updateReg(reg, clear, set uint8) error {
	v, err := d.readReg(reg)
	if err != nil {
		return err
	}
	return d.writeReg(reg, v&^clear|set)
}

// GetDatetime reads the running clock in one burst (0x06-0x0C). year is 2000-2199 (the century
// bit adds 100), hour 0-23, weekday 1=Monday..7=Sunday.
func (d *MAX31341Minimal) GetDatetime() (year, month, day, weekday, hour, minute, second int, err error) {
	b, err := d.conn.ReadReg(uint32(max31341RegSeconds), 7)
	if err != nil {
		return
	}
	year = 2000 + max31341BCDToInt(b[6])
	if b[5]&0x80 != 0 {
		year += 100
	}
	return year, max31341BCDToInt(b[5] & 0x1F), max31341BCDToInt(b[4] & 0x3F), int(b[3] & 0x07),
		max31341BCDToInt(b[2] & 0x3F), max31341BCDToInt(b[1] & 0x7F), max31341BCDToInt(b[0] & 0x7F), nil
}

// SetDatetime writes the time registers in one transaction and loads them into the clock by
// pulsing Set_RTC (1, wait 10 ms, 0); the new time runs one second later. Returns
// ErrMAX31341Argument (writing nothing) if a field is out of range (year 2000-2199, day 1-31,
// weekday 1-7).
func (d *MAX31341Minimal) SetDatetime(year, month, day, weekday, hour, minute, second int) error {
	if year < 2000 || year > 2199 || month < 1 || month > 12 || day < 1 || day > 31 || weekday < 1 ||
		weekday > 7 || hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59 {
		return ErrMAX31341Argument
	}
	var century uint8
	if year >= 2100 {
		century = 0x80
	}
	b := []byte{max31341IntToBCD(second), max31341IntToBCD(minute), max31341IntToBCD(hour), uint8(weekday),
		max31341IntToBCD(day), century | max31341IntToBCD(month), max31341IntToBCD(year % 100)}
	if err := d.conn.WriteReg(uint32(max31341RegSeconds), b); err != nil {
		return err
	}
	cfg2, err := d.readReg(max31341RegConfig2)
	if err != nil {
		return err
	}
	cfg2 &^= max31341Cfg2SetRTC
	if err := d.writeReg(max31341RegConfig2, cfg2|max31341Cfg2SetRTC); err != nil {
		return err
	}
	d.sleep(max31341SetRTCTime)
	return d.writeReg(max31341RegConfig2, cfg2)
}

// MAX31341Full extends MAX31341Minimal with the oscillator flag and control, both alarms, the
// countdown timer, square wave and external clock, the comparator / power management / trickle
// charger, the D1 input, the bus timeout, data retention, the RAM and the interrupt API.
//
// Int_status_reg clears all flags on a read; the driver keeps flags it has read but not yet
// reported, so OscillatorStopped, AlarmFlag and PollInterrupt/ClearFlags never lose a flag to one
// another.
type MAX31341Full struct {
	*MAX31341Minimal

	mu          sync.Mutex
	pending     uint8
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewMAX31341Full creates a MAX31341Full (same init as Minimal).
func NewMAX31341Full(conn connection.RegisterConnection) (*MAX31341Full, error) {
	m, err := NewMAX31341Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &MAX31341Full{MAX31341Minimal: m}, nil
}

func (d *MAX31341Full) readStatus() (uint8, error) {
	s, err := d.readReg(max31341RegIntStatus)
	if err != nil {
		return 0, err
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	d.pending |= s
	return d.pending, nil
}

func (d *MAX31341Full) takeFlag(mask uint8) (bool, error) {
	s, err := d.readStatus()
	if err != nil {
		return false, err
	}
	d.mu.Lock()
	d.pending &^= mask
	d.mu.Unlock()
	return s&mask != 0, nil
}

func max31341AlarmSource(index int) (uint8, error) {
	switch index {
	case 1:
		return MAX31341SourceAlarm1, nil
	case 2:
		return MAX31341SourceAlarm2, nil
	}
	return 0, ErrMAX31341Argument
}

// OscillatorStopped reports (and consumes) the oscillator stop flag OSF: true if the oscillator
// stopped since the flag was last reported.
func (d *MAX31341Full) OscillatorStopped() (bool, error) {
	return d.takeFlag(MAX31341StatusOscStop)
}

// StartOscillator starts the oscillator (OSCONZ = 0).
func (d *MAX31341Full) StartOscillator() error {
	return d.updateReg(max31341RegConfig1, max31341Cfg1OSCONZ, 0)
}

// StopOscillator stops the oscillator (OSCONZ = 1); the clock stops counting.
func (d *MAX31341Full) StopOscillator() error {
	return d.updateReg(max31341RegConfig1, 0, max31341Cfg1OSCONZ)
}

// SoftReset resets the digital block (SWRSTN 0 -> 1), keeping Config_reg1.
func (d *MAX31341Full) SoftReset() error {
	c, err := d.readReg(max31341RegConfig1)
	if err != nil {
		return err
	}
	if err := d.writeReg(max31341RegConfig1, c&^max31341Cfg1SWRSTN); err != nil {
		return err
	}
	return d.writeReg(max31341RegConfig1, c|max31341Cfg1SWRSTN)
}

// SetAlarm programs alarm 1 or 2 and enables its flag/interrupt (A1IE/A2IE = 1). Only the
// datasheet's rate-table combinations are accepted: the given fields must be a contiguous run
// from the lowest one (Second for alarm 1, Minute for alarm 2); all MAX31341Any = every second
// (alarm 1) / every minute (alarm 2). Returns ErrMAX31341Argument (writing nothing) on a bad
// index, range or combination.
func (d *MAX31341Full) SetAlarm(index int, a MAX31341Alarm) error {
	src, err := max31341AlarmSource(index)
	if err != nil {
		return err
	}
	inRange := func(v, low, high int) bool { return v == MAX31341Any || (v >= low && v <= high) }
	if (index == 2 && a.Second != MAX31341Any) || (a.Day != MAX31341Any && a.Date != MAX31341Any) ||
		!inRange(a.Second, 0, 59) || !inRange(a.Minute, 0, 59) || !inRange(a.Hour, 0, 23) ||
		!inRange(a.Day, 1, 7) || !inRange(a.Date, 1, 31) {
		return ErrMAX31341Argument
	}
	daydate := a.Date
	if a.Day != MAX31341Any {
		daydate = a.Day
	}
	fields := []int{a.Second, a.Minute, a.Hour, daydate}
	reg := max31341RegAlm1Sec
	if index == 2 {
		fields = fields[1:]
		reg = max31341RegAlm2Min
	}
	masked := false
	for _, f := range fields {
		if f == MAX31341Any {
			masked = true
		} else if masked {
			return ErrMAX31341Argument
		}
	}
	regs := make([]byte, len(fields))
	for i, f := range fields {
		switch {
		case f == MAX31341Any:
			regs[i] = 0x80
		case i == len(fields)-1 && a.Day != MAX31341Any:
			regs[i] = 0x40 | max31341IntToBCD(f)
		default:
			regs[i] = max31341IntToBCD(f)
		}
	}
	if err := d.conn.WriteReg(uint32(reg), regs); err != nil {
		return err
	}
	return d.updateReg(max31341RegIntEn, 0, src)
}

// GetAlarm decodes the alarm registers; masked fields (and alarm 2's Second) are MAX31341Any.
func (d *MAX31341Full) GetAlarm(index int) (MAX31341Alarm, error) {
	if _, err := max31341AlarmSource(index); err != nil {
		return MAX31341Alarm{}, err
	}
	b := []byte{0x80, 0, 0, 0}
	if index == 1 {
		r, err := d.conn.ReadReg(uint32(max31341RegAlm1Sec), 4)
		if err != nil {
			return MAX31341Alarm{}, err
		}
		copy(b, r)
	} else {
		r, err := d.conn.ReadReg(uint32(max31341RegAlm2Min), 3)
		if err != nil {
			return MAX31341Alarm{}, err
		}
		copy(b[1:], r)
	}
	field := func(raw, mask uint8) int {
		if raw&0x80 != 0 {
			return MAX31341Any
		}
		return max31341BCDToInt(raw & mask)
	}
	a := MAX31341Alarm{Second: field(b[0], 0x7F), Minute: field(b[1], 0x7F), Hour: field(b[2], 0x3F),
		Day: MAX31341Any, Date: MAX31341Any}
	if b[3]&0x40 != 0 {
		a.Day = field(b[3], 0x3F)
	} else {
		a.Date = field(b[3], 0x3F)
	}
	return a, nil
}

// DisableAlarm disables an alarm's interrupt and flag (A1IE/A2IE = 0).
func (d *MAX31341Full) DisableAlarm(index int) error {
	src, err := max31341AlarmSource(index)
	if err != nil {
		return err
	}
	return d.updateReg(max31341RegIntEn, src, 0)
}

// AlarmFlag reports (and consumes) an alarm flag A1F/A2F: true if the alarm matched since the
// flag was last reported.
func (d *MAX31341Full) AlarmFlag(index int) (bool, error) {
	src, err := max31341AlarmSource(index)
	if err != nil {
		return false, err
	}
	return d.takeFlag(src)
}

// ClearFlags reads Int_status_reg (clearing it) and drops all kept flags; returns every flag set
// since the flags were last reported (MAX31341Source* / MAX31341Status* bits).
func (d *MAX31341Full) ClearFlags() (uint8, error) {
	s, err := d.readStatus()
	if err != nil {
		return 0, err
	}
	d.mu.Lock()
	d.pending = 0
	d.mu.Unlock()
	return s, nil
}

// SetSquareWave outputs a square wave on INTB/CLKOUT (1, 4096, 8192 or 32768 Hz, INTCN = 0), or
// with 0 switches the pin to interrupt output (INTCN = 1). Returns ErrMAX31341Argument for any
// other frequency.
func (d *MAX31341Full) SetSquareWave(frequencyHz int) error {
	if frequencyHz == 0 {
		return d.updateReg(max31341RegConfig1, 0, max31341Cfg1INTCN)
	}
	rs, ok := max31341SqwRates[frequencyHz]
	if !ok {
		return ErrMAX31341Argument
	}
	return d.updateReg(max31341RegConfig1, max31341Cfg1INTCN|max31341Cfg1RS, rs)
}

// SetExternalClock synchronises to a reference on INTA/CLKIN (1, 50, 60 or 32768 Hz: ECLK = 1,
// CLKSEL, Clock_sync_reg = 00 for 1 Hz, 01 otherwise), or with 0 returns to the internal
// oscillator (Clock_sync_reg = 10). Returns ErrMAX31341Argument for any other frequency.
func (d *MAX31341Full) SetExternalClock(frequencyHz int) error {
	if frequencyHz == 0 {
		if err := d.updateReg(max31341RegConfig1, max31341Cfg1ECLK, 0); err != nil {
			return err
		}
		return d.writeReg(max31341RegClockSync, max31341SyncInternal)
	}
	clksel, ok := max31341ExtClocks[frequencyHz]
	if !ok {
		return ErrMAX31341Argument
	}
	sync := max31341SyncExtFast
	if frequencyHz == 1 {
		sync = max31341SyncExt1Hz
	}
	if err := d.writeReg(max31341RegClockSync, sync); err != nil {
		return err
	}
	return d.updateReg(max31341RegConfig1, max31341Cfg1CLKSEL, max31341Cfg1ECLK|clksel)
}

// SetTimer starts the countdown: TIF is set after count / frequencyHz seconds (count 1-255,
// frequencyHz 1024, 256, 64 or 16; repeat reloads Timer_Init at zero). Resets the timer (TE =
// 0), writes Timer_Init, then sets TFS/TRPT and TE = 1. Returns ErrMAX31341Argument for an
// out-of-range argument.
func (d *MAX31341Full) SetTimer(count int, frequencyHz int, repeat bool) error {
	tfs, ok := max31341TimerRates[frequencyHz]
	if !ok || count < 1 || count > 255 {
		return ErrMAX31341Argument
	}
	cfg := tfs
	if repeat {
		cfg |= max31341TmrTRPT
	}
	if err := d.writeReg(max31341RegTimerConfig, cfg); err != nil {
		return err
	}
	if err := d.writeReg(max31341RegTimerInit, uint8(count)); err != nil {
		return err
	}
	return d.writeReg(max31341RegTimerConfig, cfg|max31341TmrTE)
}

// PauseTimer pauses the running countdown (TPAUSE = 1).
func (d *MAX31341Full) PauseTimer() error {
	return d.updateReg(max31341RegTimerConfig, 0, max31341TmrTPAUSE)
}

// ResumeTimer resumes a paused countdown (TPAUSE = 0).
func (d *MAX31341Full) ResumeTimer() error {
	return d.updateReg(max31341RegTimerConfig, max31341TmrTPAUSE, 0)
}

// StopTimer stops and resets the countdown (TE = 0, TPAUSE = 0).
func (d *MAX31341Full) StopTimer() error {
	return d.updateReg(max31341RegTimerConfig, max31341TmrTE|max31341TmrTPAUSE, 0)
}

// ReadTimer reads the current countdown value (Timer_Count, 0-255).
func (d *MAX31341Full) ReadTimer() (uint8, error) {
	return d.readReg(max31341RegTimerCount)
}

// SetComparator uses AIN as a threshold comparator (D_MODE = 00): thresholdV is 1.3, 1.7, 2.0 or
// 2.2 V (BREF); rising selects the crossing that sets the flag (AIP). Returns
// ErrMAX31341Argument for another threshold.
func (d *MAX31341Full) SetComparator(thresholdV float64, rising bool) error {
	bref := -1
	for i, v := range max31341Thresholds {
		if math.Abs(thresholdV-v) < 0.05 {
			bref = i
		}
	}
	if bref < 0 {
		return ErrMAX31341Argument
	}
	if err := d.updateReg(max31341RegPwrMgmt, 0x03, 0x00); err != nil {
		return err
	}
	if err := d.updateReg(max31341RegConfig2, max31341Cfg2BREF, uint8(bref)<<4); err != nil {
		return err
	}
	var aip uint8
	if rising {
		aip = max31341PolAIP
	}
	return d.updateReg(max31341RegIntPolarity, max31341PolAIP, aip)
}

// SetPowerManagement uses AIN as backup supply with power management (D_MODE = 01); the analog
// flag then serves as the power-fail flag. supply is MAX31341SupplyAuto, MAX31341SupplyVCC or
// MAX31341SupplyBackup. Returns ErrMAX31341Argument for another value.
func (d *MAX31341Full) SetPowerManagement(supply int) error {
	var v uint8
	switch supply {
	case MAX31341SupplyAuto:
		v = 0x01
	case MAX31341SupplyVCC:
		v = 0x05
	case MAX31341SupplyBackup:
		v = 0x0D
	default:
		return ErrMAX31341Argument
	}
	return d.writeReg(max31341RegPwrMgmt, v)
}

// SetTrickleCharger configures the trickle charger from VCC to AIN (power-management mode
// only): resistorKohm 3, 6 or 11, or 0 for off; diode adds a series diode to the Schottky
// diode. Maximum current = (VCC - Vdiode - VAIN) / R. Returns ErrMAX31341Argument for another
// resistor value.
func (d *MAX31341Full) SetTrickleCharger(resistorKohm int, diode bool) error {
	if resistorKohm == 0 {
		return d.writeReg(max31341RegTrickle, 0x00)
	}
	v, ok := max31341TrickleRs[resistorKohm]
	if !ok {
		return ErrMAX31341Argument
	}
	if diode {
		v |= max31341TrickleDiode
	}
	return d.writeReg(max31341RegTrickle, v)
}

// SetDigitalInterruptPolarity selects the D1 edge that sets EIF1 (EIP1): true = rising.
func (d *MAX31341Full) SetDigitalInterruptPolarity(rising bool) error {
	var v uint8
	if rising {
		v = max31341PolEIP1
	}
	return d.updateReg(max31341RegIntPolarity, max31341PolEIP1, v)
}

// SetTimeout enables or disables the I²C bus timeout (I2C_TIMEOUT_EN, power-up default on).
func (d *MAX31341Full) SetTimeout(enabled bool) error {
	var v uint8
	if enabled {
		v = max31341Cfg2I2CTimeout
	}
	return d.updateReg(max31341RegConfig2, max31341Cfg2I2CTimeout, v)
}

// EnterDataRetention enters the 5 nA data-retention mode (DATA_RETEN = 1, then OSCONZ = 1). RAM
// and registers are kept; the clock stops counting.
func (d *MAX31341Full) EnterDataRetention() error {
	if err := d.updateReg(max31341RegConfig2, 0, max31341Cfg2DataReten); err != nil {
		return err
	}
	return d.updateReg(max31341RegConfig1, 0, max31341Cfg1OSCONZ)
}

// ExitDataRetention leaves data-retention mode (DATA_RETEN = 0, then OSCONZ = 0).
func (d *MAX31341Full) ExitDataRetention() error {
	if err := d.updateReg(max31341RegConfig2, max31341Cfg2DataReten, 0); err != nil {
		return err
	}
	return d.updateReg(max31341RegConfig1, max31341Cfg1OSCONZ, 0)
}

// ReadRAM reads length RAM bytes from address (0-63) in one burst. Returns ErrMAX31341Argument
// if the range is empty or leaves the RAM.
func (d *MAX31341Full) ReadRAM(address, length int) ([]byte, error) {
	if address < 0 || address >= MAX31341RAMSize || length < 1 || length > MAX31341RAMSize-address {
		return nil, ErrMAX31341Argument
	}
	return d.conn.ReadReg(uint32(max31341RegRAM)+uint32(address), length)
}

// WriteRAM writes data to the RAM at address (0-63) in one transaction. Returns
// ErrMAX31341Argument if the range is empty or leaves the RAM.
func (d *MAX31341Full) WriteRAM(address int, data []byte) error {
	if address < 0 || address >= MAX31341RAMSize || len(data) < 1 || len(data) > MAX31341RAMSize-address {
		return ErrMAX31341Argument
	}
	return d.conn.WriteReg(uint32(max31341RegRAM)+uint32(address), data)
}

// Revision reads the chip revision (REVID, RevID_reg bits 7:4; 0x1 for the MAX31341B/C).
func (d *MAX31341Full) Revision() (uint8, error) {
	v, err := d.readReg(max31341RegRevID)
	return v >> 4, err
}

// OnInterrupt subscribes to interrupts (falling edge on INTA or INTB). Uses the connection's
// IntPin if wired, otherwise falls back to a polling goroutine. The callback gets the
// Int_status_reg flags when any is set.
func (d *MAX31341Full) OnInterrupt(callback func(uint8)) error {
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
func (d *MAX31341Full) OffInterrupt() error {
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

// PollInterrupt reads (and thereby clears) Int_status_reg; returns every flag set since the
// flags were last reported (MAX31341Source* / MAX31341Status* bits).
func (d *MAX31341Full) PollInterrupt() (uint8, error) {
	return d.ClearFlags()
}

func (d *MAX31341Full) handleEdge() {
	status, err := d.PollInterrupt()
	if err != nil || status == 0 {
		return
	}
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if cb != nil {
		cb(status)
	}
}

// EnableInterrupt enables interrupt sources (Int_en_reg, OR of MAX31341Source*) and sets INTCN =
// 1. Returns ErrMAX31341Argument (writing nothing) if empty or unknown bits are set.
func (d *MAX31341Full) EnableInterrupt(source uint8) error {
	if source == 0 || source&^max31341SourceMask != 0 {
		return ErrMAX31341Argument
	}
	if err := d.updateReg(max31341RegIntEn, 0, source); err != nil {
		return err
	}
	return d.updateReg(max31341RegConfig1, 0, max31341Cfg1INTCN)
}

// DisableInterrupt disables interrupt sources (clears their Int_en_reg bits). Returns
// ErrMAX31341Argument (writing nothing) if empty or unknown bits are set.
func (d *MAX31341Full) DisableInterrupt(source uint8) error {
	if source == 0 || source&^max31341SourceMask != 0 {
		return ErrMAX31341Argument
	}
	return d.updateReg(max31341RegIntEn, source, 0)
}
