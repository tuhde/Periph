package light

import (
	"bytes"
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// tsl2591Mock is a register-map mock keyed by the command byte, with an
// optional light model (counts follow the CONFIG gain) and an INT pin.
type tsl2591Mock struct {
	regs      map[uint8]uint8
	writes    [][]byte
	base      float64 // > 0: counts at low gain (ch1 = 0.2 * ch0)
	pin       connection.InputPin
	failWrite int
}

func newTSL2591Mock() *tsl2591Mock {
	return &tsl2591Mock{regs: map[uint8]uint8{0xB2: 0x50, 0xB3: 0x01}}
}

func (m *tsl2591Mock) setCounts(ch0, ch1 uint16) {
	m.regs[0xB4], m.regs[0xB5] = byte(ch0), byte(ch0>>8)
	m.regs[0xB6], m.regs[0xB7] = byte(ch1), byte(ch1>>8)
}

func (m *tsl2591Mock) ReadReg(reg uint32, length int) ([]byte, error) {
	m.writes = append(m.writes, []byte{byte(reg)})
	if byte(reg) == 0xB4 && m.base > 0 {
		f := [4]float64{1, 25, 428, 9876}[(m.regs[0xA1]>>4)&0x03]
		m.setCounts(uint16(math.Min(65535, math.Floor(m.base*f))), uint16(math.Min(65535, math.Floor(m.base*f*0.2))))
	}
	out := make([]byte, length)
	for i := range out {
		out[i] = m.regs[uint8(reg)+uint8(i)]
	}
	return out, nil
}

func (m *tsl2591Mock) WriteReg(reg uint32, data []byte) error {
	m.writes = append(m.writes, append([]byte{byte(reg)}, data...))
	if m.failWrite > 0 {
		m.failWrite--
		return errors.New("nack")
	}
	for i, v := range data {
		m.regs[uint8(reg)+uint8(i)] = v
	}
	return nil
}

func (m *tsl2591Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *tsl2591Mock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *tsl2591Mock) WriteRead(d []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *tsl2591Mock) Close() error                              { return nil }
func (m *tsl2591Mock) Enable()                                   {}
func (m *tsl2591Mock) Disable()                                  {}
func (m *tsl2591Mock) IsEnabled() bool                           { return true }
func (m *tsl2591Mock) IntPin() connection.InputPin               { return m.pin }
func (m *tsl2591Mock) EnPin() connection.OutputPin               { return nil }

var _ connection.RegisterConnection = (*tsl2591Mock)(nil)

func (m *tsl2591Mock) wrote(b ...byte) bool {
	for _, w := range m.writes {
		if bytes.Equal(w, b) {
			return true
		}
	}
	return false
}

func (m *tsl2591Mock) regWrites() [][]byte {
	var out [][]byte
	for _, w := range m.writes {
		if len(w) > 1 {
			out = append(out, w)
		}
	}
	return out
}

func (m *tsl2591Mock) last() []byte {
	w := m.regWrites()
	if len(w) == 0 {
		return nil
	}
	return w[len(w)-1]
}

func tsl2591Equal(a [][]byte, b ...[]byte) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if !bytes.Equal(a[i], b[i]) {
			return false
		}
	}
	return true
}

type tsl2591FakePin struct{ handler func() }

func (p *tsl2591FakePin) OnEdge(t connection.Trigger, h func()) func() {
	p.handler = h
	return func() { p.handler = nil }
}
func (p *tsl2591FakePin) IsHigh() (bool, error) { return true, nil }

func tsl2591Ref(ch0, ch1, again, ms float64) float64 {
	return (ch0 - ch1) * (1 - ch1/ch0) / (ms * again / 408)
}

func tsl2591Near(a float32, b float64) bool {
	return math.Abs(float64(a)-b) <= 1e-4*math.Max(1, math.Abs(b))
}

func newTSL2591Test(t *testing.T, m *tsl2591Mock) *TSL2591Full {
	t.Helper()
	tsl2591WaitScale = 0
	chip, err := NewTSL2591Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return chip
}

