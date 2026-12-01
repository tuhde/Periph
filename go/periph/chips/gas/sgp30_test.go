package gas

import (
	"bytes"
	"errors"
	"math"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// sgp30Mock is a plain-connection fake: writes are logged, reads pop a queue.
type sgp30Mock struct {
	writes   [][]byte
	reads    [][]byte
	failRead bool
}

func (m *sgp30Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}

func (m *sgp30Mock) Read(n int) ([]byte, error) {
	if m.failRead {
		m.failRead = false
		return nil, errors.New("NACK")
	}
	if len(m.reads) == 0 {
		return make([]byte, n), nil
	}
	r := m.reads[0]
	m.reads = m.reads[1:]
	return r, nil
}

func (m *sgp30Mock) WriteRead(data []byte, n int) ([]byte, error) { return nil, errors.New("unused") }
func (m *sgp30Mock) Close() error                                 { return nil }
func (m *sgp30Mock) Enable()                                      {}
func (m *sgp30Mock) Disable()                                     {}
func (m *sgp30Mock) IsEnabled() bool                              { return true }
func (m *sgp30Mock) IntPin() connection.InputPin                  { return nil }
func (m *sgp30Mock) EnPin() connection.OutputPin                  { return nil }

func (m *sgp30Mock) queue(b ...[]byte) { m.reads = append(m.reads, b...) }

func sgp30Words(ws ...uint16) []byte {
	var out []byte
	for _, w := range ws {
		b := []byte{byte(w >> 8), byte(w)}
		out = append(out, b[0], b[1], SGP30CRC8(b))
	}
	return out
}

func sgp30Cmd(c uint16, args ...uint16) []byte {
	return append([]byte{byte(c >> 8), byte(c)}, sgp30Words(args...)...)
}

func sgp30Expect(t *testing.T, m *sgp30Mock, label string, want ...[]byte) {
	t.Helper()
	if len(m.writes) != len(want) {
		t.Fatalf("%s: %d writes, want %d: % X", label, len(m.writes), len(want), m.writes)
	}
	for i, w := range want {
		if !bytes.Equal(m.writes[i], w) {
			t.Fatalf("%s: write %d = % X, want % X", label, i, m.writes[i], w)
		}
	}
	m.writes = nil
}

// newSGP30 returns an initialised Full driver; sleeps are recorded in *waits.
func newSGP30(t *testing.T) (*sgp30Mock, *SGP30Full, *[]time.Duration) {
	t.Helper()
	m := &sgp30Mock{}
	s, err := NewSGP30Full(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 0 {
		t.Fatal("constructor must not touch the bus")
	}
	waits := new([]time.Duration)
	s.sleep = func(d time.Duration) { *waits = append(*waits, d) }
	m.queue(sgp30Words(0x0000, 0x0123, 0x4567))
	if err := s.Init(); err != nil {
		t.Fatal(err)
	}
	sgp30Expect(t, m, "init", sgp30Cmd(0x3682), sgp30Cmd(0x2003))
	if len(*waits) != 2 || (*waits)[0] != time.Millisecond || (*waits)[1] != 10*time.Millisecond {
		t.Fatalf("init waits %v", *waits)
	}
	*waits = nil
	return m, s, waits
}

func TestSGP30CRC(t *testing.T) {
	if SGP30CRC8([]byte{0xBE, 0xEF}) != 0x92 {
		t.Fatal("crc8")
	}
	if _, err := NewSGP30Full(nil); err != ErrSGP30Argument {
		t.Fatal("nil connection must be rejected")
	}
}

func TestSGP30Read(t *testing.T) {
	m, s, waits := newSGP30(t)
	m.queue(sgp30Words(400, 0))
	r, err := s.Read()
	if err != nil || r.CO2eqPpm != 400 || r.TVOCPpb != 0 {
		t.Fatalf("read = %+v, %v", r, err)
	}
	sgp30Expect(t, m, "read", sgp30Cmd(0x2008))
	if len(*waits) != 1 || (*waits)[0] != 12*time.Millisecond {
		t.Fatalf("read waits %v", *waits)
	}
	m.queue(sgp30Words(60000, 5))
	if v, _ := s.ReadCO2eq(); v != 60000 {
		t.Fatal("ReadCO2eq", v)
	}
	m.queue(sgp30Words(400, 60000))
	if v, _ := s.ReadTVOC(); v != 60000 {
		t.Fatal("ReadTVOC", v)
	}
	bad := sgp30Words(812, 1234)
	bad[5] ^= 0xFF
	m.queue(bad)
	if _, err := s.Read(); err != ErrSGP30CRC {
		t.Fatal("CRC error expected", err)
	}
	m.queue(sgp30Words(812))
	if _, err := s.Read(); err == nil {
		t.Fatal("short read must fail")
	}
	m.failRead = true
	if _, err := s.Read(); err == nil {
		t.Fatal("bus error must propagate")
	}
	m.writes = nil
	m.queue(sgp30Words(13600, 18200))
	if h2, eth, err := s.ReadRaw(); err != nil || h2 != 13600 || eth != 18200 {
		t.Fatal("ReadRaw", h2, eth, err)
	}
	sgp30Expect(t, m, "raw", sgp30Cmd(0x2050))
}

func TestSGP30Baseline(t *testing.T) {
	m, s, _ := newSGP30(t)
	m.queue(sgp30Words(0x8A3C, 0x91B2))
	co2eq, tvoc, err := s.GetBaseline()
	if err != nil || co2eq != 0x8A3C || tvoc != 0x91B2 {
		t.Fatal("GetBaseline", co2eq, tvoc, err)
	}
	if err := s.SetBaseline(co2eq, tvoc); err != nil {
		t.Fatal(err)
	}
	sgp30Expect(t, m, "baseline", sgp30Cmd(0x2015), sgp30Cmd(0x201E, 0x91B2, 0x8A3C))
}

func TestSGP30Humidity(t *testing.T) {
	m, s, _ := newSGP30(t)
	for _, v := range []float64{15.5, 0, 11.57, 255.996} {
		if err := s.SetHumidity(v); err != nil {
			t.Fatal(v, err)
		}
	}
	sgp30Expect(t, m, "humidity", sgp30Cmd(0x2061, 0x0F80), sgp30Cmd(0x2061, 0), sgp30Cmd(0x2061, 0x0B92), sgp30Cmd(0x2061, 0xFFFF))
	if s.SetHumidity(256) != ErrSGP30Argument || s.SetHumidity(-1) != ErrSGP30Argument || s.SetHumidity(math.NaN()) != ErrSGP30Argument {
		t.Fatal("out-of-range humidity must be rejected")
	}
	ah := SGP30AbsoluteHumidity(50, 25)
	if math.Abs(ah-11.5) > 0.1 {
		t.Fatal("absolute humidity", ah)
	}
	got, err := s.SetHumidityFromRH(50, 25)
	if err != nil || got != ah {
		t.Fatal("SetHumidityFromRH", got, err)
	}
	sgp30Expect(t, m, "humidity_from_rh", sgp30Cmd(0x2061, uint16(math.Floor(ah*256+0.5))))
}

func TestSGP30Diagnostics(t *testing.T) {
	m, s, waits := newSGP30(t)
	if err := s.InitAirQuality(); err != nil {
		t.Fatal(err)
	}
	m.queue(sgp30Words(0xD400), sgp30Words(0))
	if ok, err := s.SelfTest(); err != nil || !ok {
		t.Fatal("SelfTest pass", ok, err)
	}
	if ok, _ := s.SelfTest(); ok {
		t.Fatal("SelfTest fail")
	}
	if (*waits)[1] != 220*time.Millisecond {
		t.Fatalf("self-test wait %v", *waits)
	}
	m.queue(sgp30Words(0x0020), sgp30Words(0x0000, 0x0123, 0x4567), sgp30Words(0xFFFF, 0xFFFF, 0xFFFF))
	if v, _ := s.FeatureSet(); v != 0x0020 {
		t.Fatal("FeatureSet", v)
	}
	if v, _ := s.SerialID(); v != 0x000001234567 {
		t.Fatalf("SerialID %X", v)
	}
	if v, _ := s.SerialID(); v != 0xFFFFFFFFFFFF {
		t.Fatalf("SerialID %X", v)
	}
	sgp30Expect(t, m, "diagnostics", sgp30Cmd(0x2003), sgp30Cmd(0x2032), sgp30Cmd(0x2032), sgp30Cmd(0x202F), sgp30Cmd(0x3682), sgp30Cmd(0x3682))

	gc := &sgp30Mock{}
	if err := s.SoftReset(gc); err != nil {
		t.Fatal(err)
	}
	sgp30Expect(t, gc, "general_call", []byte{0x06})
	sgp30Expect(t, m, "soft_reset", sgp30Cmd(0x2003))
	if s.SoftReset(nil) != ErrSGP30Argument {
		t.Fatal("nil general-call connection must be rejected")
	}
}

func TestSGP30Raw(t *testing.T) {
	m, s, _ := newSGP30(t)
	m.queue(sgp30Words(0xBEEF))
	if v, err := s.ReadWord(0x202F); err != nil || v != 0xBEEF {
		t.Fatal("ReadWord", v, err)
	}
	if err := s.WriteCommand(0x2061, []byte{0xBE, 0xEF}); err != nil {
		t.Fatal(err)
	}
	if err := s.WriteCommand(0x2003, nil); err != nil {
		t.Fatal(err)
	}
	sgp30Expect(t, m, "raw", sgp30Cmd(0x202F), []byte{0x20, 0x61, 0xBE, 0xEF, 0x92}, []byte{0x20, 0x03})
	if s.WriteCommand(0x2061, []byte{1}) != ErrSGP30Argument {
		t.Fatal("odd data must be rejected")
	}
}
