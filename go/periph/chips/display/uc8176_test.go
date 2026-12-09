package display

import (
	"bytes"
	"errors"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

func uc8176Commands(m *connection.DisplayConnectionMock) []connection.DisplayEvent {
	return m.Commands()
}

func uc8176Has(m *connection.DisplayConnectionMock, cmd uint8, data []byte) bool {
	for _, c := range m.Commands() {
		if c.Cmd == cmd && bytes.Equal(c.Data, data) {
			return true
		}
	}
	return false
}

func newUC8176Full(t *testing.T, mode connection.WireMode, w, h int) (*UC8176Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(mode)
	d, err := NewUC8176Full(m, w, h, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

func TestUC8176Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	if _, err := NewUC8176Minimal(m, 400, 300, 30*time.Second); err != nil {
		t.Fatal(err)
	}
	if m.Events[0].Kind != "reset" || m.Events[1].Kind != "waitBusy" || m.Events[1].BusyActiveHigh ||
		m.Events[1].Timeout != 30*time.Second {
		t.Fatalf("events = %+v", m.Events[:2])
	}
	c := m.Commands()
	if len(c) != 3 || c[0].Cmd != 0x00 || !bytes.Equal(c[0].Data, []byte{0x1F}) ||
		c[1].Cmd != 0x61 || !bytes.Equal(c[1].Data, []byte{0x01, 0x90, 0x01, 0x2C}) ||
		c[2].Cmd != 0x50 || !bytes.Equal(c[2].Data, []byte{0x97}) {
		t.Fatalf("commands = %+v", c)
	}

	m2 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	if _, err := NewUC8176Minimal(m2, 200, 100, 0); err != nil {
		t.Fatal(err)
	}
	if !uc8176Has(m2, 0x61, []byte{0x00, 0xC8, 0x00, 0x64}) {
		t.Fatal("TRES missing for a smaller panel")
	}
}

func TestUC8176InvalidArgsAndTimeout(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, wh := range [][2]int{{401, 300}, {408, 300}, {400, 301}, {4, 10}} {
		if _, err := NewUC8176Minimal(m, wh[0], wh[1], 0); err == nil {
			t.Errorf("size %v accepted", wh)
		}
	}
	m.Ready = false
	if _, err := NewUC8176Minimal(m, 16, 2, time.Second); !errors.Is(err, ErrUC8176BusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestUC8176Framebuffer(t *testing.T) {
	d, _ := newUC8176Full(t, connection.WireModeSimplex, 16, 2)
	if d.GetPixel(0, 0) != UC8176White {
		t.Fatal("not white after init")
	}
	d.SetPixel(0, 0, UC8176Black)
	d.SetPixel(9, 1, UC8176Red)
	if d.GetPixel(0, 0) != UC8176Black || d.GetPixel(9, 1) != UC8176Black {
		t.Fatal("RED must be drawn as BLACK in KW mode")
	}
	d.SetPixel(-1, 0, UC8176Black)
	d.SetPixel(16, 0, UC8176Black)
	d.SetPixel(0, 2, UC8176Black)
	d.SetPixel(0, 0, UC8176White)
	if d.GetPixel(0, 0) != UC8176White {
		t.Fatal("white overwrite")
	}
	_ = d.SetMode(UC8176ModeKWR)
	d.SetPixel(9, 1, UC8176Red)
	if d.GetPixel(9, 1) != UC8176Red {
		t.Fatal("red in KWR")
	}
	if d.bw[3] != 0xBF || d.red[3] != 0x40 {
		t.Fatalf("plane bytes bw3=%#x red3=%#x", d.bw[3], d.red[3])
	}
}

func TestUC8176ShowSequenceKW(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, _ := NewUC8176Minimal(m, 16, 2, time.Second)
	d.SetPixel(0, 0, UC8176Black)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	tail := m.Events[n:]
	kinds := ""
	for _, e := range tail {
		kinds += e.Kind[:1]
	}
	if kinds != "cdcdcwcwcw" {
		t.Fatalf("event kinds = %q", kinds)
	}
	if tail[0].Cmd != 0x10 || !bytes.Equal(tail[1].Data, []byte{0x80, 0, 0, 0}) ||
		tail[2].Cmd != 0x13 || !bytes.Equal(tail[3].Data, []byte{0x7F, 0xFF, 0xFF, 0xFF}) {
		t.Fatalf("planes = %+v", tail[:4])
	}
	if tail[4].Cmd != 0x04 || tail[6].Cmd != 0x12 || tail[8].Cmd != 0x02 {
		t.Fatal("power cycle order")
	}
	m.Ready = false
	if err := d.Show(); !errors.Is(err, ErrUC8176BusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestUC8176ShowSequenceKWR(t *testing.T) {
	d, m := newUC8176Full(t, connection.WireModeSimplex, 16, 2)
	_ = d.SetMode(UC8176ModeKWR)
	d.SetPixel(0, 0, UC8176Red)
	n := len(m.Events)
	_ = d.Show()
	tail := m.Events[n:]
	if !bytes.Equal(tail[1].Data, []byte{0x7F, 0xFF, 0xFF, 0xFF}) || !bytes.Equal(tail[3].Data, []byte{0x80, 0, 0, 0}) {
		t.Fatalf("planes = %+v", tail[:4])
	}
}

func TestUC8176SleepWake(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, _ := NewUC8176Minimal(m, 16, 2, 0)
	if err := d.Sleep(); err != nil {
		t.Fatal(err)
	}
	if !uc8176Has(m, 0x07, []byte{0xA5}) {
		t.Fatal("DSLP missing")
	}
	for _, c := range m.Commands() {
		if c.Cmd == 0x02 {
			t.Fatal("POF sent while not powered")
		}
	}
	_ = d.Show()
	resets := 0
	for _, e := range m.Events {
		if e.Kind == "reset" {
			resets++
		}
	}
	if resets != 2 {
		t.Fatalf("resets = %d", resets)
	}
}

func TestUC8176Settings(t *testing.T) {
	d, m := newUC8176Full(t, connection.WireModeSimplex, 16, 2)
	base := len(m.Commands())
	_ = d.SetMode(UC8176ModeKWR)
	_ = d.SetMode(UC8176ModeKW)
	_ = d.SetFlip(true, false)
	_ = d.SetPower(10, 10, 3, 16)
	_ = d.SetPower(2.4, 15, 5, 13)
	_ = d.SetVcomDc(-1.0)
	_ = d.SetFrameRate(50)
	_ = d.SetFrameRate(200)
	_ = d.SetFrameRate(30)
	_ = d.SetSoftStart(0x17, 0x17, 0x17)
	_ = d.SetInterval(7, 2, 1)
	_ = d.SetTemperatureSensor(true, -3)
	want := [][]byte{
		{0x0F}, {0xD7}, {0x1F}, {0x97}, {0x1B}, {0x03, 0x00, 0x26, 0x26, 0x03}, {0x03, 0x03, 0x00, 0x2B, 0x0D}, {0x12},
		{0x3C}, {0x39}, {0x09}, {0x17, 0x17, 0x17}, {0x97}, {0x8D},
	}
	wantCmd := []uint8{0x00, 0x50, 0x00, 0x50, 0x00, 0x01, 0x01, 0x82, 0x30, 0x30, 0x30, 0x06, 0x50, 0x41}
	c := m.Commands()[base:]
	for i := range want {
		if c[i].Cmd != wantCmd[i] || !bytes.Equal(c[i].Data, want[i]) {
			t.Errorf("command %d = %#x % x, want %#x % x", i, c[i].Cmd, c[i].Data, wantCmd[i], want[i])
		}
	}
	tab := make([]byte, 42)
	if err := d.WriteLUT(2, tab); err != nil {
		t.Fatal(err)
	}
	c = m.Commands()
	last := c[len(c)-2:]
	if last[0].Cmd != 0x22 || len(last[0].Data) != 42 || last[1].Cmd != 0x00 ||
		!bytes.Equal(last[1].Data, []byte{0x3B}) {
		t.Fatalf("LUT sequence = %+v", last)
	}
	if err := d.WriteLUT(5, tab); !errors.Is(err, ErrUC8176InvalidTable) {
		t.Fatal("table 5 accepted")
	}
	_ = d.SendCommand(0xAB, []byte{1})
	if !uc8176Has(m, 0xAB, []byte{1}) {
		t.Fatal("raw command")
	}
}

func TestUC8176Drawing(t *testing.T) {
	d, _ := newUC8176Full(t, connection.WireModeSimplex, 16, 2)
	_ = d.SetMode(UC8176ModeKWR)
	d.DrawLine(0, 0, 1, 1, UC8176Black)
	if d.GetPixel(0, 0) != UC8176Black || d.GetPixel(1, 1) != UC8176Black {
		t.Fatal("line")
	}
	d.DrawRect(4, 0, 4, 2, UC8176Red, true)
	if d.GetPixel(4, 0) != UC8176Red || d.GetPixel(7, 1) != UC8176Red {
		t.Fatal("filled rect")
	}
	d.Clear(UC8176White)
	d.DrawRect(0, 0, 4, 2, UC8176Black, false)
	if d.GetPixel(3, 1) != UC8176Black || d.GetPixel(4, 0) != UC8176White {
		t.Fatal("outline rect")
	}
	d.Clear(UC8176White)
	d.Blit(8, 0, []byte{0xA0}, 4, 1, UC8176Black)
	if d.GetPixel(8, 0) != UC8176Black || d.GetPixel(9, 0) != UC8176White ||
		d.GetPixel(10, 0) != UC8176Black || d.GetPixel(11, 0) != UC8176White {
		t.Fatal("blit")
	}
	d.Clear(UC8176Red)
	if d.GetPixel(5, 1) != UC8176Red {
		t.Fatal("clear red")
	}
}

func TestUC8176ShowRegion(t *testing.T) {
	d, m := newUC8176Full(t, connection.WireModeSimplex, 32, 4)
	n := len(m.Events)
	if err := d.ShowRegion(9, 1, 6, 2); err != nil {
		t.Fatal(err)
	}
	tail := m.Events[n:]
	if tail[0].Cmd != 0x91 || tail[1].Cmd != 0x90 ||
		!bytes.Equal(tail[1].Data, []byte{0, 8, 0, 15, 0, 1, 0, 2, 0}) {
		t.Fatalf("PTIN/PTL = %+v", tail[:2])
	}
	if tail[2].Cmd != 0x10 || !bytes.Equal(tail[3].Data, []byte{0x00}) || tail[4].Kind != "data" {
		t.Fatal("window rows")
	}
	if last := tail[len(tail)-1]; last.Cmd != 0x92 {
		t.Fatal("PTOUT missing")
	}
	if err := d.ShowRegion(0, 0, 0, 1); !errors.Is(err, ErrUC8176InvalidWindow) {
		t.Fatal("empty window")
	}
	if err := d.ShowRegion(40, 0, 4, 4); !errors.Is(err, ErrUC8176InvalidWindow) {
		t.Fatal("off-panel window")
	}
}

func TestUC8176WaitBusy(t *testing.T) {
	d, m := newUC8176Full(t, connection.WireModeSimplex, 16, 2)
	ok, _ := d.WaitBusy(10 * time.Millisecond)
	e := m.Events[len(m.Events)-1]
	if !ok || e.Kind != "waitBusy" || e.BusyActiveHigh || e.Timeout != 10*time.Millisecond {
		t.Fatalf("WaitBusy event = %+v", e)
	}
}

func TestUC8176Reads(t *testing.T) {
	d, m := newUC8176Full(t, connection.WireModeHalfDuplexPin, 16, 2)
	m.QueueRead(0x05)
	if v, _ := d.ReadStatus(); v != 5 {
		t.Fatalf("status = %d", v)
	}
	m.QueueRead(0xE7, 0x00)
	if v, _ := d.ReadTemperature(); v != -25 {
		t.Fatalf("temperature = %d", v)
	}
	m.QueueRead(0x2A)
	if v, _ := d.ReadRevision(); v != 0x2A {
		t.Fatalf("rev = %#x", v)
	}
	m.QueueRead(0x0A)
	if v, _ := d.ReadVcom(); v > -0.59 || v < -0.61 {
		t.Fatalf("vcom = %v", v)
	}
	m.QueueRead(0x00)
	if v, _ := d.ReadLowPower(); !v {
		t.Fatal("low power")
	}
	m.QueueRead(0xFF, 0x11, 0x22)
	if v, _ := d.ReadOTP(2); !bytes.Equal(v, []byte{0x11, 0x22}) {
		t.Fatalf("otp = % x", v)
	}

	ds, _ := newUC8176Full(t, connection.WireModeSimplex, 16, 2)
	if _, err := ds.ReadStatus(); !errors.Is(err, connection.ErrReadUnavailable) {
		t.Fatalf("simplex read err = %v", err)
	}
}