func TestTSL2591Init(t *testing.T) {
	m := newTSL2591Mock()
	chip := newTSL2591Test(t, m)
	if !tsl2591Equal(m.regWrites(), []byte{0xA1, 0x10}, []byte{0xA0, 0x03}) {
		t.Fatalf("init writes %x", m.regWrites())
	}
	if !m.wrote(0xB2) || !m.wrote(0xB3) {
		t.Fatal("ID / STATUS not read")
	}
	if chip.Gain() != TSL2591GainMedium || chip.IntegrationTimeSetting() != 0 {
		t.Fatal("defaults")
	}
	m = newTSL2591Mock()
	m.regs[0xB2] = 0
	if _, err := NewTSL2591Minimal(m); !errors.Is(err, ErrTSL2591ID) {
		t.Fatalf("bad id: %v", err)
	}
	m = newTSL2591Mock()
	m.regs[0xB3] = 0
	if _, err := NewTSL2591Minimal(m); !errors.Is(err, ErrTSL2591Timeout) {
		t.Fatalf("timeout: %v", err)
	}
}

func TestTSL2591ReadAndFormula(t *testing.T) {
	m := newTSL2591Mock()
	m.setCounts(1000, 200)
	chip := newTSL2591Test(t, m)
	lux, err := chip.Read()
	if err != nil || !tsl2591Near(lux, tsl2591Ref(1000, 200, 25, 100)) || math.Abs(float64(lux)-104.448) > 0.01 {
		t.Fatalf("read %v %v", lux, err)
	}
	if !m.wrote(0xB4) {
		t.Fatal("block read")
	}
	if l2, _ := chip.ReadLux(); !tsl2591Near(l2, float64(lux)) {
		t.Fatal("ReadLux")
	}
	if c0, c1, _ := chip.ReadRaw(); c0 != 1000 || c1 != 200 {
		t.Fatal("ReadRaw")
	}
	m.setCounts(0, 0)
	if l, err := chip.Read(); l != 0 || err != nil {
		t.Fatal("zero")
	}
	var sat *TSL2591SaturatedError
	m.setCounts(36863, 100)
	if _, err := chip.Read(); !errors.As(err, &sat) || sat.Ch0 != 36863 {
		t.Fatalf("saturated: %v", err)
	}
	m.setCounts(1000, 36863)
	if _, err := chip.Read(); !errors.As(err, &sat) {
		t.Fatal("saturated ch1")
	}
	m.setCounts(40000, 100)
	_ = chip.SetIntegrationTime(TSL2591ATime200ms)
	if l, err := chip.Read(); err != nil || l <= 0 {
		t.Fatal("200 ms not saturated")
	}
	m.setCounts(65535, 100)
	_ = chip.SetIntegrationTime(TSL2591ATime600ms)
	if _, err := chip.Read(); !errors.As(err, &sat) {
		t.Fatal("600 ms saturated")
	}
	if TSL2591SaturationCount(0) != 36863 || TSL2591SaturationCount(1) != 65535 || TSL2591SaturationCount(5) != 65535 {
		t.Fatal("saturation count")
	}
	for i, f := range []float64{1, 25, 428, 9876} {
		for a := uint8(0); a < 6; a++ {
			v, err := TSL2591CalculateLux(5000, 1200, uint8(i<<4), a)
			if err != nil || !tsl2591Near(v, tsl2591Ref(5000, 1200, f, float64(a+1)*100)) {
				t.Fatalf("formula gain %d atime %d", i, a)
			}
		}
	}
	if _, err := TSL2591CalculateLux(1, 0, 0x40, 0); !errors.Is(err, ErrTSL2591Argument) {
		t.Fatal("bad gain")
	}
	if _, err := TSL2591CalculateLux(1, 0, 0, 6); !errors.Is(err, ErrTSL2591Argument) {
		t.Fatal("bad atime")
	}
	if v, _ := chip.LuxFromRaw(1000, 200, TSL2591GainMedium, 0); !tsl2591Near(v, 104.448) {
		t.Fatal("LuxFromRaw")
	}
}

