package rtc

import (
	"bytes"
	"errors"
	"testing"
)

// newDS1307Full builds a DS1307Full over the FIFO mock, consuming the constructor's presence
// read.
func newDS1307Full(t *testing.T) (*DS1307Full, *mockConnection) {
	t.Helper()
	conn := newMockConnection()
	conn.queueRead([]byte{0x00})
	d, err := NewDS1307Full(conn)
	if err != nil {
		t.Fatalf("NewDS1307Full: %v", err)
	}
	conn.writes = nil
	return d, conn
}

// lastWrite returns the last register write (register byte plus data).
func lastWrite(conn *mockConnection) []byte {
	w := dataWrites(conn)
	if len(w) == 0 {
		return nil
	}
	return w[len(w)-1]
}

func TestDS1307ConstructReadsOnly(t *testing.T) {
	conn := newMockConnection()
	if _, err := NewDS1307Minimal(conn); err != nil {
		t.Fatalf("NewDS1307Minimal: %v", err)
	}
	if len(conn.writes) != 1 || !bytes.Equal(conn.writes[0], []byte{0x00}) {
		t.Errorf("constructor: want one pointer write to 0x00, got %v", conn.writes)
	}
}

func TestDS1307HourConversion(t *testing.T) {
	for _, c := range []struct {
		raw  uint8
		hour int
	}{{0x62, 14}, {0x52, 0}, {0x72, 12}, {0x51, 11}, {0x23, 23}, {0x09, 9}} {
		if got := ds1307DecodeHour(c.raw); got != c.hour {
			t.Errorf("decode 0x%02X: got %d want %d", c.raw, got, c.hour)
		}
	}
	for _, c := range []struct {
		hour   int
		hour12 bool
		raw    uint8
	}{{0, true, 0x52}, {12, true, 0x72}, {23, true, 0x71}, {11, true, 0x51}, {23, false, 0x23}} {
		if got := ds1307EncodeHour(c.hour, c.hour12); got != c.raw {
			t.Errorf("encode %d/%v: got 0x%02X want 0x%02X", c.hour, c.hour12, got, c.raw)
		}
	}
}

func TestDS1307GetSetDatetime(t *testing.T) {
	d, conn := newDS1307Full(t)
	// 2026-11-29 Sunday 14:30:45 with CH set (masked off).
	conn.queueRead([]byte{0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26})
	year, month, day, weekday, hour, minute, second, err := d.GetDatetime()
	if err != nil || year != 2026 || month != 11 || day != 29 || weekday != 7 || hour != 14 || minute != 30 || second != 45 {
		t.Errorf("GetDatetime: got %d-%d-%d wd=%d %d:%d:%d err=%v", year, month, day, weekday, hour, minute, second, err)
	}

	if err := d.SetDatetime(2026, 11, 29, 7, 23, 59, 58); err != nil {
		t.Fatalf("SetDatetime: %v", err)
	}
	want := []byte{0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26}
	if w := dataWrites(conn); len(w) != 1 || !bytes.Equal(w[0], want) {
		t.Errorf("SetDatetime: want one write %X, got %X", want, w)
	}

	conn.writes = nil
	for _, b := range [][7]int{
		{2100, 1, 1, 5, 0, 0, 0}, {1999, 1, 1, 5, 0, 0, 0}, {2026, 1, 1, 0, 0, 0, 0},
		{2026, 1, 1, 8, 0, 0, 0}, {2026, 13, 1, 1, 0, 0, 0}, {2026, 1, 32, 1, 0, 0, 0},
		{2026, 1, 1, 1, 24, 0, 0}, {2026, 1, 1, 1, 0, 60, 0}, {2026, 1, 1, 1, 0, 0, 60},
	} {
		if err := d.SetDatetime(b[0], b[1], b[2], b[3], b[4], b[5], b[6]); !errors.Is(err, ErrDS1307Argument) {
			t.Errorf("SetDatetime(%v): want ErrDS1307Argument, got %v", b, err)
		}
	}
	if len(dataWrites(conn)) != 0 {
		t.Errorf("rejected SetDatetime wrote %X", dataWrites(conn))
	}
}

func TestDS1307HaltStart(t *testing.T) {
	d, conn := newDS1307Full(t)
	conn.queueRead([]byte{0x42})
	if ok, _ := d.IsRunning(); !ok {
		t.Error("IsRunning: want true for CH = 0")
	}
	conn.queueRead([]byte{0x42})
	_ = d.Halt()
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x00, 0xC2}) {
		t.Errorf("Halt: got %X", w)
	}
	conn.queueRead([]byte{0xC2})
	if ok, _ := d.Valid(); ok {
		t.Error("Valid: want false for CH = 1")
	}
	conn.queueRead([]byte{0xC2})
	_ = d.Start()
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x00, 0x42}) {
		t.Errorf("Start: got %X", w)
	}
}

