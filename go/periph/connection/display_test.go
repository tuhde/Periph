package connection

import (
	"bytes"
	"errors"
	"fmt"
	"testing"
	"time"
)

type dispLog struct{ events []string }

type dispPin struct {
	name string
	log  *dispLog
}

func (p *dispPin) Set(high bool) error {
	s := p.name + "=0"
	if high {
		s = p.name + "=1"
	}
	p.log.events = append(p.log.events, s)
	return nil
}

type fakeDisplaySPI struct {
	writes [][]byte
	reads  []byte
}

func (f *fakeDisplaySPI) Write(d []byte) error {
	f.writes = append(f.writes, append([]byte(nil), d...))
	return nil
}

func (f *fakeDisplaySPI) Read(n int) ([]byte, error) {
	out := make([]byte, n)
	for i := range out {
		if len(f.reads) > 0 {
			out[i], f.reads = f.reads[0], f.reads[1:]
		}
	}
	return out, nil
}

type levelPin struct{ high bool }

func (p *levelPin) OnEdge(Trigger, func()) func() { return func() {} }
func (p *levelPin) IsHigh() (bool, error)         { return p.high, nil }

func newTestConn(t *testing.T, mode WireMode, busy InputPin) (*DisplayConnection, *fakeDisplaySPI, *dispLog) {
	t.Helper()
	log := &dispLog{}
	spi := &fakeDisplaySPI{}
	c, err := newDisplayConnection(spi, &dispPin{"dc", log}, &dispPin{"res", log}, busy, mode, nil)
	if err != nil {
		t.Fatal(err)
	}
	c.SetResetTiming(time.Microsecond, time.Millisecond)
	return c, spi, log
}

func TestDisplayCommandFraming(t *testing.T) {
	c, spi, log := newTestConn(t, WireModeSimplex, nil)
	log.events = nil
	if err := c.SendCommand(0x10, []byte{1, 2, 3}); err != nil {
		t.Fatal(err)
	}
	if len(spi.writes) != 2 || spi.writes[0][0] != 0x10 || !bytes.Equal(spi.writes[1], []byte{1, 2, 3}) {
		t.Fatalf("writes = %v", spi.writes)
	}
	if got := log.events; len(got) != 2 || got[0] != "dc=0" || got[1] != "dc=1" {
		t.Fatalf("dc sequence = %v", got)
	}
	_ = c.SendCommand(0x04, nil)
	if len(spi.writes) != 3 {
		t.Fatalf("command without data should be one transfer, got %d", len(spi.writes))
	}
	if _, err := c.ReadData(1); !errors.Is(err, ErrReadUnavailable) {
		t.Fatalf("simplex read err = %v", err)
	}
}

func TestDisplayReset(t *testing.T) {
	c, _, log := newTestConn(t, WireModeSimplex, nil)
	log.events = nil
	if err := c.Reset(); err != nil {
		t.Fatal(err)
	}
	if len(log.events) != 2 || log.events[0] != "res=0" || log.events[1] != "res=1" {
		t.Fatalf("reset sequence = %v", log.events)
	}
}

func TestDisplayWaitBusy(t *testing.T) {
	busy := &levelPin{high: true}
	c, _, _ := newTestConn(t, WireModeSimplex, busy)
	if ok, _ := c.WaitBusy(false, 20*time.Millisecond); !ok {
		t.Fatal("active-low with high level must be ready")
	}
	if ok, _ := c.WaitBusy(true, 20*time.Millisecond); ok {
		t.Fatal("active-high stuck high must time out")
	}
	go func() {
		time.Sleep(10 * time.Millisecond)
		busy.high = false
	}()
	if ok, _ := c.WaitBusy(true, time.Second); !ok {
		t.Fatal("active-high released in time must be ready")
	}
	cNo, _, _ := newTestConn(t, WireModeSimplex, nil)
	if ok, _ := cNo.WaitBusy(true, time.Millisecond); !ok {
		t.Fatal("no BUSY pin is always ready")
	}
	if lvl, _ := cNo.BusyLevel(); lvl {
		t.Fatal("no BUSY pin reads low")
	}
}

