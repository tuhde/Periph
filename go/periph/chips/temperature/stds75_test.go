package temperature

import (
	"bytes"
	"errors"
	"testing"
)

// newSTDS75Connection reuses the word-addressed fake from mcp9808_test.go,
// preloaded with the STDS75 power-on register values (CONF is one byte, the
// fake returns its low byte for 1-byte reads).
func newSTDS75Connection() *wordConnection {
	return &wordConnection{words: map[uint8]uint16{0x00: 0x0000, 0x01: 0x00, 0x02: 0x4B00, 0x03: 0x5000}}
}

func newSTDS75Full(t *testing.T, m *wordConnection) *STDS75Full {
	t.Helper()
	d, err := NewSTDS75Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return d
}

func TestSTDS75MinimalNoBusAccess(t *testing.T) {
	m := newSTDS75Connection()
	NewSTDS75Minimal(m)
	if len(m.writes) != 0 {
		t.Errorf("constructor accessed the bus: %x", m.writes)
	}
}

func TestSTDS75FullReadsConf(t *testing.T) {
	m := newSTDS75Connection()
	m.set(0x01, 0xFA)
	d := newSTDS75Full(t, m)
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x01}) {
		t.Errorf("init: got % X, want one CONF pointer read", m.writes)
	}
	if c, _ := d.ReadConfig(); c != 0xFA {
		t.Errorf("ReadConfig: got 0x%02X, want 0xFA", c)
	}
}

func TestSTDS75TemperatureDecoding(t *testing.T) {
	m := newSTDS75Connection()
	d := NewSTDS75Minimal(m)
	for _, c := range []struct {
		raw  uint16
		want float32
	}{
		{0x7D00, 125.0}, {0x1900, 25.0}, {0x0A20, 10.125}, {0x0080, 0.5}, {0x0010, 0.0625},
		{0x0000, 0.0}, {0xFF80, -0.5}, {0xE700, -25.0}, {0xC900, -55.0},
	} {
		m.set(0x00, c.raw)
		if got, _ := d.ReadTemperature(); got != c.want {
			t.Errorf("raw 0x%04X: got %v, want %v", c.raw, got, c.want)
		}
	}
	f := newSTDS75Full(t, m)
	m.set(0x00, 0x1900)
	if r, _ := f.ReadRaw(); r != 0x1900 {
		t.Errorf("ReadRaw: got %d, want 6400", r)
	}
	m.set(0x00, 0xC900)
	if r, _ := f.ReadRaw(); r != -0x3700 {
		t.Errorf("ReadRaw: got %d, want -14080", r)
	}
}

func TestSTDS75ConfReadModifyWrite(t *testing.T) {
	m := newSTDS75Connection()
	d := newSTDS75Full(t, m)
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
		if err := d.SetFaultTolerance(c.count); err != nil {
			t.Fatal(err)
		}
		check("fault tolerance", c.want)
	}
	if err := d.SetFaultTolerance(3); !errors.Is(err, ErrSTDS75InvalidFaultTolerance) {
		t.Errorf("want ErrSTDS75InvalidFaultTolerance, got %v", err)
	}
	for _, c := range []struct {
		bits uint8
		want uint16
		tc   float32
	}{{10, 0x20, 0.3}, {11, 0x40, 0.6}, {12, 0x60, 1.2}, {9, 0x00, 0.15}} {
		if err := d.SetResolution(c.bits); err != nil {
			t.Fatal(err)
		}
		check("resolution", c.want)
		if got, _ := d.GetResolution(); got != c.bits {
			t.Errorf("GetResolution: got %d, want %d", got, c.bits)
		}
		if got := d.ConversionTime(); got != c.tc {
			t.Errorf("ConversionTime(%d): got %v, want %v", c.bits, got, c.tc)
		}
	}
	if err := d.SetResolution(8); !errors.Is(err, ErrSTDS75InvalidResolution) {
		t.Errorf("want ErrSTDS75InvalidResolution, got %v", err)
	}
	if err := d.SetResolution(13); !errors.Is(err, ErrSTDS75InvalidResolution) {
		t.Errorf("want ErrSTDS75InvalidResolution, got %v", err)
	}
	_ = d.SetPolarity(true)
	check("polarity high", 0x04)
	_ = d.SetThermostatMode(true)
	check("interrupt mode", 0x06)
	_ = d.Shutdown()
	check("shutdown", 0x07)
	m.writes = nil
	if s, _ := d.IsShutdown(); !s {
		t.Error("IsShutdown: want true")
	}
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x01}) {
		t.Errorf("IsShutdown: got % X, want a CONF read", m.writes)
	}
	_ = d.Wake()
	check("wake", 0x06)
	if s, _ := d.IsShutdown(); s {
		t.Error("IsShutdown: want false")
	}
	_ = d.SetPolarity(false)
	_ = d.SetThermostatMode(false)
	check("bits preserved", 0x00)
	m.writes = nil
	_ = d.SetFaultTolerance(2)
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x01, 0x08}) {
		t.Errorf("RMW: got % X, want a single write 01 08 from the shadow", m.writes)
	}
	_ = d.WriteConfig(0xFF)
	check("reserved masked", 0x7F)
	m.set(0x01, 0x01)
	_, _ = d.ReadConfig()
	_ = d.SetThermostatMode(true)
	check("ReadConfig refreshes shadow", 0x03)
}

func TestSTDS75Limits(t *testing.T) {
	m := newSTDS75Connection()
	d := newSTDS75Full(t, m)
	if v, _ := d.GetTos(); v != 80.0 {
		t.Errorf("default TOS: got %v", v)
	}
	if v, _ := d.GetThys(); v != 75.0 {
		t.Errorf("default THYS: got %v", v)
	}
	enc := []struct {
		celsius float32
		want    uint16
	}{
		{80.0, 0x5000}, {75.0, 0x4B00}, {-25.0, 0xE700}, {30.03, 0x1E00}, {30.04, 0x1E10},
		{-10.5, uint16((-168 & 0xFFF) << 4)}, {500.0, 0x7D00}, {-500.0, 0xC900},
	}
	for _, c := range enc {
		_ = d.SetTos(c.celsius)
		if got := m.get(0x03); got != c.want {
			t.Errorf("SetTos(%v): got 0x%04X, want 0x%04X", c.celsius, got, c.want)
		}
		_ = d.SetThys(c.celsius)
		if got := m.get(0x02); got != c.want {
			t.Errorf("SetThys(%v): got 0x%04X, want 0x%04X", c.celsius, got, c.want)
		}
	}
	_ = d.SetThys(-10.5)
	if v, _ := d.GetThys(); v != -10.5 {
		t.Errorf("THYS round trip: got %v", v)
	}
	m.set(0x03, 0x500F)
	if v, _ := d.GetTos(); v != 80.0 {
		t.Errorf("low bits not ignored: got %v", v)
	}
}

func TestSTDS75PollInterrupt(t *testing.T) {
	m := newSTDS75Connection()
	d := newSTDS75Full(t, m)
	_ = d.SetTos(30.0)
	_ = d.SetThys(28.0)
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
			t.Errorf("step %d: first access % X, want TEMP", i, m.writes[0])
		}
	}
}
