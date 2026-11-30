package rtc

import (
	"bytes"
	"errors"
	"testing"
	"time"
)

// newMAX31341Full builds a MAX31341Full over the FIFO mock for a running chip (REVID 0x1,
// Config_reg1 0x07, Config_reg2 0x0C), consuming the constructor's reads.
func newMAX31341Full(t *testing.T) (*MAX31341Full, *mockConnection) {
	t.Helper()
	conn := newMockConnection()
	conn.queueRead([]byte{0x10})
	conn.queueRead([]byte{0x07})
	conn.queueRead([]byte{0x0C})
	d, err := NewMAX31341Full(conn)
	if err != nil {
		t.Fatalf("NewMAX31341Full: %v", err)
	}
	d.sleep = func(time.Duration) {}
	conn.writes = nil
	return d, conn
}

// max31341Writes returns the register writes (a read logs its 1-byte pointer write too).
func max31341Writes(conn *mockConnection) [][]byte {
	var out [][]byte
	for _, w := range conn.writes {
		if len(w) >= 2 {
			out = append(out, w)
		}
	}
	return out
}

func max31341Expect(t *testing.T, conn *mockConnection, want ...[]byte) {
	t.Helper()
	got := max31341Writes(conn)
	if len(got) != len(want) {
		t.Fatalf("writes: got %X, want %X", got, want)
	}
	for i := range want {
		if !bytes.Equal(got[i], want[i]) {
			t.Errorf("write %d: got %X, want %X", i, got[i], want[i])
		}
	}
	conn.writes = nil
}

func TestMAX31341InitLeavesReset(t *testing.T) {
	conn := newMockConnection()
	conn.queueRead([]byte{0x10})
	conn.queueRead([]byte{0x0E})
	conn.queueRead([]byte{0x08})
	if _, err := NewMAX31341Minimal(conn); err != nil {
		t.Fatalf("NewMAX31341Minimal: %v", err)
	}
	max31341Expect(t, conn, []byte{0x00, 0x07}, []byte{0x01, 0x0C})
}

func TestMAX31341InitRunningNoWrite(t *testing.T) {
	_, conn := newMAX31341Full(t)
	max31341Expect(t, conn)
}

func TestMAX31341InitWrongRevision(t *testing.T) {
	conn := newMockConnection()
	conn.queueRead([]byte{0x20})
	if _, err := NewMAX31341Minimal(conn); err == nil {
		t.Fatal("want error for REVID 0x2")
	}
}

func TestMAX31341Datetime(t *testing.T) {
	d, conn := newMAX31341Full(t)
	conn.queueRead([]byte{0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26})
	y, mo, day, wd, h, mi, s, err := d.GetDatetime()
	if err != nil || [7]int{y, mo, day, wd, h, mi, s} != [7]int{2026, 11, 30, 1, 13, 45, 7} {
		t.Errorf("GetDatetime = %v %v", [7]int{y, mo, day, wd, h, mi, s}, err)
	}
	conn.queueRead([]byte{0, 0, 0, 1, 1, 0x82, 0x05})
	if y, mo, _, _, _, _, _, _ := d.GetDatetime(); y != 2105 || mo != 2 {
		t.Errorf("century: got %d-%d", y, mo)
	}

	var slept []time.Duration
	d.sleep = func(v time.Duration) { slept = append(slept, v) }
	conn.writes = nil
	conn.queueRead([]byte{0x0C})
	if err := d.SetDatetime(2026, 11, 30, 1, 23, 59, 58); err != nil {
		t.Fatal(err)
	}
	max31341Expect(t, conn, []byte{0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26}, []byte{0x01, 0x0E}, []byte{0x01, 0x0C})
	if len(slept) != 1 || slept[0] != 10*time.Millisecond {
		t.Errorf("Set_RTC pulse: slept %v", slept)
	}
	conn.queueRead([]byte{0x0C})
	if err := d.SetDatetime(2199, 12, 31, 7, 0, 0, 0); err != nil {
		t.Fatal(err)
	}
	if got := max31341Writes(conn)[0]; !bytes.Equal(got, []byte{0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99}) {
		t.Errorf("century write: %X", got)
	}
	conn.writes = nil
	for _, c := range [][7]int{{1999, 1, 1, 1, 0, 0, 0}, {2200, 1, 1, 1, 0, 0, 0}, {2026, 13, 1, 1, 0, 0, 0},
		{2026, 1, 1, 0, 0, 0, 0}, {2026, 1, 1, 1, 24, 0, 0}} {
		if err := d.SetDatetime(c[0], c[1], c[2], c[3], c[4], c[5], c[6]); !errors.Is(err, ErrMAX31341Argument) {
			t.Errorf("SetDatetime(%v): want ErrMAX31341Argument, got %v", c, err)
		}
	}
	max31341Expect(t, conn)
}

