package display

import (
	"bytes"
	"testing"
)

// bu9796Mock logs writes and returns queued bytes from Read.
type bu9796Mock struct {
	mockConnection
	reads [][]byte
}

func (m *bu9796Mock) Read(n int) ([]byte, error) {
	if len(m.reads) > 0 {
		r := m.reads[0]
		m.reads = m.reads[1:]
		return r, nil
	}
	return make([]byte, n), nil
}

func bu9796Last(m *bu9796Mock) []byte { return m.writes[len(m.writes)-1] }

func bu9796Expect(t *testing.T, label string, got, want []byte) {
	t.Helper()
	if !bytes.Equal(got, want) {
		t.Errorf("%s: got %X, want %X", label, got, want)
	}
}

func bu9796Zeros(head []byte, n int) []byte { return append(head, make([]byte, n)...) }

func newBU9796Mock() *bu9796Mock {
	bu9796WaitScale = 0
	return &bu9796Mock{}
}

func TestBU9796InitSequence(t *testing.T) {
	m := newBU9796Mock()
	d := NewBU9796Minimal(m)
	if len(m.writes) != 0 {
		t.Fatal("constructor accessed the bus")
	}
	if err := d.Init(); err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 2 {
		t.Fatalf("init writes %d", len(m.writes))
	}
	bu9796Expect(t, "init", m.writes[0], bu9796Zeros([]byte{0xF2, 0xE2, 0xC0, 0xFC, 0x00}, 15))
	bu9796Expect(t, "display on", m.writes[1], []byte{0xF5})
	if BU9796Address != 0x3E || BU9796Segments != 15 || BU9796Commons != 8 {
		t.Error("constants")
	}
}

func TestBU9796SegmentsAndRaw(t *testing.T) {
	m := newBU9796Mock()
	d := NewBU9796Minimal(m)
	_ = d.Init()
	_ = d.SetSegment(3, 5, true)
	bu9796Expect(t, "seg on", bu9796Last(m), []byte{0x03, 0x20})
	_ = d.SetSegment(3, 0, true)
	bu9796Expect(t, "accumulate", bu9796Last(m), []byte{0x03, 0x21})
	_ = d.SetSegment(3, 5, false)
	bu9796Expect(t, "seg off", bu9796Last(m), []byte{0x03, 0x01})
	_ = d.SetSegment(14, 7, true)
	bu9796Expect(t, "last seg", bu9796Last(m), []byte{0x0E, 0x80})
	if d.SetSegment(15, 0, true) != ErrBU9796Argument || d.SetSegment(0, 8, true) != ErrBU9796Argument {
		t.Error("segment range")
	}
	_ = d.Update()
	want := bu9796Zeros([]byte{0x00}, 15)
	want[4], want[15] = 0x01, 0x80
	bu9796Expect(t, "update", bu9796Last(m), want)
	_ = d.WriteRaw(13, []byte{0xAA, 0x55})
	bu9796Expect(t, "write raw", bu9796Last(m), []byte{0x0D, 0xAA, 0x55})
	_ = d.Update()
	bu9796Expect(t, "raw shadow", bu9796Last(m)[14:16], []byte{0xAA, 0x55})
	if d.WriteRaw(14, []byte{1, 2}) != ErrBU9796Argument || d.WriteRaw(15, nil) != ErrBU9796Argument {
		t.Error("write raw range")
	}
	_ = d.Clear()
	bu9796Expect(t, "clear", bu9796Last(m), bu9796Zeros([]byte{0x00}, 15))
	_ = d.Update()
	bu9796Expect(t, "clear shadow", bu9796Last(m), bu9796Zeros([]byte{0x00}, 15))
}

