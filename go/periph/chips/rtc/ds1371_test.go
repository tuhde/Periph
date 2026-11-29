package rtc

import (
	"bytes"
	"errors"
	"testing"
)

// newDS1371Full builds a DS1371Full over the FIFO mock, consuming the constructor's presence
// read.
func newDS1371Full(t *testing.T) (*DS1371Full, *mockConnection) {
	t.Helper()
	conn := newMockConnection()
	conn.queueRead([]byte{0x80})
	d, err := NewDS1371Full(conn)
	if err != nil {
		t.Fatalf("NewDS1371Full: %v", err)
	}
	conn.writes = nil
	return d, conn
}

func expectWrites(t *testing.T, conn *mockConnection, want ...[]byte) {
	t.Helper()
	got := dataWrites(conn)
	if len(got) != len(want) {
		t.Fatalf("writes: got %X, want %X", got, want)
	}
	for i := range want {
		if !bytes.Equal(got[i], want[i]) {
			t.Errorf("write %d: got %X, want %X", i, got[i], want[i])
		}
	}
}

func TestDS1371ConstructReadsOnly(t *testing.T) {
	conn := newMockConnection()
	if _, err := NewDS1371Minimal(conn); err != nil {
		t.Fatalf("NewDS1371Minimal: %v", err)
	}
	if len(conn.writes) != 1 || !bytes.Equal(conn.writes[0], []byte{0x08}) {
		t.Errorf("constructor: want one pointer write to 0x08, got %v", conn.writes)
	}
}

func TestDS1371CalendarConversion(t *testing.T) {
	cases := []struct {
		s    uint32
		want [7]int
	}{
		{0, [7]int{1970, 1, 1, 4, 0, 0, 0}},
		{0x7FFFFFFF, [7]int{2038, 1, 19, 2, 3, 14, 7}},
		{0xFFFFFFFF, [7]int{2106, 2, 7, 7, 6, 28, 15}},
		{951782400, [7]int{2000, 2, 29, 2, 0, 0, 0}},
	}
	for _, c := range cases {
		y, mo, d, wd, h, mi, s := DS1371SecondsToDatetime(c.s)
		if got := [7]int{y, mo, d, wd, h, mi, s}; got != c.want {
			t.Errorf("SecondsToDatetime(%d) = %v, want %v", c.s, got, c.want)
		}
	}
	if s, err := DS1371DatetimeToSeconds(2027, 1, 1, 12, 0, 0); err != nil || s != 1798804800 {
		t.Errorf("DatetimeToSeconds = %d, %v", s, err)
	}
	if s, err := DS1371DatetimeToSeconds(2106, 2, 7, 6, 28, 15); err != nil || s != 0xFFFFFFFF {
		t.Errorf("DatetimeToSeconds max = %d, %v", s, err)
	}
	for _, bad := range [][6]int{{2106, 2, 7, 6, 28, 16}, {2027, 2, 29, 0, 0, 0}, {1969, 12, 31, 0, 0, 0}} {
		if _, err := DS1371DatetimeToSeconds(bad[0], bad[1], bad[2], bad[3], bad[4], bad[5]); !errors.Is(err, ErrDS1371Argument) {
			t.Errorf("DatetimeToSeconds(%v): want ErrDS1371Argument, got %v", bad, err)
		}
	}
}

func TestDS1371Counter(t *testing.T) {
	d, conn := newDS1371Full(t)
	conn.queueRead([]byte{0x80, 0x1C, 0x3E, 0x6B})
	if s, _ := d.GetSeconds(); s != 0x6B3E1C80 {
		t.Errorf("GetSeconds = %X", s)
	}
	conn.writes = nil
	if err := d.SetSeconds(0x12345678); err != nil {
		t.Fatal(err)
	}
	expectWrites(t, conn, []byte{0x00, 0x78, 0x56, 0x34, 0x12}, []byte{0x08, 0x01})

	conn.queueRead([]byte{0xC0, 0x87, 0x37, 0x6B})
	y, mo, day, wd, h, mi, s, err := d.GetDatetime()
	if err != nil || [7]int{y, mo, day, wd, h, mi, s} != [7]int{2027, 1, 1, 5, 11, 2, 24} {
		t.Errorf("GetDatetime = %v %v", [7]int{y, mo, day, wd, h, mi, s}, err)
	}
	conn.writes = nil
	if err := d.SetDatetime(2027, 1, 1, 5, 12, 0, 0); err != nil {
		t.Fatal(err)
	}
	expectWrites(t, conn, []byte{0x00, 0x40, 0x95, 0x37, 0x6B}, []byte{0x08, 0x01})
	conn.writes = nil
	if err := d.SetDatetime(2027, 1, 1, 0, 12, 0, 0); !errors.Is(err, ErrDS1371Argument) || len(conn.writes) != 0 {
		t.Errorf("SetDatetime bad weekday: %v, writes %v", err, conn.writes)
	}
}