func TestTSL2591GainIntegration(t *testing.T) {
	m := newTSL2591Mock()
	chip := newTSL2591Test(t, m)
	m.writes = nil
	_ = chip.SetGain(TSL2591GainHigh)
	if !tsl2591Equal(m.regWrites(), []byte{0xA1, 0x20}, []byte{0xA0, 0x01}, []byte{0xA0, 0x03}) {
		t.Fatalf("set gain %x", m.regWrites())
	}
	if chip.Gain() != TSL2591GainHigh || !errors.Is(chip.SetGain(0x15), ErrTSL2591Argument) {
		t.Fatal("gain")
	}
	m.writes = nil
	_ = chip.SetIntegrationTime(TSL2591ATime300ms)
	if w := m.regWrites(); len(w) != 3 || !bytes.Equal(w[0], []byte{0xA1, 0x22}) {
		t.Fatalf("set atime %x", w)
	}
	if chip.IntegrationTimeSetting() != 2 || !tsl2591Near(chip.IntegrationTime(), 0.3) || !errors.Is(chip.SetIntegrationTime(6), ErrTSL2591Argument) {
		t.Fatal("atime")
	}
	_ = chip.Disable()
	m.writes = nil
	_ = chip.SetGain(TSL2591GainLow)
	if !tsl2591Equal(m.regWrites(), []byte{0xA1, 0x02}) {
		t.Fatalf("disabled set gain %x", m.regWrites())
	}
}

func TestTSL2591AutoGain(t *testing.T) {
	cases := []struct {
		base     float64
		lo, hi   uint16
		expected uint8
	}{
		{0.5, 100, 30000, TSL2591GainHigh},
		{2000, 100, 30000, TSL2591GainLow},
		{100, 100, 30000, TSL2591GainMedium},
		{0.001, 100, 30000, TSL2591GainMax},
		{1e6, 100, 30000, TSL2591GainLow},
		{10, 10, 100, TSL2591GainLow},
	}
	for _, c := range cases {
		m := newTSL2591Mock()
		m.base = c.base
		chip := newTSL2591Test(t, m)
		if g, err := chip.AutoGain(c.lo, c.hi); err != nil || g != c.expected {
			t.Fatalf("base %v: gain 0x%02X err %v", c.base, g, err)
		}
	}
}

func TestTSL2591PowerStatusThresholds(t *testing.T) {
	m := newTSL2591Mock()
	chip := newTSL2591Test(t, m)
	m.writes = nil
	_ = chip.Disable()
	_ = chip.Enable()
	if !tsl2591Equal(m.regWrites(), []byte{0xA0, 0x00}, []byte{0xA0, 0x03}) {
		t.Fatal("disable/enable")
	}
	if v, _ := chip.DataValid(); !v {
		t.Fatal("valid")
	}
	m.regs[0xB3] = 0
	if v, _ := chip.DataValid(); v {
		t.Fatal("invalid")
	}
	m.regs[0xB3] = 0x31
	if s, _ := chip.Status(); s != (TSL2591Status{true, true, true}) {
		t.Fatal("status all")
	}
	m.regs[0xB3] = 0x10
	if s, _ := chip.Status(); s != (TSL2591Status{false, true, false}) {
		t.Fatal("status aint")
	}
	if id, _ := chip.DeviceID(); id != 0x50 {
		t.Fatal("id")
	}
	_ = chip.SetThresholds(0x1234, 0xABCD, false)
	if !bytes.Equal(m.last(), []byte{0xA4, 0x34, 0x12, 0xCD, 0xAB}) {
		t.Fatalf("thresholds %x", m.last())
	}
	_ = chip.SetThresholds(100, 200, true)
	if !bytes.Equal(m.last(), []byte{0xA8, 100, 0, 200, 0}) {
		t.Fatalf("np thresholds %x", m.last())
	}
	for _, c := range []struct{ cycles, code uint8 }{{3, 3}, {60, 15}, {4, 3}, {12, 5}} {
		_ = chip.SetPersistence(c.cycles)
		if !bytes.Equal(m.last(), []byte{0xAC, c.code}) {
			t.Fatalf("persistence %d -> %x", c.cycles, m.last())
		}
	}
	if !errors.Is(chip.SetPersistence(61), ErrTSL2591Argument) {
		t.Fatal("persistence 61")
	}
	_ = chip.SetSleepAfterInterrupt(true)
	if !bytes.Equal(m.last(), []byte{0xA0, 0x43}) {
		t.Fatal("sai on")
	}
	_ = chip.SetSleepAfterInterrupt(false)
	if !bytes.Equal(m.last(), []byte{0xA0, 0x03}) {
		t.Fatal("sai off")
	}
}