func TestDS1307PartialAccess(t *testing.T) {
	d, conn := newDS1307Full(t)
	conn.queueRead([]byte{0x05, 0x07, 0x69})
	if h, m, s, _ := d.GetTime(); h != 21 || m != 7 || s != 5 {
		t.Errorf("GetTime: got %d:%d:%d", h, m, s)
	}
	conn.queueRead([]byte{0x03, 0x31, 0x12, 0x99})
	if y, mo, dd, wd, _ := d.GetDate(); y != 2099 || mo != 12 || dd != 31 || wd != 3 {
		t.Errorf("GetDate: got %d-%d-%d wd=%d", y, mo, dd, wd)
	}

	// SetTime keeps CH and 12-hour mode.
	conn.queueRead([]byte{0x80, 0x00, 0x40})
	_ = d.SetTime(13, 45, 30)
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x00, 0xB0, 0x45, 0x61}) {
		t.Errorf("SetTime: got %X", w)
	}
	_ = d.SetDate(2024, 2, 29, 4)
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x03, 0x04, 0x29, 0x02, 0x24}) {
		t.Errorf("SetDate: got %X", w)
	}
	if !errors.Is(d.SetTime(24, 0, 0), ErrDS1307Argument) || !errors.Is(d.SetDate(2026, 0, 1, 1), ErrDS1307Argument) {
		t.Error("SetTime/SetDate: want ErrDS1307Argument for out-of-range fields")
	}
}

func TestDS1307HourModeAndControl(t *testing.T) {
	d, conn := newDS1307Full(t)
	conn.queueRead([]byte{0x23})
	_ = d.SetHourMode(true)
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x02, 0x71}) {
		t.Errorf("SetHourMode(true): got %X", w)
	}
	conn.queueRead([]byte{0x71})
	_ = d.SetHourMode(false)
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x02, 0x23}) {
		t.Errorf("SetHourMode(false): got %X", w)
	}

	for _, c := range []struct {
		hz    int
		value uint8
	}{{1, 0x90}, {4096, 0x91}, {8192, 0x92}, {32768, 0x93}, {0, 0x83}} {
		before := uint8(0x83)
		if c.hz == 0 {
			before = 0x93
		}
		conn.queueRead([]byte{before})
		_ = d.SetSquareWave(c.hz)
		if w := lastWrite(conn); !bytes.Equal(w, []byte{0x07, c.value}) {
			t.Errorf("SetSquareWave(%d): got %X", c.hz, w)
		}
	}
	conn.writes = nil
	if !errors.Is(d.SetSquareWave(512), ErrDS1307Argument) || len(conn.writes) != 0 {
		t.Error("SetSquareWave(512): want ErrDS1307Argument and no bus access")
	}
	conn.queueRead([]byte{0x93})
	_ = d.SetOutput(false)
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x07, 0x03}) {
		t.Errorf("SetOutput(false): got %X", w)
	}
	conn.queueRead([]byte{0x03})
	_ = d.SetOutput(true)
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x07, 0x83}) {
		t.Errorf("SetOutput(true): got %X", w)
	}
	conn.queueRead([]byte{0x83})
	if c, _ := d.GetControl(); c != 0x83 {
		t.Errorf("GetControl: got 0x%02X", c)
	}
}

func TestDS1307RAM(t *testing.T) {
	d, conn := newDS1307Full(t)
	_ = d.WriteRAM(0, []byte("Hi"))
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x08, 'H', 'i'}) {
		t.Errorf("WriteRAM: got %X", w)
	}
	conn.writes = nil
	conn.queueRead([]byte("Hi"))
	if b, _ := d.ReadRAM(0, 2); string(b) != "Hi" || !bytes.Equal(conn.writes[0], []byte{0x08}) {
		t.Errorf("ReadRAM: got %q, pointer %X", b, conn.writes)
	}
	_ = d.WriteRAM(55, []byte{0xA5})
	if w := lastWrite(conn); !bytes.Equal(w, []byte{0x3F, 0xA5}) {
		t.Errorf("WriteRAM(55): got %X", w)
	}
	conn.writes = nil
	if _, err := d.ReadRAM(56, 1); !errors.Is(err, ErrDS1307Argument) {
		t.Error("ReadRAM(56): want ErrDS1307Argument")
	}
	if _, err := d.ReadRAM(50, 7); !errors.Is(err, ErrDS1307Argument) {
		t.Error("ReadRAM(50, 7): want ErrDS1307Argument")
	}
	if !errors.Is(d.WriteRAM(55, []byte("ab")), ErrDS1307Argument) || !errors.Is(d.WriteRAM(0, nil), ErrDS1307Argument) {
		t.Error("WriteRAM: want ErrDS1307Argument for a wrap or an empty write")
	}
	if len(conn.writes) != 0 {
		t.Errorf("rejected RAM access touched the bus: %X", conn.writes)
	}
}