func TestMAX31341FlagBookkeeping(t *testing.T) {
	d, conn := newMAX31341Full(t)
	conn.queueRead([]byte{MAX31341StatusOscStop | MAX31341SourceAlarm1})
	if v, _ := d.OscillatorStopped(); !v {
		t.Error("OSF not reported")
	}
	if v, _ := d.OscillatorStopped(); v {
		t.Error("OSF not consumed")
	}
	if v, _ := d.AlarmFlag(1); !v {
		t.Error("A1F not kept")
	}
	if v, _ := d.AlarmFlag(1); v {
		t.Error("A1F not consumed")
	}
	conn.queueRead([]byte{MAX31341SourceTimer})
	if v, _ := d.AlarmFlag(2); v {
		t.Error("A2F false positive")
	}
	conn.queueRead([]byte{MAX31341SourceAlarm2})
	if s, _ := d.ClearFlags(); s != MAX31341SourceTimer|MAX31341SourceAlarm2 {
		t.Errorf("ClearFlags = 0x%02X", s)
	}
	if s, _ := d.PollInterrupt(); s != 0 {
		t.Errorf("PollInterrupt after clear = 0x%02X", s)
	}
}

func TestMAX31341OscillatorAndReset(t *testing.T) {
	d, conn := newMAX31341Full(t)
	conn.queueRead([]byte{0x07})
	conn.queueRead([]byte{0x0F})
	conn.queueRead([]byte{0x07})
	_ = d.StopOscillator()
	_ = d.StartOscillator()
	_ = d.SoftReset()
	max31341Expect(t, conn, []byte{0x00, 0x0F}, []byte{0x00, 0x07}, []byte{0x00, 0x06}, []byte{0x00, 0x07})
}

func TestMAX31341Alarms(t *testing.T) {
	d, conn := newMAX31341Full(t)
	a := NewMAX31341Alarm()
	a.Second, a.Minute, a.Hour = 30, 15, 7
	if err := d.SetAlarm(1, a); err != nil {
		t.Fatal(err)
	}
	max31341Expect(t, conn, []byte{0x0D, 0x30, 0x15, 0x07, 0x80}, []byte{0x04, 0x01})
	conn.queueRead([]byte{0x30, 0x15, 0x07, 0x80})
	if got, _ := d.GetAlarm(1); got != a {
		t.Errorf("GetAlarm(1) = %+v", got)
	}

	b := NewMAX31341Alarm()
	b.Second, b.Minute, b.Hour, b.Day = 0, 0, 12, 5
	_ = d.SetAlarm(1, b)
	max31341Expect(t, conn, []byte{0x0D, 0x00, 0x00, 0x12, 0x45}, []byte{0x04, 0x01})
	conn.queueRead([]byte{0x00, 0x00, 0x12, 0x45})
	if got, _ := d.GetAlarm(1); got != b {
		t.Errorf("GetAlarm(1) day = %+v", got)
	}

	_ = d.SetAlarm(1, NewMAX31341Alarm())
	max31341Expect(t, conn, []byte{0x0D, 0x80, 0x80, 0x80, 0x80}, []byte{0x04, 0x01})

	c := NewMAX31341Alarm()
	c.Minute, c.Hour, c.Date = 5, 6, 31
	_ = d.SetAlarm(2, c)
	max31341Expect(t, conn, []byte{0x11, 0x05, 0x06, 0x31}, []byte{0x04, 0x02})
	conn.queueRead([]byte{0x05, 0x06, 0x31})
	if got, _ := d.GetAlarm(2); got != c {
		t.Errorf("GetAlarm(2) = %+v", got)
	}
	conn.queueRead([]byte{0x03})
	_ = d.DisableAlarm(2)
	max31341Expect(t, conn, []byte{0x04, 0x01})

	bad := []struct {
		index int
		a     MAX31341Alarm
	}{
		{3, NewMAX31341Alarm()},
		{2, MAX31341Alarm{1, -1, -1, -1, -1}},
		{1, MAX31341Alarm{-1, 1, -1, -1, -1}},
		{1, MAX31341Alarm{0, 0, 0, 1, 1}},
		{1, MAX31341Alarm{60, -1, -1, -1, -1}},
		{2, MAX31341Alarm{-1, 0, 0, 8, -1}},
	}
	for _, c := range bad {
		if err := d.SetAlarm(c.index, c.a); !errors.Is(err, ErrMAX31341Argument) {
			t.Errorf("SetAlarm(%d, %+v): got %v", c.index, c.a, err)
		}
	}
	if _, err := d.GetAlarm(0); err == nil {
		t.Error("GetAlarm(0): want error")
	}
	if _, err := d.AlarmFlag(3); err == nil {
		t.Error("AlarmFlag(3): want error")
	}
	max31341Expect(t, conn)
}