func TestDS1371OscillatorAndSquareWave(t *testing.T) {
	d, conn := newDS1371Full(t)
	conn.queueRead([]byte{0x81})
	if stopped, _ := d.OscillatorStopped(); !stopped {
		t.Error("OscillatorStopped: want true")
	}
	_ = d.ClearOscillatorFlag()
	conn.queueRead([]byte{0x06})
	_ = d.StopOscillator()
	conn.queueRead([]byte{0x86})
	_ = d.StartOscillator()
	conn.queueRead([]byte{0x06})
	_ = d.SetSquareWave(4096)
	conn.queueRead([]byte{0x03})
	_ = d.SetSquareWave(0)
	expectWrites(t, conn, []byte{0x08, 0x01}, []byte{0x07, 0x86}, []byte{0x07, 0x06}, []byte{0x07, 0x02}, []byte{0x07, 0x0A})
	if err := d.SetSquareWave(2); !errors.Is(err, ErrDS1371Argument) {
		t.Errorf("SetSquareWave(2): %v", err)
	}
}

func TestDS1371AlarmAndWatchdog(t *testing.T) {
	d, conn := newDS1371Full(t)
	conn.queueRead([]byte{0x66})
	_ = d.SetAlarm(5, true)
	expectWrites(t, conn, []byte{0x07, 0x06}, []byte{0x04, 5, 0, 0}, []byte{0x07, 0x4F})
	if !errors.Is(d.SetAlarm(0, true), ErrDS1371Argument) || !errors.Is(d.SetAlarm(0x1000000, true), ErrDS1371Argument) {
		t.Error("SetAlarm range")
	}

	conn.writes = nil
	conn.queueRead([]byte{0x46})
	_ = d.SetWatchdog(2048)
	expectWrites(t, conn, []byte{0x07, 0x26}, []byte{0x04, 0x00, 0x08, 0x00}, []byte{0x07, 0x6F})
	if !errors.Is(d.SetWatchdog(0), ErrDS1371Argument) {
		t.Error("SetWatchdog range")
	}
	conn.queueRead([]byte{0x00, 0x08, 0x00})
	if v, _ := d.GetWatchdog(); v != 2048 {
		t.Errorf("GetWatchdog = %d", v)
	}
	conn.writes = nil
	_ = d.FeedWatchdog()
	if len(conn.writes) != 1 || !bytes.Equal(conn.writes[0], []byte{0x04}) {
		t.Errorf("FeedWatchdog: %v", conn.writes)
	}

	conn.writes = nil
	conn.queueRead([]byte{0x6F})
	_ = d.DisableAlarm()
	_ = d.WriteRAM([]byte{1, 2, 3})
	expectWrites(t, conn, []byte{0x07, 0x2E}, []byte{0x04, 1, 2, 3})
	if !errors.Is(d.WriteRAM([]byte{1, 2}), ErrDS1371Argument) {
		t.Error("WriteRAM length")
	}
	conn.queueRead([]byte{1, 2, 3})
	if ram, _ := d.ReadRAM(); !bytes.Equal(ram, []byte{1, 2, 3}) {
		t.Errorf("ReadRAM = %v", ram)
	}
	conn.queueRead([]byte{0x2E})
	if c, _ := d.GetControl(); c != 0x2E {
		t.Errorf("GetControl = %X", c)
	}
}

func TestDS1371FlagsAndInterrupts(t *testing.T) {
	d, conn := newDS1371Full(t)
	conn.queueRead([]byte{0x81})
	if af, _ := d.AlarmFlag(); !af {
		t.Error("AlarmFlag: want true")
	}
	conn.queueRead([]byte{0x81})
	_ = d.ClearAlarmFlag()
	expectWrites(t, conn, []byte{0x08, 0x80})

	conn.writes = nil
	conn.queueRead([]byte{0x01})
	if s, _ := d.PollInterrupt(); s != DS1371StatusAlarm {
		t.Errorf("PollInterrupt = %X", s)
	}
	conn.queueRead([]byte{0x00})
	if s, _ := d.PollInterrupt(); s != 0 {
		t.Errorf("PollInterrupt idle = %X", s)
	}
	expectWrites(t, conn, []byte{0x08, 0x00})

	conn.writes = nil
	conn.queueRead([]byte{0x06})
	_ = d.EnableInterrupt(DS1371SourceWatchdog)
	conn.queueRead([]byte{0x6F})
	_ = d.EnableInterrupt(DS1371SourceAlarm)
	conn.queueRead([]byte{0x4F})
	_ = d.DisableInterrupt(DS1371SourceAlarm)
	expectWrites(t, conn, []byte{0x07, 0x26}, []byte{0x07, 0x6F}, []byte{0x07, 0x0F}, []byte{0x07, 0x4F}, []byte{0x07, 0x06})
	if !errors.Is(d.EnableInterrupt(3), ErrDS1371Argument) || !errors.Is(d.DisableInterrupt(0), ErrDS1371Argument) {
		t.Error("interrupt source check")
	}
}
