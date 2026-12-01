package rtc

import (
	"bytes"
	"testing"
)

// pcf8563DataWrites returns the writes after start that carry data (skips
// the register-pointer writes of reads).
func pcf8563DataWrites(conn *mockConnection, start int) [][]byte {
	var out [][]byte
	for _, w := range conn.writes[start:] {
		if len(w) > 1 {
			out = append(out, w)
		}
	}
	return out
}

func newPCF8563Full(t *testing.T) (*PCF8563Full, *mockConnection) {
	t.Helper()
	conn := newMockConnection()
	conn.queueRead([]byte{0x08, 0x00}) // Control_status_1/2 presence check
	d, err := NewPCF8563Full(conn)
	if err != nil {
		t.Fatalf("NewPCF8563Full: %v", err)
	}
	return d, conn
}

func expectWrite(t *testing.T, label string, conn *mockConnection, want ...byte) {
	t.Helper()
	if !bytes.Equal(conn.lastWrite(), want) {
		t.Errorf("%s: got %X, want %X", label, conn.lastWrite(), want)
	}
}

func TestPCF8563ConstructWritesNothing(t *testing.T) {
	conn := newMockConnection()
	if _, err := NewPCF8563Minimal(conn); err != nil {
		t.Fatalf("NewPCF8563Minimal: %v", err)
	}
	if w := pcf8563DataWrites(conn, 0); len(w) != 0 {
		t.Errorf("constructor wrote %v", w)
	}
}

func TestPCF8563GetSetDatetime(t *testing.T) {
	d, conn := newPCF8563Full(t)

	// 2026-09-23 Wednesday(3) 14:30:45; VL and C are masked off.
	conn.queueRead([]byte{0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26})
	year, month, day, weekday, hour, minute, second, err := d.GetDatetime()
	if err != nil {
		t.Fatalf("GetDatetime: %v", err)
	}
	if year != 2026 || month != 9 || day != 23 || weekday != 3 || hour != 14 || minute != 30 || second != 45 {
		t.Errorf("GetDatetime: got %d-%d-%d wd=%d %d:%d:%d", year, month, day, weekday, hour, minute, second)
	}

	start := len(conn.writes)
	if err := d.SetDatetime(2026, 12, 31, 4, 23, 59, 58); err != nil {
		t.Fatalf("SetDatetime: %v", err)
	}
	w := pcf8563DataWrites(conn, start)
	want := []byte{pcf8563RegVLSeconds, 0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26}
	if len(w) != 1 || !bytes.Equal(w[0], want) {
		t.Errorf("SetDatetime: got %X, want one burst %X", w, want)
	}

	n := len(conn.writes)
	if err := d.SetDatetime(2100, 1, 1, 5, 0, 0, 0); err != ErrPCF8563Year || len(conn.writes) != n {
		t.Errorf("SetDatetime 2100: want ErrPCF8563Year and no writes, got %v", err)
	}
	if err := d.SetDatetime(1999, 1, 1, 5, 0, 0, 0); err != ErrPCF8563Year {
		t.Errorf("SetDatetime 1999: want ErrPCF8563Year, got %v", err)
	}
}

func TestPCF8563VLAndStop(t *testing.T) {
	d, conn := newPCF8563Full(t)
	conn.queueRead([]byte{0xD9})
	if ok, _ := d.ClockValid(); ok {
		t.Error("ClockValid: want false with VL set")
	}
	conn.queueRead([]byte{0xD9})
	_ = d.ClearVL()
	expectWrite(t, "ClearVL", conn, pcf8563RegVLSeconds, 0x59)

	conn.queueRead([]byte{0x88}) // TEST1, TESTC
	_ = d.Stop()
	expectWrite(t, "Stop", conn, pcf8563RegControlStatus1, 0x28)
	conn.queueRead([]byte{0x28})
	_ = d.Start()
	expectWrite(t, "Start", conn, pcf8563RegControlStatus1, 0x08)
}

func TestPCF8563Alarm(t *testing.T) {
	d, conn := newPCF8563Full(t)
	start := len(conn.writes)
	conn.queueRead([]byte{0x0E}) // AF, TF, AIE
	if err := d.SetAlarm(PCF8563Alarm{Minute: 45, Hour: PCF8563AlarmDisabled, Day: PCF8563AlarmDisabled, Weekday: 6}); err != nil {
		t.Fatalf("SetAlarm: %v", err)
	}
	w := pcf8563DataWrites(conn, start)
	if len(w) != 2 || !bytes.Equal(w[0], []byte{pcf8563RegMinuteAlarm, 0x45, 0x80, 0x80, 0x06}) ||
		!bytes.Equal(w[1], []byte{pcf8563RegControlStatus2, 0x06}) {
		t.Errorf("SetAlarm writes: %X", w)
	}

	conn.queueRead([]byte{0x00, 0x23, 0x31, 0x80})
	a, _ := d.GetAlarm()
	if a != (PCF8563Alarm{Minute: 0, Hour: 23, Day: 31, Weekday: PCF8563AlarmDisabled}) {
		t.Errorf("GetAlarm: got %+v", a)
	}

	start = len(conn.writes)
	conn.queueRead([]byte{0x02})
	_ = d.DisableAlarm()
	w = pcf8563DataWrites(conn, start)
	if len(w) != 2 || !bytes.Equal(w[0], []byte{pcf8563RegMinuteAlarm, 0x80, 0x80, 0x80, 0x80}) ||
		!bytes.Equal(w[1], []byte{pcf8563RegControlStatus2, 0x0C}) {
		t.Errorf("DisableAlarm writes: %X", w)
	}
}

