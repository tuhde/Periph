package display

import (
	"bytes"
	"errors"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// il0376fWF is a waveform with LUT i filled with i + 1.
func il0376fWF() []byte {
	w := make([]byte, 120)
	for i := range w {
		w[i] = byte(i/15 + 1)
	}
	return w
}

func il0376fLUT(i int) []byte { return bytes.Repeat([]byte{byte(i + 1)}, 15) }

func il0376fHas(m *connection.DisplayConnectionMock, cmd uint8, data []byte) bool {
	for _, c := range m.Commands() {
		if c.Cmd == cmd && bytes.Equal(c.Data, data) {
			return true
		}
	}
	return false
}

func newIL0376FFull(t *testing.T, mode connection.WireMode, w, h int) (*IL0376FFull, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(mode)
	d, err := NewIL0376FFull(m, il0376fWF(), w, h, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

func TestIL0376FInit(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	if _, err := NewIL0376FMinimal(m, il0376fWF(), 200, 300, 30*time.Second); err != nil {
		t.Fatal(err)
	}
	if m.Events[0].Kind != "reset" || m.Events[1].Kind != "waitBusy" || m.Events[1].BusyActiveHigh ||
		m.Events[1].Timeout != 30*time.Second {
		t.Fatalf("events = %+v", m.Events[:2])
	}
	c := m.Commands()
	if len(c) != 13 {
		t.Fatalf("%d commands", len(c))
	}
	want := []struct {
		cmd  uint8
		data []byte
	}{
		{0x00, []byte{0xDF}},
		{0x01, []byte{0x0F, 0x00, 0x08, 0x08}},
		{0x61, []byte{0xC8, 0x01, 0x2C}},
		{0x50, []byte{0x17}},
		{0x41, []byte{0x80}},
	}
	for i, w := range want {
		if c[i].Cmd != w.cmd || !bytes.Equal(c[i].Data, w.data) {
			t.Fatalf("command %d = %+v", i, c[i])
		}
	}
	for i := 0; i < 8; i++ {
		if c[5+i].Cmd != 0x20+uint8(i) || !bytes.Equal(c[5+i].Data, il0376fLUT(i)) {
			t.Fatalf("LUT %d = %+v", i, c[5+i])
		}
	}

	m2 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	if _, err := NewIL0376FMinimal(m2, il0376fWF(), 200, 200, 0); err != nil {
		t.Fatal(err)
	}
	if !il0376fHas(m2, 0x61, []byte{0xC8, 0x00, 0xC8}) {
		t.Fatal("TRES missing for a smaller panel")
	}
}

func TestIL0376FInvalidArgsAndTimeout(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, wh := range [][2]int{{201, 300}, {202, 300}, {200, 301}, {3, 10}, {0, 10}} {
		if _, err := NewIL0376FMinimal(m, il0376fWF(), wh[0], wh[1], 0); err == nil {
			t.Errorf("size %v accepted", wh)
		}
	}
	if _, err := NewIL0376FMinimal(m, make([]byte, 119), 200, 300, 0); !errors.Is(err, ErrIL0376FInvalidWaveform) {
		t.Fatalf("err = %v", err)
	}
	m.Ready = false
	if _, err := NewIL0376FMinimal(m, il0376fWF(), 16, 2, time.Second); !errors.Is(err, ErrIL0376FBusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestIL0376FFramebuffer(t *testing.T) {
	d, _ := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	if d.GetPixel(0, 0) != IL0376FWhite {
		t.Fatal("not white after init")
	}
	d.SetPixel(0, 0, IL0376FBlack)
	d.SetPixel(1, 0, IL0376FGray1)
	d.SetPixel(2, 0, IL0376FGray2)
	d.SetPixel(9, 1, IL0376FRed)
	if d.GetPixel(0, 0) != IL0376FBlack || d.GetPixel(1, 0) != IL0376FGray1 ||
		d.GetPixel(2, 0) != IL0376FGray2 || d.GetPixel(9, 1) != IL0376FBlack {
		t.Fatal("KW mapping (RED is drawn as BLACK in KW mode)")
	}
	d.SetPixel(-1, 0, IL0376FBlack)
	d.SetPixel(16, 0, IL0376FBlack)
	d.SetPixel(0, 2, IL0376FBlack)
	d.SetPixel(0, 0, IL0376FWhite)
	if d.GetPixel(0, 0) != IL0376FWhite {
		t.Fatal("white readback")
	}
	if err := d.SetMode(IL0376FModeKWR); err != nil {
		t.Fatal(err)
	}
	d.SetPixel(9, 1, IL0376FRed)
	if d.GetPixel(9, 1) != IL0376FRed {
		t.Fatal("red readback in KWR")
	}
}

func TestIL0376FShowSequence(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewIL0376FMinimal(m, il0376fWF(), 16, 2, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	d.SetPixel(0, 0, IL0376FBlack)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	tail := m.Events[n:]
	if len(tail) != 10 {
		t.Fatalf("%d events", len(tail))
	}
	if tail[0].Cmd != 0x10 || !bytes.Equal(tail[1].Data, []byte{0x3F, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF}) ||
		tail[2].Cmd != 0x13 || !bytes.Equal(tail[3].Data, []byte{0, 0, 0, 0}) ||
		tail[4].Cmd != 0x04 || tail[5].Kind != "waitBusy" || tail[5].Timeout != time.Second ||
		tail[6].Cmd != 0x12 || tail[8].Cmd != 0x02 {
		t.Fatalf("tail = %+v", tail)
	}
	m.Ready = false
	if err := d.Show(); !errors.Is(err, ErrIL0376FBusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestIL0376FShowWithRedAndDDX(t *testing.T) {
	d, m := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	if err := d.SetMode(IL0376FModeKWR); err != nil {
		t.Fatal(err)
	}
	d.SetPixel(0, 0, IL0376FRed)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(m.Events[n+1].Data, bytes.Repeat([]byte{0xFF}, 8)) ||
		!bytes.Equal(m.Events[n+3].Data, []byte{0x80, 0, 0, 0}) {
		t.Fatalf("planes = %x / %x", m.Events[n+1].Data, m.Events[n+3].Data)
	}
	d.Clear(IL0376FWhite)
	d.SetPixel(0, 0, IL0376FBlack)
	if err := d.SetInterval(7, false, 0); err != nil {
		t.Fatal(err)
	}
	n = len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(m.Events[n+1].Data, []byte{0xC0, 0, 0, 0, 0, 0, 0, 0}) {
		t.Fatalf("inverted stream = %x", m.Events[n+1].Data)
	}
}

func TestIL0376FSleepWake(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewIL0376FMinimal(m, il0376fWF(), 16, 2, 0)
	if err != nil {
		t.Fatal(err)
	}
	if err := d.Sleep(); err != nil {
		t.Fatal(err)
	}
	for _, c := range m.Commands() {
		if c.Cmd == 0x02 || c.Cmd == 0x07 {
			t.Fatalf("unexpected command %02x while not powered", c.Cmd)
		}
	}
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	resets, luts := 0, 0
	for _, e := range m.Events {
		if e.Kind == "reset" {
			resets++
		}
		if e.Kind == "command" && e.Cmd == 0x20 {
			luts++
		}
	}
	if resets != 2 || luts != 2 {
		t.Fatalf("resets=%d luts=%d", resets, luts)
	}
}

func TestIL0376FSettings(t *testing.T) {
	d, m := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	base := len(m.Commands())
	steps := []func() error{
		func() error { return d.SetMode(IL0376FModeKWR) },
		func() error { return d.SetMode(IL0376FModeKW) },
		func() error { return d.SetFlip(true, false) },
		func() error { return d.SetFlip(false, true) },
		func() error { return d.SetPower(3, 20, 4.0, -4.0) },
		func() error { return d.SetPower(0, 17, 8.0, -2.4) },
		func() error { return d.SetPower(2, 18, 2.4, -8.0) },
		func() error { return d.SetVcomDc(-1.0) },
		func() error { return d.SetVcomDc(-9.0) },
		func() error { return d.SetFrameRate(50) },
		func() error { return d.SetFrameRate(137) },
		func() error { return d.SetFrameRate(3) },
		func() error { return d.SetSoftStart(0x17, 0x17, 0x17) },
		func() error { return d.SetInterval(7, false, 1) },
		func() error { return d.SetInterval(2, true, 1) },
		func() error { return d.SetTemperatureSensor(false) },
		func() error { return d.SendCommand(0xAB, []byte{1}) },
	}
	for i, s := range steps {
		if err := s(); err != nil {
			t.Fatalf("step %d: %v", i, err)
		}
	}
	want := []struct {
		cmd  uint8
		data []byte
	}{
		{0x00, []byte{0xCF}}, {0x00, []byte{0xDF}}, {0x00, []byte{0xDB}}, {0x00, []byte{0xD7}},
		{0x01, []byte{0x0F, 0x00, 0x08, 0x08}},
		{0x01, []byte{0x03, 0x03, 0x1C, 0x00}},
		{0x01, []byte{0x0B, 0x02, 0x00, 0x1C}},
		{0x82, []byte{0x0A}}, {0x82, []byte{0x3F}},
		{0x30, []byte{0x2A}}, {0x30, []byte{0x39}}, {0x30, []byte{0x0E}},
		{0x06, []byte{0x17, 0x17, 0x17}},
		{0x50, []byte{0x17}}, {0x50, []byte{0x32}},
		{0x41, []byte{0x00}},
		{0xAB, []byte{0x01}},
	}
	c := m.Commands()[base:]
	if len(c) != len(want) {
		t.Fatalf("%d commands, want %d", len(c), len(want))
	}
	for i, w := range want {
		if c[i].Cmd != w.cmd || !bytes.Equal(c[i].Data, w.data) {
			t.Errorf("command %d = %02x %x, want %02x %x", i, c[i].Cmd, c[i].Data, w.cmd, w.data)
		}
	}
}

func TestIL0376FSetWaveformAndWakeKeepSettings(t *testing.T) {
	d, m := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	next := make([]byte, 120)
	for i := range next {
		next[i] = byte(0x40 + i/15)
	}
	base := len(m.Commands())
	if err := d.SetWaveform(next); err != nil {
		t.Fatal(err)
	}
	c := m.Commands()
	if c[base].Cmd != 0x20 || !bytes.Equal(c[base].Data, bytes.Repeat([]byte{0x40}, 15)) ||
		c[base+7].Cmd != 0x27 || !bytes.Equal(c[base+7].Data, bytes.Repeat([]byte{0x47}, 15)) {
		t.Fatal("LUTs not rewritten")
	}
	if err := d.SetWaveform(next[:10]); !errors.Is(err, ErrIL0376FInvalidWaveform) {
		t.Fatalf("err = %v", err)
	}
	_ = d.SetInterval(2, true, 1)
	_ = d.SetTemperatureSensor(false)
	n := len(m.Commands())
	if err := d.Wake(); err != nil {
		t.Fatal(err)
	}
	after := m.Commands()[n:]
	var gotLUT, gotTSE, gotCDI bool
	for _, e := range after {
		switch {
		case e.Cmd == 0x20 && bytes.Equal(e.Data, bytes.Repeat([]byte{0x40}, 15)):
			gotLUT = true
		case e.Cmd == 0x41 && bytes.Equal(e.Data, []byte{0x00}):
			gotTSE = true
		case e.Cmd == 0x50 && bytes.Equal(e.Data, []byte{0x32}):
			gotCDI = true
		}
	}
	if !gotLUT || !gotTSE || !gotCDI {
		t.Fatalf("wake lost settings: lut=%v tse=%v cdi=%v", gotLUT, gotTSE, gotCDI)
	}
}

func TestIL0376FDrawing(t *testing.T) {
	d, _ := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	_ = d.SetMode(IL0376FModeKWR)
	d.DrawLine(0, 0, 1, 1, IL0376FBlack)
	if d.GetPixel(0, 0) != IL0376FBlack || d.GetPixel(1, 1) != IL0376FBlack {
		t.Fatal("line")
	}
	d.DrawRect(4, 0, 4, 2, IL0376FRed, true)
	if d.GetPixel(4, 0) != IL0376FRed || d.GetPixel(7, 1) != IL0376FRed {
		t.Fatal("filled rect")
	}
	d.Clear(IL0376FWhite)
	d.DrawRect(0, 0, 4, 2, IL0376FBlack, false)
	if d.GetPixel(3, 1) != IL0376FBlack || d.GetPixel(4, 0) != IL0376FWhite {
		t.Fatal("outline")
	}
	d.Clear(IL0376FWhite)
	d.Blit(8, 0, []byte{0xA0}, 4, 1, IL0376FBlack)
	if d.GetPixel(8, 0) != IL0376FBlack || d.GetPixel(9, 0) != IL0376FWhite ||
		d.GetPixel(10, 0) != IL0376FBlack || d.GetPixel(11, 0) != IL0376FWhite {
		t.Fatal("blit")
	}
	d.Clear(IL0376FGray2)
	if d.GetPixel(5, 1) != IL0376FGray2 {
		t.Fatal("gray2 clear")
	}
	d.Clear(IL0376FRed)
	if d.GetPixel(5, 1) != IL0376FRed {
		t.Fatal("red clear")
	}
}

func TestIL0376FWaitBusy(t *testing.T) {
	d, m := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	ok, err := d.WaitBusy(10 * time.Millisecond)
	e := m.Events[len(m.Events)-1]
	if err != nil || !ok || e.Kind != "waitBusy" || e.BusyActiveHigh || e.Timeout != 10*time.Millisecond {
		t.Fatalf("ok=%v err=%v e=%+v", ok, err, e)
	}
}

func TestIL0376FReads(t *testing.T) {
	d, m := newIL0376FFull(t, connection.WireModeHalfDuplexPin, 16, 2)
	m.QueueRead(0x05)
	if v, err := d.ReadStatus(); err != nil || v != 5 {
		t.Fatalf("status %v %v", v, err)
	}
	m.QueueRead(0xE7, 0x00)
	if v, err := d.ReadTemperature(); err != nil || v != -25 {
		t.Fatalf("temperature %v %v", v, err)
	}
	c := m.Commands()
	if c[len(c)-3].Cmd != 0x04 || c[len(c)-2].Cmd != 0x40 || c[len(c)-1].Cmd != 0x02 {
		t.Fatal("does not power on around the read")
	}
	m.QueueRead(0x19, 0x00)
	if v, _ := d.ReadTemperature(); v != 25 {
		t.Fatalf("temperature %v", v)
	}
	_ = d.SetTemperatureSensor(false)
	m.QueueRead(0x1B, 0x00)
	if v, _ := d.ReadTemperature(); v != 0x0B {
		t.Fatalf("internal temperature %v", v)
	}
	m.QueueRead(0x2A)
	if v, err := d.ReadRevision(); err != nil || v != 0x2A {
		t.Fatalf("revision %v %v", v, err)
	}
	m.QueueRead(0x14)
	if v, err := d.ReadVcom(); err != nil || v < -2.0000001 || v > -1.9999999 {
		t.Fatalf("vcom %v %v", v, err)
	}
	m.QueueRead(0x00)
	if v, err := d.ReadLowPower(); err != nil || !v {
		t.Fatalf("low power %v %v", v, err)
	}
	m.QueueRead(0x01)
	if v, _ := d.ReadLowPower(); v {
		t.Fatal("low power should be false")
	}

	s, _ := newIL0376FFull(t, connection.WireModeSimplex, 16, 2)
	if _, err := s.ReadStatus(); !errors.Is(err, connection.ErrReadUnavailable) {
		t.Fatalf("simplex err = %v", err)
	}
}