func TestDisplayReadAndGate(t *testing.T) {
	c, spi, _ := newTestConn(t, WireModeHalfDuplexPin, nil)
	spi.reads = []byte{0xA1, 0xB2}
	got, err := c.ReadData(2)
	if err != nil || !bytes.Equal(got, []byte{0xA1, 0xB2}) {
		t.Fatalf("read = %v, %v", got, err)
	}
	c.Disable()
	_ = c.SendCommand(1, []byte{2})
	if len(spi.writes) != 0 {
		t.Fatal("disabled connection must not transfer")
	}
}

func TestDisplayHalfDuplexHWRejected(t *testing.T) {
	_, err := newDisplayConnection(&fakeDisplaySPI{}, &dispPin{"dc", &dispLog{}}, nil, nil, WireModeHalfDuplexHW, nil)
	if !errors.Is(err, ErrHalfDuplexHWUnsupported) {
		t.Fatalf("err = %v", err)
	}
}

func TestSoftSPIBitOrderAndRead(t *testing.T) {
	var clk []int
	var mosiLevel bool
	sck := &funcPin{set: func(h bool) {
		if h {
			v := 0
			if mosiLevel {
				v = 1
			}
			clk = append(clk, v)
		}
	}}
	mosi := &funcPin{set: func(h bool) { mosiLevel = h }}
	s, err := NewSoftSPI(sck, mosi, nil)
	if err != nil {
		t.Fatal(err)
	}
	_ = s.Write([]byte{0xA5})
	want := []int{1, 0, 1, 0, 0, 1, 0, 1}
	for i, v := range want {
		if clk[i] != v {
			t.Fatalf("bit %d = %d want %d", i, clk[i], v)
		}
	}
	if _, err := s.Read(1, 0); !errors.Is(err, ErrNoMISO) {
		t.Fatalf("read without MISO err = %v", err)
	}

	bits := []bool{false, false, true, true, true, true, false, false} // 0x3C
	k := 0
	miso := &seqPin{next: func() bool { b := bits[k%8]; k++; return b }}
	s2, _ := NewSoftSPI(&funcPin{set: func(bool) {}}, &funcPin{set: func(bool) {}}, miso)
	got, err := s2.Read(1, 0)
	if err != nil || got[0] != 0x3C {
		t.Fatalf("read = %v, %v", got, err)
	}
}

type funcPin struct{ set func(bool) }

func (p *funcPin) Set(h bool) error { p.set(h); return nil }

type seqPin struct{ next func() bool }

func (p *seqPin) OnEdge(Trigger, func()) func() { return func() {} }
func (p *seqPin) IsHigh() (bool, error)         { return p.next(), nil }

func TestDisplayMock(t *testing.T) {
	m := NewDisplayConnectionMock(WireModeHalfDuplexPin)
	m.QueueRead(7, 8)
	_ = m.Reset()
	_ = m.SendCommand(0x12, []byte{1})
	_, _ = m.WaitBusy(false, time.Second)
	if len(m.Commands()) != 1 || m.Commands()[0].Cmd != 0x12 {
		t.Fatalf("commands = %v", m.Commands())
	}
	got, _ := m.ReadData(2)
	if !bytes.Equal(got, []byte{7, 8}) {
		t.Fatalf("read = %v", got)
	}
	if _, err := NewDisplayConnectionMock(WireModeSimplex).ReadData(1); err == nil {
		t.Fatal("simplex mock read must fail")
	}
}

func TestPollingInputPinLevel(t *testing.T) {
	p := NewPollingInputPin(time.Hour)
	defer p.Close()
	if _, err := p.IsHigh(); err == nil {
		t.Fatal("no level source must error")
	}
	high := true
	q := NewPollingInputPinWithLevel(time.Hour, func() (bool, error) { return high, nil })
	defer q.Close()
	if v, _ := q.IsHigh(); !v {
		t.Fatal("level high")
	}
	high = false
	if v, _ := q.IsHigh(); v {
		t.Fatal("level low")
	}
}

