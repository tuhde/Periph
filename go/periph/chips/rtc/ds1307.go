package rtc

import (
	"errors"
	"fmt"

	"github.com/tuhde/Periph/go/periph/connection"
)

// DS1307 register addresses.
const (
	ds1307RegSeconds uint8 = 0x00
	ds1307RegHours   uint8 = 0x02
	ds1307RegDay     uint8 = 0x03
	ds1307RegControl uint8 = 0x07
	ds1307RegRAM     uint8 = 0x08
)

// DS1307 bit fields.
const (
	ds1307SecondsCH uint8 = 0x80
	ds1307Hours12   uint8 = 0x40
	ds1307HoursPM   uint8 = 0x20

	ds1307ControlOut  uint8 = 0x80
	ds1307ControlSQWE uint8 = 0x10
	ds1307ControlRS   uint8 = 0x03
)

// DS1307Address is the fixed 7-bit I²C address.
const DS1307Address uint8 = 0x68

// DS1307RAMSize is the size of the battery-backed SRAM in bytes (registers 0x08-0x3F).
const DS1307RAMSize = 56

// ErrDS1307Argument is returned for an out-of-range argument (date/time field, square-wave
// frequency or RAM range); nothing is written.
var ErrDS1307Argument = errors.New("DS1307: argument out of range")

func ds1307DecodeHour(raw uint8) int {
	if raw&ds1307Hours12 != 0 {
		h := bcdToInt(raw&0x1F) % 12
		if raw&ds1307HoursPM != 0 {
			h += 12
		}
		return h
	}
	return bcdToInt(raw & 0x3F)
}

func ds1307EncodeHour(hour int, hour12 bool) uint8 {
	if !hour12 {
		return intToBCD(hour)
	}
	h12 := hour % 12
	if h12 == 0 {
		h12 = 12
	}
	v := ds1307Hours12 | intToBCD(h12)
	if hour >= 12 {
		v |= ds1307HoursPM
	}
	return v
}

func ds1307TimeValid(hour, minute, second int) bool {
	return hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59 && second >= 0 && second <= 59
}

func ds1307DateValid(year, month, day, weekday int) bool {
	return year >= 2000 && year <= 2099 && month >= 1 && month <= 12 && day >= 1 && day <= 31 &&
		weekday >= 1 && weekday <= 7
}

func ds1307DateBytes(year, month, day, weekday int) []byte {
	return []byte{uint8(weekday), intToBCD(day), intToBCD(month), intToBCD(year - 2000)}
}

// DS1307Minimal is the Maxim DS1307 64 x 8 serial I²C real-time clock — minimal interface.
//
// Reads and sets the BCD calendar clock with no configuration beyond the connection, which must
// already be bound to address 0x68 (shared with the DS3231, PCF8523 and others — there is no
// identity register) at 100 kHz. The constructor reads SECONDS once and writes nothing.
// weekday is ISO 8601, 1=Monday..7=Sunday; hour is always 0-23 (12-hour data is converted).
type DS1307Minimal struct {
	conn connection.RegisterConnection
}

// NewDS1307Minimal creates a DS1307Minimal and confirms the device answers by reading SECONDS
// (no writes).
func NewDS1307Minimal(conn connection.RegisterConnection) (*DS1307Minimal, error) {
	d := &DS1307Minimal{conn: conn}
	if _, err := conn.ReadReg(uint32(ds1307RegSeconds), 1); err != nil {
		return nil, fmt.Errorf("DS1307: device not responding: %w", err)
	}
	return d, nil
}

// GetDatetime reads the calendar clock (one 7-byte burst from 0x00). 12-hour data is converted
// to 0-23; check Valid (Full) to know whether the clock runs. year is 2000-2099, weekday
// 1=Monday..7=Sunday.
func (d *DS1307Minimal) GetDatetime() (year, month, day, weekday, hour, minute, second int, err error) {
	raw, err := d.conn.ReadReg(uint32(ds1307RegSeconds), 7)
	if err != nil {
		return
	}
	second = bcdToInt(raw[0] & 0x7F)
	minute = bcdToInt(raw[1] & 0x7F)
	hour = ds1307DecodeHour(raw[2])
	weekday = int(raw[3] & 0x07)
	day = bcdToInt(raw[4] & 0x3F)
	month = bcdToInt(raw[5] & 0x1F)
	year = 2000 + bcdToInt(raw[6])
	return
}