func TestMAX31341SquareWaveAndExternalClock(t *testing.T) {
	d, conn := newMAX31341Full(t)
	conn.queueRead([]byte{0x07})
	_ = d.SetSquareWave(1)
	conn.queueRead([]byte{0x01})
	_ = d.SetSquareWave(8192)
	conn.queueRead([]byte{0x05})
	_ = d.SetSquareWave(0)
	max31341Expect(t, conn, []byte{0x00, 0x01}, []byte{0x00, 0x05}, []byte{0x00, 0x45})
	if err := d.SetSquareWave(2); !errors.Is(err, ErrMAX31341Argument) {
		t.Error("SetSquareWave(2): want error")
	}
	conn.queueRead([]byte{0x07})
	_ = d.SetExternalClock(50)
	conn.queueRead([]byte{0x97})
	_ = d.SetExternalClock(1)
	conn.queueRead([]byte{0x87})
	_ = d.SetExternalClock(0)
	max31341Expect(t, conn, []byte{0x58, 0x01}, []byte{0x00, 0x97}, []byte{0x58, 0x00}, []byte{0x00, 0x87},
		[]byte{0x00, 0x07}, []byte{0x58, 0x02})
	if err := d.SetExternalClock(100); !errors.Is(err, ErrMAX31341Argument) {
		t.Error("SetExternalClock(100): want error")
	}
}

func TestMAX31341Timer(t *testing.T) {
	d, conn := newMAX31341Full(t)
	_ = d.SetTimer(32, 16, true)
	max31341Expect(t, conn, []byte{0x03, 0x07}, []byte{0x15, 32}, []byte{0x03, 0x17})
	conn.queueRead([]byte{0x17})
	_ = d.PauseTimer()
	conn.queueRead([]byte{0x37})
	_ = d.ResumeTimer()
	conn.queueRead([]byte{0x17})
	_ = d.StopTimer()
	max31341Expect(t, conn, []byte{0x03, 0x37}, []byte{0x03, 0x17}, []byte{0x03, 0x07})
	conn.queueRead([]byte{0x2A})
	if v, _ := d.ReadTimer(); v != 0x2A {
		t.Errorf("ReadTimer = 0x%02X", v)
	}
	for _, c := range [][2]int{{0, 16}, {256, 16}, {10, 100}} {
		if err := d.SetTimer(c[0], c[1], false); !errors.Is(err, ErrMAX31341Argument) {
			t.Errorf("SetTimer(%v): want error", c)
		}
	}
}