func TestBU9796DisplayInversionContrast(t *testing.T) {
	m := newBU9796Mock()
	d := NewBU9796Full(m)
	_ = d.Init()
	steps := []struct {
		f    func() error
		want byte
	}{
		{d.DisplayOff, 0xF4},
		{d.DisplayOn, 0xF5},
		{func() error { return d.SetInversion(true) }, 0xF1},
		{d.DisplayOff, 0xF0},
		{func() error { return d.SetInversion(false) }, 0xF4},
		{func() error { return d.SetContrast(0) }, 0xC0},
		{func() error { return d.SetContrast(31) }, 0xDF},
		{func() error { return d.SetDuty(false) }, 0xFD},
		{func() error { return d.SetDuty(true) }, 0xFC},
		{func() error { return d.AllPixels(BU9796PixelsOn) }, 0xFA},
		{func() error { return d.AllPixels(BU9796PixelsOff) }, 0xF9},
		{func() error { return d.AllPixels(BU9796PixelsNormal) }, 0xF8},
	}
	for i, s := range steps {
		if err := s.f(); err != nil {
			t.Fatal(err)
		}
		if got := bu9796Last(m); len(got) != 1 || got[0] != s.want {
			t.Errorf("step %d: got %X, want %02X", i, got, s.want)
		}
	}
	if d.SetContrast(32) != ErrBU9796Argument || d.AllPixels(3) != ErrBU9796Argument {
		t.Error("range checks")
	}
}

func TestBU9796FrameRates(t *testing.T) {
	m := newBU9796Mock()
	d := NewBU9796Full(m)
	_ = d.Init()
	rates := []struct {
		hz   int
		want []byte
	}{
		{80, []byte{0xE2, 0xFC}}, {71, []byte{0xE6, 0xFC}}, {64, []byte{0xEA, 0xFC}}, {50, []byte{0xEE, 0xFC}},
		{233, []byte{0xE2, 0xFE}}, {197, []byte{0xE6, 0xFE}}, {160, []byte{0xEA, 0xFE}}, {122, []byte{0xEE, 0xFE}},
	}
	for _, r := range rates {
		_ = d.SetFrameRate(r.hz)
		bu9796Expect(t, "rate", bu9796Last(m), r.want)
	}
	_ = d.SetDuty(false)
	bu9796Expect(t, "duty keeps frsel", bu9796Last(m), []byte{0xFF})
	if d.SetFrameRate(100) != ErrBU9796Argument {
		t.Error("invalid rate accepted")
	}
}

func TestBU9796ReadRegisterPixelReset(t *testing.T) {
	m := newBU9796Mock()
	d := NewBU9796Full(m)
	_ = d.Init()
	m.reads = [][]byte{{0x4A}, {0x24}}
	if v, err := d.ReadRegister(1); err != nil || v != 0x4A {
		t.Errorf("REG1 = %X, %v", v, err)
	}
	bu9796Expect(t, "reg1 select", bu9796Last(m), []byte{0x8F})
	if v, err := d.ReadRegister(2); err != nil || v != 0x24 {
		t.Errorf("REG2 = %X, %v", v, err)
	}
	bu9796Expect(t, "reg2 select", bu9796Last(m), []byte{0x90})
	if _, err := d.ReadRegister(3); err != ErrBU9796Argument {
		t.Error("invalid register accepted")
	}

	_ = d.SetSegment(7, 2, true)
	n := len(m.writes)
	if on, _ := d.GetPixel(7, 2); !on {
		t.Error("pixel not set")
	}
	if on, _ := d.GetPixel(7, 3); on {
		t.Error("pixel set")
	}
	if len(m.writes) != n {
		t.Error("GetPixel accessed the bus")
	}
	if _, err := d.GetPixel(15, 0); err != ErrBU9796Argument {
		t.Error("pixel range")
	}

	_ = d.SetInversion(true)
	_ = d.SetFrameRate(122)
	_ = d.SetDuty(false)
	_ = d.SoftwareReset()
	bu9796Expect(t, "reset", bu9796Last(m), []byte{0xF2})
	_ = d.DisplayOn()
	bu9796Expect(t, "reset frame inversion", bu9796Last(m), []byte{0xF5})
	_ = d.SetDuty(false)
	bu9796Expect(t, "reset frsel", bu9796Last(m), []byte{0xFD})
	if on, _ := d.GetPixel(7, 2); !on {
		t.Error("reset cleared the shadow")
	}
}