func TestDisplayHoldCSSoftSPI(t *testing.T) {
	log := &dispLog{}
	c, err := NewDisplayConnectionSoftSPI(&dispPin{"sck", &dispLog{}}, &dispPin{"mosi", &dispLog{}}, nil,
		&dispPin{"cs", log}, &dispPin{"dc", log}, nil, nil, WireModeSimplex)
	if err != nil {
		t.Fatal(err)
	}
	log.events = nil
	if err := c.SendCommandHoldCS(0x24, []byte{1, 2}); err != nil {
		t.Fatal(err)
	}
	if got := fmt.Sprint(log.events); got != "[cs=0 dc=0 dc=1 cs=1]" {
		t.Fatalf("held sequence = %v", got)
	}
	log.events = nil
	if err := c.SendCommand(0x20, nil); err != nil {
		t.Fatal(err)
	}
	if got := fmt.Sprint(log.events); got != "[dc=0 cs=0 cs=1]" {
		t.Fatalf("hold must not be sticky: %v", got)
	}
}

func TestDisplayLongWritesAreSplit(t *testing.T) {
	c, spi, _ := newTestConn(t, WireModeSimplex, nil)
	if err := c.SendCommandHoldCS(0x24, make([]byte, 6512)); err != nil {
		t.Fatal(err)
	}
	if len(spi.writes) != 3 || len(spi.writes[1]) != 4092 || len(spi.writes[2]) != 2420 {
		t.Fatalf("writes = %d", len(spi.writes))
	}
	m := NewDisplayConnectionMock(WireModeSimplex)
	_ = m.SendCommandHoldCS(0x20, nil)
	_ = m.SendCommand(0x20, nil)
	if !m.Events[0].HoldCS || m.Events[1].HoldCS {
		t.Fatal("mock HoldCS flag")
	}
}

func TestDisplayWriteWindow(t *testing.T) {
	log := &dispLog{}
	c, err := NewDisplayConnectionSoftSPI(&dispPin{"sck", &dispLog{}}, &dispPin{"mosi", &dispLog{}}, nil,
		&dispPin{"cs", log}, &dispPin{"dc", log}, nil, nil, WireModeSimplex)
	if err != nil {
		t.Fatal(err)
	}
	log.events = nil
	for _, e := range []error{
		c.BeginWrite(0x2C),
		c.SendData([]byte{1, 2}),
		c.SendFill(0xF800, 2, PixelFormatRGB565),
		c.EndWrite(),
		c.EndWrite(),
	} {
		if e != nil {
			t.Fatal(e)
		}
	}
	if got := fmt.Sprint(log.events); got != "[cs=0 dc=0 dc=1 dc=1 dc=1 cs=1]" {
		t.Fatalf("window sequence = %v", got)
	}
	_ = c.BeginWrite(0x2C)
	if err := c.BeginWrite(0x2C); !errors.Is(err, ErrWriteWindowOpen) {
		t.Fatalf("nested BeginWrite err = %v", err)
	}
	_ = c.SendCommandHoldCS(0, nil)
	c.Disable()
	log.events = nil
	_ = c.SendData([]byte{1})
	_ = c.SendFill(0, 1, PixelFormatRGB565)
	_ = c.EndWrite()
	if got := fmt.Sprint(log.events); got != "[cs=1]" {
		t.Fatalf("EndWrite while disabled = %v", got)
	}
}

