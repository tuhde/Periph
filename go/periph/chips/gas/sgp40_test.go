package gas

import (
	"bytes"
	"errors"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// sgp40Mock is a plain-connection fake: writes are logged, reads pop a queue.
type sgp40Mock struct {
	writes   [][]byte
	reads    [][]byte
	failRead bool
}

func (m *sgp40Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}

func (m *sgp40Mock) Read(n int) ([]byte, error) {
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

func (m *sgp40Mock) WriteRead(data []byte, n int) ([]byte, error) { return nil, errors.New("unused") }
func (m *sgp40Mock) Close() error                                 { return nil }
func (m *sgp40Mock) Enable()                                      {}
func (m *sgp40Mock) Disable()                                     {}
func (m *sgp40Mock) IsEnabled() bool                              { return true }
func (m *sgp40Mock) IntPin() connection.InputPin                  { return nil }
func (m *sgp40Mock) EnPin() connection.OutputPin                  { return nil }

func (m *sgp40Mock) queue(b ...[]byte) { m.reads = append(m.reads, b...) }

func sgp40Words(ws ...uint16) []byte {
	var out []byte
	for _, w := range ws {
		b := []byte{byte(w >> 8), byte(w)}
		out = append(out, b[0], b[1], SGP40CRC8(b))
	}
	return out
}

func sgp40Cmd(c uint16, args ...uint16) []byte {
	return append([]byte{byte(c >> 8), byte(c)}, sgp40Words(args...)...)
}

func sgp40Expect(t *testing.T, m *sgp40Mock, label string, want ...[]byte) {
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

// newSGP40 returns an initialised Full driver; sleeps are recorded in *waits.
func newSGP40(t *testing.T) (*sgp40Mock, *SGP40Full, *[]time.Duration) {
	t.Helper()
	m := &sgp40Mock{}
	s, err := NewSGP40Full(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 0 {
		t.Fatal("constructor must not touch the bus")
	}
	waits := new([]time.Duration)
	s.sleep = func(d time.Duration) { *waits = append(*waits, d) }
	m.queue(sgp40Words(0x0000, 0x0123, 0x4567))
	if err := s.Init(); err != nil {
		t.Fatal(err)
	}
	sgp40Expect(t, m, "init", sgp40Cmd(0x3682))
	*waits = nil
	return m, s, waits
}

var sgp40DefaultCmd = sgp40Cmd(0x260F, 0x8000, 0x6666)

func TestSGP40CRC(t *testing.T) {
	if SGP40CRC8([]byte{0xBE, 0xEF}) != 0x92 || SGP40CRC8([]byte{0x80, 0x00}) != 0xA2 ||
		SGP40CRC8([]byte{0x66, 0x66}) != 0x93 || SGP40CRC8([]byte{0x00, 0x00}) != 0x81 ||
		SGP40CRC8([]byte{0xFF, 0xFF}) != 0xAC {
		t.Fatal("crc8")
	}
	if _, err := NewSGP40Full(nil); err != ErrSGP40Argument {
		t.Fatal("nil connection must be rejected")
	}
}

func TestSGP40Read(t *testing.T) {
	m, s, waits := newSGP40(t)
	m.queue(sgp40Words(30000))
	r, err := s.Read()
	if err != nil || r.VOCRaw != 30000 || r.VOCIndex != 0 {
		t.Fatalf("read = %+v, %v", r, err)
	}
	sgp40Expect(t, m, "read", sgp40DefaultCmd)
	if len(*waits) != 1 || (*waits)[0] != 30*time.Millisecond {
		t.Fatalf("read waits %v", *waits)
	}
	bad := sgp40Words(30000)
	bad[2] ^= 0xFF
	m.queue(bad)
	if _, err := s.Read(); err != ErrSGP40CRC {
		t.Fatal("CRC error expected", err)
	}
	m.queue(sgp40Words(30000)[:2])
	if _, err := s.Read(); err == nil {
		t.Fatal("short read must fail")
	}
	m.failRead = true
	if _, err := s.Read(); err == nil {
		t.Fatal("bus error must propagate")
	}
}

func TestSGP40GasIndexAlgorithm(t *testing.T) {
	a := NewGasIndexAlgorithm()
	for i := 0; i < 46; i++ {
		if v := a.Process(30000); v != 0 {
			t.Fatalf("blackout sample %d = %d", i, v)
		}
	}
	for i := 0; i < 300; i++ {
		if v := a.Process(30000); v < 1 || v > 500 {
			t.Fatalf("index %d out of range", v)
		}
	}
	b := NewGasIndexAlgorithm()
	for i := 0; i < 1500; i++ {
		b.Process(30000)
	}
	steady := b.Process(30000)
	if steady < 50 || steady > 150 {
		t.Fatalf("steady state %d", steady)
	}
	drop := 0
	for i := 0; i < 120; i++ {
		drop = b.Process(25000)
	}
	if drop <= steady {
		t.Fatalf("a VOC event must raise the index (%d <= %d)", drop, steady)
	}
	b.Reset()
	if b.Process(30000) != 0 {
		t.Fatal("reset must restart the blackout")
	}
}

func TestSGP40Compensation(t *testing.T) {
	m, s, waits := newSGP40(t)
	m.queue(sgp40Words(31000))
	if v, err := s.ReadRaw(); err != nil || v != 31000 {
		t.Fatalf("ReadRaw = %d, %v", v, err)
	}
	sgp40Expect(t, m, "read_raw default", sgp40DefaultCmd)
	if (*waits)[0] != 30*time.Millisecond {
		t.Fatalf("waits %v", *waits)
	}
	cases := []struct {
		rh, t  float64
		rt, tt uint16
	}{{50, 25, 0x8000, 0x6666}, {100, 130, 0xFFFF, 0xFFFF}, {0, -45, 0, 0}, {150, 200, 0xFFFF, 0xFFFF}}
	for _, c := range cases {
		m.queue(sgp40Words(31000))
		if _, err := s.ReadRawCompensated(c.rh, c.t); err != nil {
			t.Fatal(err)
		}
		sgp40Expect(t, m, "compensated", sgp40Cmd(0x260F, c.rt, c.tt))
	}
	live := sgp40Cmd(0x260F, 29491, 25278)
	m.queue(sgp40Words(31000))
	s.ReadRawCompensated(45, 22.5)
	sgp40Expect(t, m, "live", live)

	s.SetCompensation(45, 22.5)
	m.queue(sgp40Words(31000), sgp40Words(31000), sgp40Words(31000))
	s.ReadRaw()
	s.Read()
	s.ReadVOCIndex()
	sgp40Expect(t, m, "stored", live, live, live)
	s.ClearCompensation()
	m.queue(sgp40Words(31000))
	s.ReadRaw()
	sgp40Expect(t, m, "cleared", sgp40DefaultCmd)

	// read_voc_index advances the algorithm once per call; reset restarts the blackout.
	s.ResetAlgorithm()
	for i := 0; i < 46; i++ {
		m.queue(sgp40Words(30000))
		if v, _ := s.ReadVOCIndex(); v != 0 {
			t.Fatalf("blackout %d: %d", i, v)
		}
	}
	m.queue(sgp40Words(30000))
	if v, _ := s.ReadVOCIndexCompensated(50, 25); v < 1 || v > 500 {
		t.Fatalf("index after blackout %d", v)
	}
	m.writes = nil
	s.ResetAlgorithm()
	m.queue(sgp40Words(30000))
	if v, _ := s.ReadVOCIndex(); v != 0 {
		t.Fatal("reset must restart the blackout")
	}
}

func TestSGP40Commands(t *testing.T) {
	m, s, waits := newSGP40(t)
	m.queue(sgp40Words(0xD400))
	if ok, err := s.SelfTest(); err != nil || !ok {
		t.Fatalf("SelfTest = %v, %v", ok, err)
	}
	sgp40Expect(t, m, "self test", sgp40Cmd(0x280E))
	if (*waits)[0] != 320*time.Millisecond {
		t.Fatalf("self test wait %v", *waits)
	}
	m.queue(sgp40Words(0x4B00))
	if ok, _ := s.SelfTest(); ok {
		t.Fatal("0x4B must fail")
	}
	m.queue(sgp40Words(0xD4FF))
	if ok, _ := s.SelfTest(); !ok {
		t.Fatal("second byte must be ignored")
	}
	m.writes = nil
	if err := s.HeaterOff(); err != nil {
		t.Fatal(err)
	}
	sgp40Expect(t, m, "heater off", sgp40Cmd(0x3615))

	m.queue(sgp40Words(0x0000, 0x0123, 0x4567))
	if v, _ := s.SerialNumber(); v != 0x000001234567 {
		t.Fatalf("serial %x", v)
	}
	m.queue(sgp40Words(0xFFFF, 0xFFFF, 0xFFFF))
	if v, _ := s.SerialNumber(); v != 1<<48-1 {
		t.Fatalf("serial %x", v)
	}
	m.writes = nil

	gc := &sgp40Mock{}
	if err := s.SoftReset(gc); err != nil {
		t.Fatal(err)
	}
	sgp40Expect(t, gc, "soft reset", []byte{0x06})
	if len(m.writes) != 0 {
		t.Fatal("soft reset must not write to the sensor connection")
	}
	if err := s.SoftReset(nil); err != ErrSGP40Argument {
		t.Fatal("nil general-call connection must be rejected")
	}

	m.queue(sgp40Words(0xBEEF))
	if v, err := s.ReadWord(0x3682); err != nil || v != 0xBEEF {
		t.Fatalf("ReadWord = %x, %v", v, err)
	}
	sgp40Expect(t, m, "read word", sgp40Cmd(0x3682))
	if err := s.WriteCommand(0x260F, []byte{0xBE, 0xEF}); err != nil {
		t.Fatal(err)
	}
	sgp40Expect(t, m, "write command", []byte{0x26, 0x0F, 0xBE, 0xEF, 0x92})
	if err := s.WriteCommand(0x3615, nil); err != nil {
		t.Fatal(err)
	}
	sgp40Expect(t, m, "write command no data", []byte{0x36, 0x15})
	if err := s.WriteCommand(0x260F, []byte{0x01}); err != ErrSGP40Argument {
		t.Fatal("odd data must be rejected")
	}
}