func TestPCF8563Timer(t *testing.T) {
	d, conn := newPCF8563Full(t)
	start := len(conn.writes)
	conn.queueRead([]byte{0x00})
	if err := d.ConfigureTimer(30, PCF8563Clock1Hz, true); err != nil {
		t.Fatalf("ConfigureTimer: %v", err)
	}
	want := [][]byte{
		{pcf8563RegTimerControl, 0x02},
		{pcf8563RegTimer, 30},
		{pcf8563RegControlStatus2, 0x1C},
		{pcf8563RegTimerControl, 0x82},
	}
	w := pcf8563DataWrites(conn, start)
	if len(w) != len(want) {
		t.Fatalf("ConfigureTimer: got %X", w)
	}
	for i := range want {
		if !bytes.Equal(w[i], want[i]) {
			t.Errorf("ConfigureTimer write %d: got %X, want %X", i, w[i], want[i])
		}
	}
	if err := d.ConfigureTimer(0, PCF8563Clock1Hz, false); err != ErrPCF8563Timer {
		t.Errorf("ConfigureTimer 0: want ErrPCF8563Timer, got %v", err)
	}
	_ = d.DisableTimer()
	expectWrite(t, "DisableTimer", conn, pcf8563RegTimerControl, 0x03)

	conn.queueRead([]byte{18})
	conn.queueRead([]byte{17})
	conn.queueRead([]byte{17})
	if v, _ := d.ReadTimer(); v != 17 {
		t.Errorf("ReadTimer: got %d, want 17", v)
	}
}

func TestPCF8563ClockOutputAndCentury(t *testing.T) {
	d, conn := newPCF8563Full(t)
	cases := map[int]byte{1: 0x83, 32: 0x82, 1024: 0x81, 32768: 0x80, 0: 0x00}
	for f, v := range cases {
		_ = d.SetClockOutput(f)
		expectWrite(t, "SetClockOutput", conn, pcf8563RegClkoutControl, v)
	}
	if err := d.SetClockOutput(2048); err != ErrPCF8563Frequency {
		t.Errorf("SetClockOutput 2048: want ErrPCF8563Frequency, got %v", err)
	}
	conn.queueRead([]byte{0x12})
	_ = d.SetCentury(1)
	expectWrite(t, "SetCentury 1", conn, pcf8563RegCenturyMonths, 0x92)
	conn.queueRead([]byte{0x92})
	_ = d.SetCentury(0)
	expectWrite(t, "SetCentury 0", conn, pcf8563RegCenturyMonths, 0x12)
}

func TestPCF8563FlagsAndInterrupts(t *testing.T) {
	d, conn := newPCF8563Full(t)
	conn.queueRead([]byte{0x1F})
	if f, _ := d.AlarmFlag(); !f {
		t.Error("AlarmFlag: want true")
	}
	conn.queueRead([]byte{0x1F})
	if f, _ := d.TimerFlag(); !f {
		t.Error("TimerFlag: want true")
	}
	conn.queueRead([]byte{0x1F})
	_ = d.ClearAlarmFlag()
	expectWrite(t, "ClearAlarmFlag", conn, pcf8563RegControlStatus2, 0x17)
	conn.queueRead([]byte{0x1F})
	_ = d.ClearTimerFlag()
	expectWrite(t, "ClearTimerFlag", conn, pcf8563RegControlStatus2, 0x1B)

	conn.queueRead([]byte{0x1B})
	if f, _ := d.PollInterrupt(); f != PCF8563SourceAlarm {
		t.Errorf("PollInterrupt: got %X", f)
	}
	expectWrite(t, "PollInterrupt alarm", conn, pcf8563RegControlStatus2, 0x17)
	conn.queueRead([]byte{0x0C})
	if f, _ := d.PollInterrupt(); f != PCF8563SourceAlarm|PCF8563SourceTimer {
		t.Errorf("PollInterrupt both: got %X", f)
	}
	expectWrite(t, "PollInterrupt both", conn, pcf8563RegControlStatus2, 0x00)
	start := len(conn.writes)
	conn.queueRead([]byte{0x03})
	if f, _ := d.PollInterrupt(); f != 0 || len(pcf8563DataWrites(conn, start)) != 0 {
		t.Errorf("PollInterrupt none: got %X", f)
	}

	conn.queueRead([]byte{0x00})
	_ = d.EnableInterrupt(PCF8563SourceAlarm | PCF8563SourceTimer)
	expectWrite(t, "EnableInterrupt", conn, pcf8563RegControlStatus2, 0x0F)
	conn.queueRead([]byte{0x13})
	_ = d.DisableInterrupt(PCF8563SourceAlarm)
	expectWrite(t, "DisableInterrupt", conn, pcf8563RegControlStatus2, 0x1D)
}