func TestTSL2591Interrupts(t *testing.T) {
	m := newTSL2591Mock()
	pin := &tsl2591FakePin{}
	m.pin = pin
	chip := newTSL2591Test(t, m)
	_ = chip.EnableInterrupt(TSL2591SourceALS)
	if !bytes.Equal(m.last(), []byte{0xA0, 0x13}) {
		t.Fatal("enable als")
	}
	_ = chip.EnableInterrupt(TSL2591SourceNoPersist)
	if !bytes.Equal(m.last(), []byte{0xA0, 0x93}) {
		t.Fatal("enable np")
	}
	_ = chip.Disable()
	if !bytes.Equal(m.last(), []byte{0xA0, 0x90}) {
		t.Fatal("disable keeps enables")
	}
	_ = chip.Enable()
	_ = chip.DisableInterrupt(TSL2591SourceALS | TSL2591SourceNoPersist)
	if !bytes.Equal(m.last(), []byte{0xA0, 0x03}) {
		t.Fatal("disable both")
	}
	m.writes = nil
	_ = chip.ForceInterrupt()
	_ = chip.ClearInterrupt(false, false)
	_ = chip.ClearInterrupt(true, false)
	_ = chip.ClearInterrupt(false, true)
	if !tsl2591Equal(m.writes, []byte{0xE4}, []byte{0xE6}, []byte{0xEA}, []byte{0xE7}) {
		t.Fatalf("special functions %x", m.writes)
	}
	for _, c := range []struct {
		status, expected uint8
		clear            []byte
	}{{0x01, 0, nil}, {0x11, 0x10, []byte{0xE6}}, {0x21, 0x20, []byte{0xEA}}, {0x31, 0x30, []byte{0xE7}}} {
		m.regs[0xB3] = c.status
		m.writes = nil
		r, err := chip.PollInterrupt()
		var single [][]byte
		for _, w := range m.writes {
			if len(w) == 1 && w[0] >= 0xE0 {
				single = append(single, w)
			}
		}
		ok := err == nil && r == c.expected && len(single) == map[bool]int{true: 0, false: 1}[c.clear == nil]
		if ok && c.clear != nil {
			ok = bytes.Equal(single[0], c.clear)
		}
		if !ok {
			t.Fatalf("poll 0x%02X -> 0x%02X %x", c.status, r, single)
		}
	}
	var seen []uint8
	_ = chip.OnInterrupt(func(s uint8) { seen = append(seen, s) })
	m.regs[0xB3] = 0x11
	pin.handler()
	m.regs[0xB3] = 0x01
	pin.handler()
	if len(seen) != 1 || seen[0] != 0x10 {
		t.Fatalf("callback %v", seen)
	}
	_ = chip.OffInterrupt()
	if pin.handler != nil {
		t.Fatal("off")
	}
}

func TestTSL2591Reset(t *testing.T) {
	m := newTSL2591Mock()
	chip := newTSL2591Test(t, m)
	_ = chip.SetGain(TSL2591GainMax)
	_ = chip.EnableInterrupt(TSL2591SourceALS)
	m.writes = nil
	m.failWrite = 1
	if err := chip.Reset(); err != nil {
		t.Fatal(err)
	}
	if !tsl2591Equal(m.regWrites(), []byte{0xA1, 0x80}, []byte{0xA1, 0x10}, []byte{0xA0, 0x03}) {
		t.Fatalf("reset %x", m.regWrites())
	}
	if chip.Gain() != TSL2591GainMedium || chip.IntegrationTimeSetting() != 0 {
		t.Fatal("reset defaults")
	}
}
