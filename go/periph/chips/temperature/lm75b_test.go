package temperature

import (
	"bytes"
	"errors"
	"testing"
)

// newLM75BConnection reuses the word-addressed fake from mcp9808_test.go,
// preloaded with the LM75B power-on register values (Conf is one byte, the
// fake returns its low byte for 1-byte reads).
func newLM75BConnection() *wordConnection {
	return &wordConnection{words: map[uint8]uint16{0x00: 0x0000, 0x01: 0x00, 0x02: 0x4B00, 0x03: 0x5000}}
}

func newLM75BFull(t *testing.T, m *wordConnection) *LM75BFull {
	t.Helper()
	d, err := NewLM75BFull(m)
	if err != nil {
		t.Fatal(err)
	}
	return d
}

func TestLM75BMinimalNoBusAccess(t *testing.T) {
	m := newLM75BConnection()
	NewLM75BMinimal(m)
	if len(m.writes) != 0 {
		t.Errorf("constructor accessed the bus: %x", m.writes)
	}
}

func TestLM75BFullReadsConf(t *testing.T) {
	m := newLM75BConnection()
	m.set(0x01, 0xFA)
	d := newLM75BFull(t, m)
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x01}) {
		t.Errorf("init: got % X, want one Conf pointer read", m.writes)
	}
	if c, _ := d.ReadConfig(); c != 0xFA {
		t.Errorf("ReadConfig: got 0x%02X, want 0xFA", c)
	}
}

func TestLM75BTemperatureDecoding(t *testing.T) {
	m := newLM75BConnection()
	d := NewLM75BMinimal(m)
	for _, c := range []struct {
		raw  uint16
		want float32
	}{
		{0x7D00, 125.0}, {0x1900, 25.0}, {0x0020, 0.125}, {0x0000, 0.0}, {0xFFE0, -0.125},
		{0xE700, -25.0}, {0xC900, -55.0}, {0x649 << 5, -54.875}, {0x191F, 25.0},
	} {
		m.set(0x00, c.raw)
		if got, _ := d.ReadTemperature(); got != c.want {
			t.Errorf("raw 0x%04X: got %v, want %v", c.raw, got, c.want)
		}
	}
	f := newLM75BFull(t, m)
	m.set(0x00, 0x1900)
	if r, _ := f.ReadRaw(); r != 200 {
		t.Errorf("ReadRaw: got %d, want 200", r)
	}
	m.set(0x00, 0xC900)
	if r, _ := f.ReadRaw(); r != -440 {
		t.Errorf("ReadRaw: got %d, want -440", r)
	}
}

func TestLM75BConfReadModifyWrite(t *testing.T) {
	m := newLM75BConnection()
	d := newLM75BFull(t, m)
	check := func(label string, want uint16) {
		t.Helper()
		if got := m.get(0x01); got != want {
			t.Errorf("%s: got 0x%02X, want 0x%02X", label, got, want)
		}
	}
	for _, c := range []struct {
		count uint8
		want  uint16
	}{{6, 0x18}, {4, 0x10}, {2, 0x08}, {1, 0x00}} {
		if err := d.SetFaultQueue(c.count); err != nil {
			t.Fatal(err)
		}
		check("fault queue", c.want)
	}
	if err := d.SetFaultQueue(3); !errors.Is(err, ErrLM75BInvalidFaultQueue) {
		t.Errorf("want ErrLM75BInvalidFaultQueue, got %v", err)
	}
	_ = d.SetOSPolarity(true)
	check("polarity high", 0x04)
	_ = d.SetOSMode(true)
	check("interrupt mode", 0x06)
	_ = d.Shutdown()
	check("shutdown", 0x07)
	m.writes = nil
	if s, _ := d.IsShutdown(); !s {
		t.Error("IsShutdown: want true")
	}
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x01}) {
		t.Errorf("IsShutdown: got % X, want a Conf read", m.writes)
	}
	_ = d.Wake()
	check("wake", 0x06)
	if s, _ := d.IsShutdown(); s {
		t.Error("IsShutdown: want false")
	}
	_ = d.SetOSPolarity(false)
	_ = d.SetOSMode(false)
	check("bits preserved", 0x00)
	m.writes = nil
	_ = d.SetFaultQueue(2)
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x01, 0x08}) {
		t.Errorf("RMW: got % X, want a single write 01 08 from the shadow", m.writes)
	}
	_ = d.WriteConfig(0xFF)
	check("reserved masked", 0x1F)
	m.set(0x01, 0x01)
	_, _ = d.ReadConfig()
	_ = d.SetOSMode(true)
	check("ReadConfig refreshes shadow", 0x03)
}

func TestLM75BLimits(t *testing.T) {
	m := newLM75BConnection()
	d := newLM75BFull(t, m)
	if v, _ := d.GetTos(); v != 80.0 {
		t.Errorf("default Tos: got %v", v)
	}
	if v, _ := d.GetThyst(); v != 75.0 {
		t.Errorf("default Thyst: got %v", v)
	}
	enc := []struct {
		celsius float32
		want    uint16
	}{
		{80.0, 0x5000}, {75.0, 0x4B00}, {-25.0, 0xE700}, {30.3, 61 << 7}, {30.8, 62 << 7},
		{-10.5, uint16((-21 & 0x1FF) << 7)}, {500.0, 0x7D00}, {-500.0, 0xC900},
	}
	for _, c := range enc {
		_ = d.SetTos(c.celsius)
		if got := m.get(0x03); got != c.want {
			t.Errorf("SetTos(%v): got 0x%04X, want 0x%04X", c.celsius, got, c.want)
		}
		_ = d.SetThyst(c.celsius)
		if got := m.get(0x02); got != c.want {
			t.Errorf("SetThyst(%v): got 0x%04X, want 0x%04X", c.celsius, got, c.want)
		}
	}
	_ = d.SetThyst(-10.5)
	if v, _ := d.GetThyst(); v != -10.5 {
		t.Errorf("Thyst round trip: got %v", v)
	}
	m.set(0x03, 0x507F)
	if v, _ := d.GetTos(); v != 80.0 {
		t.Errorf("low bits not ignored: got %v", v)
	}
}

func TestLM75BPollInterrupt(t *testing.T) {
	m := newLM75BConnection()
	d := newLM75BFull(t, m)
	_ = d.SetTos(30.0)
	_ = d.SetThyst(28.0)
	for i, c := range []struct {
		celsius uint16
		want    bool
	}{{25, false}, {30, false}, {31, true}, {29, true}, {28, false}, {29, false}} {
		m.set(0x00, c.celsius<<8)
		m.writes = nil
		got, err := d.PollInterrupt()
		if err != nil {
			t.Fatal(err)
		}
		if got != c.want {
			t.Errorf("step %d (%d °C): got %v, want %v", i, c.celsius, got, c.want)
		}
		if !bytes.Equal(m.writes[0], []byte{0x00}) {
			t.Errorf("step %d: first access % X, want Temp", i, m.writes[0])
		}
	}
}