func TestMAX31341AnalogPowerInputs(t *testing.T) {
	d, conn := newMAX31341Full(t)
	conn.queueRead([]byte{0x0D})
	conn.queueRead([]byte{0x0C})
	conn.queueRead([]byte{0x00})
	_ = d.SetComparator(2.0, true)
	max31341Expect(t, conn, []byte{0x56, 0x0C}, []byte{0x01, 0x2C}, []byte{0x02, 0x40})
	if err := d.SetComparator(1.5, false); !errors.Is(err, ErrMAX31341Argument) {
		t.Error("SetComparator(1.5): want error")
	}
	_ = d.SetPowerManagement(MAX31341SupplyAuto)
	_ = d.SetPowerManagement(MAX31341SupplyBackup)
	_ = d.SetPowerManagement(MAX31341SupplyVCC)
	_ = d.SetTrickleCharger(3, false)
	_ = d.SetTrickleCharger(11, true)
	_ = d.SetTrickleCharger(0, false)
	max31341Expect(t, conn, []byte{0x56, 0x01}, []byte{0x56, 0x0D}, []byte{0x56, 0x05},
		[]byte{0x57, 0x08}, []byte{0x57, 0x0F}, []byte{0x57, 0x00})
	if d.SetPowerManagement(2) == nil || d.SetTrickleCharger(4, false) == nil {
		t.Error("invalid power/trickle: want errors")
	}
	conn.queueRead([]byte{0x40})
	_ = d.SetDigitalInterruptPolarity(true)
	conn.queueRead([]byte{0x0C})
	_ = d.SetTimeout(false)
	max31341Expect(t, conn, []byte{0x02, 0x60}, []byte{0x01, 0x04})
	conn.queueRead([]byte{0x0C})
	conn.queueRead([]byte{0x07})
	_ = d.EnterDataRetention()
	conn.queueRead([]byte{0x4C})
	conn.queueRead([]byte{0x0F})
	_ = d.ExitDataRetention()
	max31341Expect(t, conn, []byte{0x01, 0x4C}, []byte{0x00, 0x0F}, []byte{0x01, 0x0C}, []byte{0x00, 0x07})
}

func TestMAX31341RAMRevisionInterrupts(t *testing.T) {
	d, conn := newMAX31341Full(t)
	_ = d.WriteRAM(60, []byte("abcd"))
	max31341Expect(t, conn, []byte{0x52, 'a', 'b', 'c', 'd'})
	conn.queueRead([]byte("abcd"))
	if b, _ := d.ReadRAM(60, 4); string(b) != "abcd" {
		t.Errorf("ReadRAM = %q", b)
	}
	if conn.writes[len(conn.writes)-1][0] != 0x52 {
		t.Errorf("ReadRAM pointer = 0x%02X", conn.writes[len(conn.writes)-1][0])
	}
	if _, err := d.ReadRAM(61, 4); err == nil {
		t.Error("ReadRAM(61, 4): want error")
	}
	if _, err := d.ReadRAM(0, 0); err == nil {
		t.Error("ReadRAM(0, 0): want error")
	}
	if err := d.WriteRAM(63, []byte{1, 2}); err == nil {
		t.Error("WriteRAM(63, 2 bytes): want error")
	}
	conn.queueRead([]byte{0x10})
	if r, _ := d.Revision(); r != 1 {
		t.Errorf("Revision = %d", r)
	}
	conn.writes = nil
	conn.queueRead([]byte{0x00})
	conn.queueRead([]byte{0x07})
	_ = d.EnableInterrupt(MAX31341SourceTimer | MAX31341SourceDigital | MAX31341SourceAnalog)
	conn.queueRead([]byte{0x34})
	_ = d.DisableInterrupt(MAX31341SourceDigital)
	max31341Expect(t, conn, []byte{0x04, 0x34}, []byte{0x00, 0x47}, []byte{0x04, 0x24})
	for _, s := range []uint8{0, 0x08} {
		if err := d.EnableInterrupt(s); err == nil {
			t.Errorf("EnableInterrupt(0x%02X): want error", s)
		}
	}
	if err := d.DisableInterrupt(0x40); err == nil {
		t.Error("DisableInterrupt(0x40): want error")
	}
}

func TestMAX31341CallbackDelivery(t *testing.T) {
	d, conn := newMAX31341Full(t)
	var got []uint8
	d.callback = func(s uint8) { got = append(got, s) }
	conn.queueRead([]byte{MAX31341SourceAlarm2})
	d.handleEdge()
	conn.queueRead([]byte{0x00})
	d.handleEdge()
	if len(got) != 1 || got[0] != MAX31341SourceAlarm2 {
		t.Errorf("callback got %v", got)
	}
}
