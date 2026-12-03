package gas

import (
	"bytes"
	"encoding/binary"
	"errors"
	"math"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// sps30Mock is a plain-connection fake: writes are logged, reads pop a queue.
type sps30Mock struct {
	writes [][]byte
	reads  [][]byte
}

func (m *sps30Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}

func (m *sps30Mock) Read(n int) ([]byte, error) {
	if len(m.reads) == 0 {
		return make([]byte, n), nil
	}
	r := m.reads[0]
	m.reads = m.reads[1:]
	return r, nil
}

func (m *sps30Mock) WriteRead(data []byte, n int) ([]byte, error) { return nil, errors.New("unused") }
func (m *sps30Mock) Close() error                                 { return nil }
func (m *sps30Mock) Enable()                                      {}
func (m *sps30Mock) Disable()                                     {}
func (m *sps30Mock) IsEnabled() bool                              { return true }
func (m *sps30Mock) IntPin() connection.InputPin                  { return nil }
func (m *sps30Mock) EnPin() connection.OutputPin                  { return nil }

func (m *sps30Mock) queue(b ...[]byte) { m.reads = append(m.reads, b...) }

// sps30Words splits data into 2-byte words, each followed by its CRC.
func sps30Words(data ...byte) []byte {
	var out []byte
	for i := 0; i < len(data); i += 2 {
		out = append(out, data[i], data[i+1], SPS30CRC8(data[i:i+2]))
	}
	return out
}

func sps30Ptr(p uint16, data ...byte) []byte {
	return append([]byte{byte(p >> 8), byte(p)}, sps30Words(data...)...)
}

func sps30String(s string) []byte {
	b := make([]byte, 32)
	copy(b, s)
	return sps30Words(b...)
}

func sps30Expect(t *testing.T, m *sps30Mock, label string, want ...[]byte) {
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

var (
	sps30Values   = []float32{1.5, 2.25, 3.0, 4.75, 10.0, 12.5, 13.0, 13.5, 14.0, 0.5}
	sps30Ready    = sps30Words(0x00, 0x01)
	sps30NotReady = sps30Words(0x00, 0x00)
	sps30Start    = []byte{0x00, 0x10, 0x03, 0x00, 0xAC}
	sps30Article  = sps30String("00080000")
)

func sps30Measured() []byte {
	b := make([]byte, 40)
	for i, v := range sps30Values {
		binary.BigEndian.PutUint32(b[4*i:], math.Float32bits(v))
	}
	return sps30Words(b...)
}

// newSPS30 returns an initialised Full driver; sleeps are recorded in *waits.
func newSPS30(t *testing.T) (*sps30Mock, *SPS30Full, *[]time.Duration) {
	t.Helper()
	m := &sps30Mock{}
	s, err := NewSPS30Full(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 0 {
		t.Fatal("constructor must not touch the bus")
	}
	waits := new([]time.Duration)
	s.sleep = func(d time.Duration) { *waits = append(*waits, d) }
	m.queue(sps30Article)
	if err := s.Init(); err != nil {
		t.Fatal(err)
	}
	sps30Expect(t, m, "init", sps30Ptr(0xD025), sps30Start)
	if len(*waits) != 1 || (*waits)[0] != 20*time.Millisecond {
		t.Fatalf("init waits %v", *waits)
	}
	*waits = nil
	return m, s, waits
}

func TestSPS30CRC(t *testing.T) {
	if SPS30CRC8([]byte{0xBE, 0xEF}) != 0x92 || SPS30CRC8([]byte{0x03, 0x00}) != 0xAC ||
		SPS30CRC8([]byte{0x00, 0x00}) != 0x81 {
		t.Fatal("CRC mismatch")
	}
}

func TestSPS30NilConnection(t *testing.T) {
	if _, err := NewSPS30Minimal(nil); !errors.Is(err, ErrSPS30Argument) {
		t.Fatal("nil connection accepted")
	}
}

func TestSPS30InitCRCError(t *testing.T) {
	m := &sps30Mock{}
	s, _ := NewSPS30Minimal(m)
	bad := append([]byte(nil), sps30Article...)
	bad[2] ^= 0xFF
	m.queue(bad)
	if err := s.Init(); !errors.Is(err, ErrSPS30CRC) {
		t.Fatalf("got %v", err)
	}
}

func TestSPS30Read(t *testing.T) {
	m, s, waits := newSPS30(t)
	m.queue(sps30Ready, sps30Measured())
	r, err := s.Read()
	if err != nil {
		t.Fatal(err)
	}
	sps30Expect(t, m, "read", sps30Ptr(0x0202), sps30Ptr(0x0300))
	if r != (SPS30Mass{PM1_0: 1.5, PM2_5: 2.25, PM4_0: 3.0, PM10: 4.75}) || len(*waits) != 0 {
		t.Fatalf("read %+v waits %v", r, *waits)
	}

	m.queue(sps30NotReady, sps30NotReady, sps30Ready, sps30Measured())
	if _, err := s.Read(); err != nil {
		t.Fatal(err)
	}
	sps30Expect(t, m, "poll", sps30Ptr(0x0202), sps30Ptr(0x0202), sps30Ptr(0x0202), sps30Ptr(0x0300))
	if len(*waits) != 2 || (*waits)[0] != 100*time.Millisecond {
		t.Fatalf("poll waits %v", *waits)
	}

	*waits = nil
	for i := 0; i < 40; i++ {
		m.queue(sps30NotReady)
	}
	if _, err := s.Read(); !errors.Is(err, ErrSPS30Timeout) {
		t.Fatalf("timeout: %v", err)
	}
	var total time.Duration
	for _, w := range *waits {
		total += w
	}
	if total != 4*time.Second {
		t.Fatalf("timeout total %v", total)
	}

	bad := sps30Measured()
	bad[58] ^= 0x01
	m.queue(sps30Ready, bad)
	if _, err := s.Read(); !errors.Is(err, ErrSPS30CRC) {
		t.Fatalf("crc: %v", err)
	}
	m.queue(sps30Ready, sps30Measured()[:30])
	if _, err := s.Read(); err == nil {
		t.Fatal("short read accepted")
	}
}

func TestSPS30ReadAll(t *testing.T) {
	m, s, _ := newSPS30(t)
	m.queue(sps30Ready, sps30Measured())
	a, err := s.ReadAll()
	want := SPS30Measurement{
		SPS30Mass:                SPS30Mass{1.5, 2.25, 3.0, 4.75},
		SPS30NumberConcentration: SPS30NumberConcentration{10.0, 12.5, 13.0, 13.5, 14.0},
		TypicalSizeUM:            0.5,
	}
	if err != nil || a != want {
		t.Fatalf("readAll %+v %v", a, err)
	}
	m.queue(sps30Ready, sps30Measured())
	n, err := s.ReadNumberConcentration()
	if err != nil || n != want.SPS30NumberConcentration {
		t.Fatalf("number %+v %v", n, err)
	}
}

func TestSPS30DataReady(t *testing.T) {
	m, s, _ := newSPS30(t)
	m.queue(sps30Ready, sps30NotReady, sps30Words(0x01, 0x00))
	r1, _ := s.DataReady()
	r2, _ := s.DataReady()
	r3, _ := s.DataReady()
	if !r1 || r2 || r3 {
		t.Fatalf("data ready %v %v %v", r1, r2, r3)
	}
	sps30Expect(t, m, "data ready", sps30Ptr(0x0202), sps30Ptr(0x0202), sps30Ptr(0x0202))
}

func TestSPS30StartStop(t *testing.T) {
	m, s, waits := newSPS30(t)
	if s.Stop() != nil || s.Start() != nil {
		t.Fatal("error")
	}
	sps30Expect(t, m, "stop/start", sps30Ptr(0x0104), sps30Start)
	if len(*waits) != 2 || (*waits)[1] != 20*time.Millisecond {
		t.Fatalf("waits %v", *waits)
	}
}

func TestSPS30CleaningInterval(t *testing.T) {
	m, s, _ := newSPS30(t)
	if s.SetCleaningInterval(345600) != nil || s.SetCleaningInterval(0xFFFFFFFF) != nil || s.SetCleaningInterval(0) != nil {
		t.Fatal("error")
	}
	sps30Expect(t, m, "set interval", sps30Ptr(0x8004, 0x00, 0x05, 0x46, 0x00),
		sps30Ptr(0x8004, 0xFF, 0xFF, 0xFF, 0xFF), sps30Ptr(0x8004, 0, 0, 0, 0))
	m.queue(sps30Words(0x00, 0x09, 0x3A, 0x80), sps30Words(0xFF, 0xFF, 0xFF, 0xFF))
	v1, _ := s.GetCleaningInterval()
	v2, _ := s.GetCleaningInterval()
	if v1 != 604800 || v2 != 0xFFFFFFFF {
		t.Fatalf("intervals %d %d", v1, v2)
	}
	sps30Expect(t, m, "get interval", sps30Ptr(0x8004), sps30Ptr(0x8004))
}

func TestSPS30FanCleaningAndReset(t *testing.T) {
	m, s, waits := newSPS30(t)
	if s.StartFanCleaning() != nil || s.Reset() != nil {
		t.Fatal("error")
	}
	sps30Expect(t, m, "clean/reset", sps30Ptr(0x5607), sps30Ptr(0xD304))
	if len(*waits) != 2 || (*waits)[0] != 10*time.Second || (*waits)[1] != 100*time.Millisecond {
		t.Fatalf("waits %v", *waits)
	}
}

func TestSPS30Identity(t *testing.T) {
	m, s, _ := newSPS30(t)
	m.queue(sps30Article, sps30String("AB12CD34EF56GH78"), sps30Words(bytes.Repeat([]byte("X"), 32)...))
	a, _ := s.ArticleCode()
	sn, _ := s.SerialNumber()
	full, _ := s.SerialNumber()
	if a != "00080000" || sn != "AB12CD34EF56GH78" || full != string(bytes.Repeat([]byte("X"), 32)) {
		t.Fatalf("identity %q %q %q", a, sn, full)
	}
	sps30Expect(t, m, "identity", sps30Ptr(0xD025), sps30Ptr(0xD033), sps30Ptr(0xD033))
}

func TestSPS30Raw(t *testing.T) {
	m, s, _ := newSPS30(t)
	m.queue(sps30Words(0xBE, 0xEF))
	w, err := s.ReadWord(0x0202)
	if err != nil || !bytes.Equal(w, []byte{0xBE, 0xEF}) {
		t.Fatalf("read word % X %v", w, err)
	}
	m.queue([]byte{0xBE, 0xEF, 0x00})
	if _, err := s.ReadWord(0x0202); !errors.Is(err, ErrSPS30CRC) {
		t.Fatal("bad CRC accepted")
	}
	if s.WriteCommand(0x0010, []byte{0x03, 0x00}) != nil || s.WriteCommand(0x0104, nil) != nil {
		t.Fatal("error")
	}
	if !errors.Is(s.WriteCommand(0x0010, []byte{0x03}), ErrSPS30Argument) {
		t.Fatal("odd data accepted")
	}
	sps30Expect(t, m, "raw", sps30Ptr(0x0202), sps30Ptr(0x0202), sps30Start, []byte{0x01, 0x04})
}