// SetDatetime writes the calendar clock in one 7-byte transaction starting at 0x00, with CH = 0
// (starts the oscillator) and 24-hour mode. Returns ErrDS1307Argument (writing nothing) if any
// field is out of range.
func (d *DS1307Minimal) SetDatetime(year, month, day, weekday, hour, minute, second int) error {
	if !ds1307DateValid(year, month, day, weekday) || !ds1307TimeValid(hour, minute, second) {
		return ErrDS1307Argument
	}
	buf := append([]byte{intToBCD(second), intToBCD(minute), intToBCD(hour)},
		ds1307DateBytes(year, month, day, weekday)...)
	return d.conn.WriteReg(uint32(ds1307RegSeconds), buf)
}

// DS1307Full extends DS1307Minimal with clock halt/start, partial time and date access,
// 12/24-hour mode, the square-wave / static output on SQW/OUT and the 56-byte battery-backed
// RAM.
type DS1307Full struct {
	*DS1307Minimal
}

// NewDS1307Full creates a DS1307Full; see NewDS1307Minimal.
func NewDS1307Full(conn connection.RegisterConnection) (*DS1307Full, error) {
	m, err := NewDS1307Minimal(conn)
	if err != nil {
		return nil, err
	}
	return &DS1307Full{DS1307Minimal: m}, nil
}

func (d *DS1307Full) readReg(reg uint8) (uint8, error) {
	b, err := d.conn.ReadReg(uint32(reg), 1)
	if err != nil {
		return 0, err
	}
	return b[0], nil
}

func (d *DS1307Full) writeReg(reg, val uint8) error {
	return d.conn.WriteReg(uint32(reg), []byte{val})
}

// IsRunning reports whether the oscillator runs (SECONDS.CH = 0).
func (d *DS1307Full) IsRunning() (bool, error) {
	v, err := d.readReg(ds1307RegSeconds)
	return v&ds1307SecondsCH == 0, err
}

// Halt stops the oscillator (CH = 1, keeping the seconds value); minimises the backup current.
func (d *DS1307Full) Halt() error {
	v, err := d.readReg(ds1307RegSeconds)
	if err != nil {
		return err
	}
	return d.writeReg(ds1307RegSeconds, v|ds1307SecondsCH)
}

// Start starts the oscillator (CH = 0, keeping the seconds value).
func (d *DS1307Full) Start() error {
	v, err := d.readReg(ds1307RegSeconds)
	if err != nil {
		return err
	}
	return d.writeReg(ds1307RegSeconds, v&^ds1307SecondsCH)
}

// Valid reports whether the clock holds a valid time (CH = 0). CH = 1 after the first power-up
// or a lost backup supply; the chip gives no other sign of an earlier power loss.
func (d *DS1307Full) Valid() (bool, error) {
	return d.IsRunning()
}

// GetTime reads the time registers (0x00-0x02); hour is 0-23.
func (d *DS1307Full) GetTime() (hour, minute, second int, err error) {
	raw, err := d.conn.ReadReg(uint32(ds1307RegSeconds), 3)
	if err != nil {
		return
	}
	return ds1307DecodeHour(raw[2]), bcdToInt(raw[1] & 0x7F), bcdToInt(raw[0] & 0x7F), nil
}

// GetDate reads the date registers (0x03-0x06); weekday is 1=Monday..7=Sunday.
func (d *DS1307Full) GetDate() (year, month, day, weekday int, err error) {
	raw, err := d.conn.ReadReg(uint32(ds1307RegDay), 4)
	if err != nil {
		return
	}
	return 2000 + bcdToInt(raw[3]), bcdToInt(raw[2] & 0x1F), bcdToInt(raw[1] & 0x3F), int(raw[0] & 0x07), nil
}

