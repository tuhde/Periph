package rtc

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

func pcf8573ExpectWrites(t *testing.T, label string, conn *mockConnection, want ...[]byte) {
	t.Helper()
	if len(conn.writes) != len(want) {
		t.Fatalf("%s: got %d writes %X, want %d", label, len(conn.writes), conn.writes, len(want))
	}
	for i := range want {
		if !bytes.Equal(conn.writes[i], want[i]) {
			t.Errorf("%s: write %d got %X, want %X", label, i, conn.writes[i], want[i])
		}
	}
}

func TestPCF8573ConstructNoBusAccess(t *testing.T) {
	conn := newMockConnection()
	NewPCF8573Minimal(conn)
	NewPCF8573Full(conn)
	pcf8573ExpectWrites(t, "construct", conn)
	if PCF8573Address != 0x68 {
		t.Errorf("address %X", PCF8573Address)
	}
}

func TestPCF8573GetSetTime(t *testing.T) {
	conn := newMockConnection()
	d := NewPCF8573Minimal(conn)
	conn.queueRead([]byte{0xD4, 0xB0, 0xE3, 0xE9}) // unused bits set
	got, err := d.GetTime()
	if err != nil || got != (PCF8573Time{Month: 9, Day: 23, Hour: 14, Minute: 30}) {
		t.Errorf("GetTime = %+v, %v", got, err)
	}
	if err := d.SetTime(PCF8573Time{Month: 12, Day: 31, Hour: 23, Minute: 59}); err != nil {
		t.Fatal(err)
	}
	pcf8573ExpectWrites(t, "get/set", conn, []byte{0x00}, []byte{0x00, 0x23, 0x59, 0x31, 0x12}, []byte{0x20})
	for _, bad := range []PCF8573Time{
		{0, 1, 0, 0}, {13, 1, 0, 0}, {1, 0, 0, 0}, {1, 32, 0, 0}, {1, 1, 24, 0}, {1, 1, 0, 60}, {1, 1, -1, 0},
	} {
		if err := d.SetTime(bad); err != ErrPCF8573Range {
			t.Errorf("SetTime(%+v) = %v, want ErrPCF8573Range", bad, err)
		}
	}
	if len(conn.writes) != 3 {
		t.Errorf("rejected SetTime wrote: %X", conn.writes)
	}
}

func TestPCF8573Flags(t *testing.T) {
	conn := newMockConnection()
	d := NewPCF8573Full(conn)
	conn.queueRead([]byte{0x01})
	if pf, _ := d.PowerFailed(); !pf {
		t.Error("PowerFailed false")
	}
	conn.queueRead([]byte{0x1E})
	if pf, _ := d.PowerFailed(); pf {
		t.Error("PowerFailed true")
	}
	conn.queueRead([]byte{0x1E})
	if f, _ := d.ReadFlags(); f != (PCF8573Flags{NODA: true, COMP: true, SecLevel: true, MinLevel: true}) {
		t.Errorf("ReadFlags 0x1E = %+v", f)
	}
	conn.queueRead([]byte{0x05})
	if f, _ := d.ReadFlags(); f != (PCF8573Flags{NODA: true, POWF: true}) {
		t.Errorf("ReadFlags 0x05 = %+v", f)
	}
	conn.queueRead([]byte{0x02})
	if a, _ := d.AlarmFlag(); !a {
		t.Error("AlarmFlag false")
	}
	conn.queueRead([]byte{0x1D})
	if a, _ := d.AlarmFlag(); a {
		t.Error("AlarmFlag true")
	}
	for i, w := range conn.writes {
		if !bytes.Equal(w, []byte{0x10}) {
			t.Errorf("write %d = %X, want 10", i, w)
		}
	}
}

func TestPCF8573ClearPowerFailed(t *testing.T) {
	conn := newMockConnection()
	d := NewPCF8573Full(conn)
	conn.queueRead([]byte{0x07, 0x45, 0x28, 0x02})
	if err := d.ClearPowerFailed(); err != nil {
		t.Fatal(err)
	}
	pcf8573ExpectWrites(t, "clear POWF", conn, []byte{0x00}, []byte{0x00, 0x07, 0x45, 0x28, 0x02})
}

func TestPCF8573Alarm(t *testing.T) {
	conn := newMockConnection()
	d := NewPCF8573Full(conn)
	a := PCF8573Time{Month: 2, Day: 29, Hour: 6, Minute: 5}
	if err := d.SetAlarm(a); err != nil {
		t.Fatal(err)
	}
	conn.queueRead([]byte{0x06, 0x05, 0x29, 0x02})
	if got, _ := d.GetAlarm(); got != a {
		t.Errorf("GetAlarm = %+v", got)
	}
	if err := d.SetAlarm(PCF8573Time{Month: 1, Day: 1, Hour: 25}); err != ErrPCF8573Range {
		t.Errorf("SetAlarm hour 25 = %v", err)
	}
	pcf8573ExpectWrites(t, "alarm", conn, []byte{0x04, 0x06, 0x05, 0x29, 0x02}, []byte{0x04})
}

func TestPCF8573Controls(t *testing.T) {
	conn := newMockConnection()
	d := NewPCF8573Full(conn)
	_ = d.SetCompareDate(true)
	_ = d.SetCompareDate(false)
	_ = d.ClearAlarmFlag()
	_ = d.AdjustTime()
	_ = d.ResetPrescaler()
	_ = d.SetDay(29)
	if err := d.SetDay(0); err != ErrPCF8573Range {
		t.Errorf("SetDay(0) = %v", err)
	}
	if err := d.SetDay(32); err != ErrPCF8573Range {
		t.Errorf("SetDay(32) = %v", err)
	}
	pcf8573ExpectWrites(t, "controls", conn,
		[]byte{0x40}, []byte{0x50}, []byte{0x60}, []byte{0x30}, []byte{0x20}, []byte{0x02, 0x29})
}

type pcf8573FakePin struct {
	trigger connection.Trigger
	handler func()
}

func (p *pcf8573FakePin) OnEdge(trigger connection.Trigger, handler func()) func() {
	p.trigger, p.handler = trigger, handler
	return func() { p.handler = nil }
}
func (p *pcf8573FakePin) IsHigh() (bool, error) { return false, nil }
func (p *pcf8573FakePin) Close() error          { return nil }

func TestPCF8573Interrupts(t *testing.T) {
	conn := newMockConnection()
	d := NewPCF8573Full(conn)
	conn.queueRead([]byte{0x00})
	if fired, _ := d.PollInterrupt(); fired {
		t.Error("PollInterrupt fired without COMP")
	}
	conn.queueRead([]byte{0x0A})
	if fired, _ := d.PollInterrupt(); !fired {
		t.Error("PollInterrupt missed COMP")
	}
	pcf8573ExpectWrites(t, "poll", conn, []byte{0x10}, []byte{0x10}, []byte{0x60})

	pin := &pcf8573FakePin{}
	var seen []uint8
	_ = d.OnInterrupt(func(f uint8) { seen = append(seen, f) }, pin)
	if pin.trigger != connection.Rising {
		t.Errorf("trigger = %v, want Rising", pin.trigger)
	}
	conn.queueRead([]byte{0x02})
	pin.handler()
	conn.queueRead([]byte{0x00})
	pin.handler()
	if len(seen) != 1 || seen[0] != 0x02 {
		t.Errorf("callback flags = %X", seen)
	}
	_ = d.OffInterrupt()
	if pin.handler != nil {
		t.Error("OffInterrupt did not unsubscribe")
	}
}