func TestDisplayPixels(t *testing.T) {
	c, spi, _ := newTestConn(t, WireModeSimplex, nil)
	join := func() []byte {
		out := bytes.Join(spi.writes, nil)
		spi.writes = nil
		return out
	}
	_ = c.SendPixels16([]uint16{0x1234, 0xABCD}, PixelFormatRGB565)
	if got := join(); !bytes.Equal(got, []byte{0x12, 0x34, 0xAB, 0xCD}) {
		t.Fatalf("RGB565 = % X", got)
	}
	_ = c.SendPixels16([]uint16{0xFFFF, 0xF800, 0x07E0, 0x001F}, PixelFormatRGB666)
	want := []byte{0xFC, 0xFC, 0xFC, 0xFC, 0, 0, 0, 0xFC, 0, 0, 0, 0xFC}
	if got := join(); !bytes.Equal(got, want) {
		t.Fatalf("RGB666 = % X", got)
	}
	_ = c.SendPixels([]byte{0xF8, 0}, PixelFormatRGB666)
	if got := join(); !bytes.Equal(got, []byte{0xFC, 0, 0}) {
		t.Fatalf("RGB666 from bytes = % X", got)
	}
	if err := c.SendPixels([]byte{1}, PixelFormatRGB565); !errors.Is(err, ErrOddPixelLength) {
		t.Fatalf("odd length err = %v", err)
	}
	if err := c.SendFill(0, 1, PixelFormat(7)); err == nil {
		t.Fatal("unknown format must fail")
	}
	_ = c.SendFill(0x1234, 500, PixelFormatRGB565)
	if len(spi.writes) != 3 || len(spi.writes[0]) != 480 || len(spi.writes[2]) != 40 {
		t.Fatalf("fill pieces = %d", len(spi.writes))
	}
	if got := join(); !bytes.Equal(got, bytes.Repeat([]byte{0x12, 0x34}, 500)) {
		t.Fatal("fill bytes")
	}
	_ = c.SendFill(0, 0, PixelFormatRGB565)
	if len(spi.writes) != 0 {
		t.Fatal("empty fill must send nothing")
	}
}

func TestDisplayPixelStreamDoesNotAllocate(t *testing.T) {
	c, err := newDisplayConnection(discardSPI{}, discardPin{}, nil, nil, WireModeSimplex, nil)
	if err != nil {
		t.Fatal(err)
	}
	px := make([]uint16, 1000)
	allocs := testing.AllocsPerRun(10, func() {
		_ = c.BeginWrite(0x2C)
		_ = c.SendPixels16(px, PixelFormatRGB666)
		_ = c.SendFill(0, 100000, PixelFormatRGB565)
		_ = c.EndWrite()
	})
	if allocs > 4 { // closures only; never per pixel or per chunk
		t.Fatalf("allocs per frame = %v", allocs)
	}
}

type discardSPI struct{}

func (discardSPI) Write([]byte) error         { return nil }
func (discardSPI) Read(n int) ([]byte, error) { return make([]byte, n), nil }

type discardPin struct{}

func (discardPin) Set(bool) error { return nil }

func TestDisplayBacklightAndMockPixelStream(t *testing.T) {
	c, _, _ := newTestConn(t, WireModeSimplex, nil)
	log := &dispLog{}
	if err := c.SetBacklight(true); err != nil {
		t.Fatal(err)
	}
	_ = c.SetBacklightPin(&dispPin{"bl", log})
	_ = c.SetBacklight(true)
	c.Disable()
	_ = c.SetBacklight(false)
	if got := fmt.Sprint(log.events); got != "[bl=0 bl=1]" {
		t.Fatalf("backlight = %v", got)
	}

	m := NewDisplayConnectionMock(WireModeSimplex)
	_ = m.BeginWrite(0x2C)
	_ = m.SendData([]byte{1, 2})
	_ = m.SendPixels16([]uint16{0x1234}, PixelFormatRGB565)
	_ = m.SendFill(0xF800, 1, PixelFormatRGB666)
	_ = m.EndWrite()
	_ = m.SetBacklight(true)
	var kinds []string
	for _, e := range m.Events {
		kinds = append(kinds, e.Kind)
	}
	if fmt.Sprint(kinds) != "[beginWrite data data data endWrite backlight]" || !m.Backlight {
		t.Fatalf("mock events = %v", kinds)
	}
	if !bytes.Equal(m.Events[2].Data, []byte{0x12, 0x34}) || !bytes.Equal(m.Events[3].Data, []byte{0xFC, 0, 0}) {
		t.Fatal("mock wire bytes")
	}
}