// SetTime writes SECONDS, MINUTES and HOURS in one transaction, keeping CH (a halted clock
// stays halted) and the current 12/24-hour mode. Returns ErrDS1307Argument (writing nothing) if
// any field is out of range.
func (d *DS1307Full) SetTime(hour, minute, second int) error {
	if !ds1307TimeValid(hour, minute, second) {
		return ErrDS1307Argument
	}
	cur, err := d.conn.ReadReg(uint32(ds1307RegSeconds), 3)
	if err != nil {
		return err
	}
	return d.conn.WriteReg(uint32(ds1307RegSeconds), []byte{
		(cur[0] & ds1307SecondsCH) | intToBCD(second),
		intToBCD(minute),
		ds1307EncodeHour(hour, cur[2]&ds1307Hours12 != 0),
	})
}

// SetDate writes DAY, DATE, MONTH and YEAR in one transaction (weekday 1=Monday..7=Sunday).
// Returns ErrDS1307Argument (writing nothing) if any field is out of range.
func (d *DS1307Full) SetDate(year, month, day, weekday int) error {
	if !ds1307DateValid(year, month, day, weekday) {
		return ErrDS1307Argument
	}
	return d.conn.WriteReg(uint32(ds1307RegDay), ds1307DateBytes(year, month, day, weekday))
}

// SetHourMode switches between 12-hour (true) and 24-hour (false) mode, re-entering the current
// hour. GetDatetime and GetTime return 0-23 either way.
func (d *DS1307Full) SetHourMode(hour12 bool) error {
	raw, err := d.readReg(ds1307RegHours)
	if err != nil {
		return err
	}
	return d.writeReg(ds1307RegHours, ds1307EncodeHour(ds1307DecodeHour(raw), hour12))
}

// SetSquareWave enables the square wave on SQW/OUT at 1, 4096, 8192 or 32768 Hz; 0 clears SQWE
// (the pin then follows OUT). Returns ErrDS1307Argument (writing nothing) for any other value.
func (d *DS1307Full) SetSquareWave(frequencyHz int) error {
	var rs uint8
	switch frequencyHz {
	case 0:
	case 1:
		rs = 0x00
	case 4096:
		rs = 0x01
	case 8192:
		rs = 0x02
	case 32768:
		rs = 0x03
	default:
		return ErrDS1307Argument
	}
	control, err := d.readReg(ds1307RegControl)
	if err != nil {
		return err
	}
	if frequencyHz == 0 {
		return d.writeReg(ds1307RegControl, control&^ds1307ControlSQWE)
	}
	return d.writeReg(ds1307RegControl, (control&^ds1307ControlRS)|ds1307ControlSQWE|rs)
}

// SetOutput drives SQW/OUT as a static level (SQWE = 0, OUT = level): true releases the
// open-drain pin (high via the pull-up), false pulls it low.
func (d *DS1307Full) SetOutput(level bool) error {
	control, err := d.readReg(ds1307RegControl)
	if err != nil {
		return err
	}
	control &^= ds1307ControlSQWE | ds1307ControlOut
	if level {
		control |= ds1307ControlOut
	}
	return d.writeReg(ds1307RegControl, control)
}

// GetControl reads the raw CONTROL byte (OUT bit 7, SQWE bit 4, RS bits 1:0).
func (d *DS1307Full) GetControl() (uint8, error) {
	return d.readReg(ds1307RegControl)
}

// ReadRAM reads length bytes of battery-backed SRAM starting at offset address 0-55 (register
// 0x08 + address). Returns ErrDS1307Argument if the range is empty or outside the 56-byte RAM
// (no wrap past offset 55).
func (d *DS1307Full) ReadRAM(address, length int) ([]byte, error) {
	if !ds1307RAMRange(address, length) {
		return nil, ErrDS1307Argument
	}
	return d.conn.ReadReg(uint32(ds1307RegRAM)+uint32(address), length)
}

// WriteRAM writes data to battery-backed SRAM in one transaction starting at offset address
// 0-55. Returns ErrDS1307Argument (writing nothing) if the range is empty or outside the 56-byte
// RAM (no wrap past offset 55).
func (d *DS1307Full) WriteRAM(address int, data []byte) error {
	if !ds1307RAMRange(address, len(data)) {
		return ErrDS1307Argument
	}
	return d.conn.WriteReg(uint32(ds1307RegRAM)+uint32(address), data)
}

func ds1307RAMRange(address, length int) bool {
	return address >= 0 && address < DS1307RAMSize && length >= 1 && length <= DS1307RAMSize-address
}
