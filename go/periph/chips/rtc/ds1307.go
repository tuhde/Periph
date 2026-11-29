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
