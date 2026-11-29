package comms

import (
	"bytes"
	"errors"
	"math"
	"testing"
)

// Reuses mockConnection from rda5807m_test.go (same package).

// Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
var (
	teaInit   = []byte{0x2F, 0xCA, 0x50, 0x1E, 0x00}
	teaInitUp = []byte{0x2F, 0xCA, teaSUD | 0x50, 0x1E, 0x00}
)

func teaStatus(pll uint16, rf, blf, stereo bool, ifCount, level uint8) []byte {
	b := []byte{byte(pll>>8) & 0x3F, byte(pll), ifCount, level << 4, 0}
	if rf {
		b[0] |= teaRF
	}
	if blf {
		b[0] |= teaBLF
	}
	if stereo {
		b[2] |= teaSTEREO
	}
	return b
}

func teaOK(pll uint16) []byte { return teaStatus(pll, true, false, false, 0x37, 0) }

func teaWithPll(w []byte, pll uint16) []byte {
	o := append([]byte(nil), w...)
	o[0] = o[0]&0xC0 | byte(pll>>8)
	o[1] = byte(pll)
	return o
}

func newTEA(t *testing.T) (*mockConnection, *TEA5767Full) {
	t.Helper()
	m := newMockConnection()
	m.queueRead(teaOK(0x2FCA))
	d, err := NewTEA5767Full(m, 100.0)
	if err != nil {
		t.Fatal(err)
	}
	return m, d
}

func teaLast(m *mockConnection) []byte { return m.writes[len(m.writes)-1] }

func near(a, b float64) bool { return math.Abs(a-b) < 1e-9 }

func TestTEA5767PllConversion(t *testing.T) {
	cases := []struct {
		f     float64
		high  bool
		clock uint8
		n     uint16
	}{
		{100.0, true, TEA5767Clock32K, 12234},
		{87.5, true, TEA5767Clock32K, 10709},
		{100.1, true, TEA5767Clock32K, 12247},
		{100.0, true, TEA5767Clock13M, 8018},
		{100.0, false, TEA5767Clock32K, 12180},
	}
	for _, c := range cases {
		if n := teaFreqToPll(c.f, c.high, c.clock); n != c.n {
			t.Errorf("teaFreqToPll(%v,%v,%v) = %d, want %d", c.f, c.high, c.clock, n, c.n)
		}
		if f := teaPllToFreq(c.n, c.high, c.clock); math.Abs(f-c.f) > 1e-9 {
			t.Errorf("teaPllToFreq(%d) = %v, want %v", c.n, f, c.f)
		}
	}
}

func TestTEA5767Init(t *testing.T) {
	m, d := newTEA(t)
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], teaInit) {
		t.Fatalf("init writes = %x", m.writes)
	}
	m.queueRead(teaOK(12369))
	if f, _ := d.Frequency(); !near(f, 101.1) {
		t.Errorf("Frequency = %v", f)
	}
	if _, err := NewTEA5767Minimal(newMockConnection(), 75.0); !errors.Is(err, ErrTEA5767InvalidArgument) {
		t.Errorf("out-of-range init err = %v", err)
	}
}

func TestTEA5767SetFrequency(t *testing.T) {
	m, d := newTEA(t)
	m.queueRead(teaOK(10709))
	if err := d.SetFrequency(87.5); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(teaLast(m), teaWithPll(teaInit, 10709)) {
		t.Errorf("write = %x", teaLast(m))
	}
	n := len(m.writes)
	if err := d.SetFrequency(110.0); !errors.Is(err, ErrTEA5767InvalidArgument) || len(m.writes) != n {
		t.Errorf("range check err = %v", err)
	}
}

func TestTEA5767Mute(t *testing.T) {
	m, d := newTEA(t)
	_ = d.Mute(true)
	if !bytes.Equal(teaLast(m), []byte{0x2F | teaMUTE, 0xCA, 0x50, 0x1E, 0x00}) {
		t.Errorf("mute write = %x", teaLast(m))
	}
	_ = d.Mute(false)
	if !bytes.Equal(teaLast(m), teaInit) {
		t.Errorf("unmute write = %x", teaLast(m))
	}
}

func TestTEA5767SeekUp(t *testing.T) {
	m, d := newTEA(t)
	m.queueRead(teaOK(12369))
	m.queueRead(teaOK(12369))
	f, err := d.Seek(true)
	if err != nil || f == nil || !near(*f, 101.1) {
		t.Fatalf("Seek = %v, %v", f, err)
	}
	start := uint16(12247) // 100.1 MHz
	want := []byte{teaSM | teaMUTE | byte(start>>8), byte(start), teaSUD | 0x50, 0x1E, 0x00}
	if !bytes.Equal(m.writes[1], want) {
		t.Errorf("search write = %x, want %x", m.writes[1], want)
	}
	if !bytes.Equal(m.writes[2], teaWithPll(teaInitUp, 12369)) {
		t.Errorf("clear-SM write = %x", m.writes[2])
	}
}

func TestTEA5767SeekDown(t *testing.T) {
	m, d := newTEA(t)
	m.queueRead(teaOK(12369))
	m.queueRead(teaOK(12369))
	_, _ = d.Seek(false)
	start := uint16(12222) // 99.9 MHz
	want := []byte{teaSM | teaMUTE | byte(start>>8), byte(start), 0x50, 0x1E, 0x00}
	if !bytes.Equal(m.writes[1], want) {
		t.Errorf("search write = %x, want %x", m.writes[1], want)
	}
}

func TestTEA5767SeekBandLimit(t *testing.T) {
	m, d := newTEA(t)
	m.queueRead(teaStatus(13211, true, true, false, 0x37, 0))
	m.queueRead(teaOK(0x2FCA))
	f, err := d.Seek(true)
	if err != nil || f != nil {
		t.Fatalf("Seek = %v, %v", f, err)
	}
	if !bytes.Equal(teaLast(m), teaInitUp) {
		t.Errorf("retune write = %x", teaLast(m))
	}
}

func TestTEA5767SeekKeepsMute(t *testing.T) {
	m, d := newTEA(t)
	_ = d.Mute(true)
	m.queueRead(teaOK(12369))
	m.queueRead(teaOK(12369))
	_, _ = d.Seek(true)
	if teaLast(m)[0]&teaMUTE == 0 {
		t.Error("mute lost after seek")
	}
}

func TestTEA5767Configure(t *testing.T) {
	m, d := newTEA(t)
	m.queueRead(teaOK(8018))
	if err := d.Configure(TEA5767BandUSEurope, TEA5767Clock13M, true, TEA5767DeEmphasis50us, TEA5767SSLMid); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(teaLast(m), []byte{8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, 0x00}) {
		t.Errorf("13 MHz write = %x", teaLast(m))
	}
	m.queueRead(teaOK(8018))
	if f, _ := d.Frequency(); f != 100.0 {
		t.Errorf("13 MHz Frequency = %v", f)
	}
	m.queueRead(teaOK(8018))
	_ = d.Configure(TEA5767BandUSEurope, TEA5767Clock6M5, true, TEA5767DeEmphasis50us, TEA5767SSLMid)
	if !bytes.Equal(teaLast(m), []byte{8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, teaPLLREF}) {
		t.Errorf("6.5 MHz write = %x", teaLast(m))
	}

	m, d = newTEA(t)
	m.queueRead(teaOK(12180))
	_ = d.Configure(TEA5767BandJapan, TEA5767Clock32K, false, TEA5767DeEmphasis75us, TEA5767SSLHigh)
	if !bytes.Equal(teaLast(m), []byte{12180 >> 8, 12180 & 0xFF, 0x60, 0x1E | teaBL, teaDTC}) {
		t.Errorf("low-side write = %x", teaLast(m))
	}
	m.queueRead(teaOK(12180))
	if f, _ := d.Frequency(); f != 100.0 {
		t.Errorf("low-side Frequency = %v", f)
	}
	n := len(m.writes)
	if err := d.Configure(0, 0, true, 0, 0); !errors.Is(err, ErrTEA5767InvalidArgument) || len(m.writes) != n {
		t.Errorf("range check err = %v", err)
	}
}

func TestTEA5767AudioSetters(t *testing.T) {
	m, d := newTEA(t)
	w := append([]byte(nil), teaInit...)
	step := func(name string, err error) {
		if err != nil || !bytes.Equal(teaLast(m), w) {
			t.Errorf("%s: write = %x, want %x (err %v)", name, teaLast(m), w, err)
		}
	}
	w[2] |= teaMS
	step("SetMono", d.SetMono(true))
	w[2] |= teaML
	step("SetChannelMute left", d.SetChannelMute(true, false))
	w[2] = w[2]&^teaML | teaMR
	step("SetChannelMute right", d.SetChannelMute(false, true))
	w[3] &^= teaSMUTE
	step("SetSoftMute", d.SetSoftMute(false))
	w[3] &^= teaHCC
	step("SetHighCutControl", d.SetHighCutControl(false))
	w[3] &^= teaSNC
	step("SetStereoNoiseCancel", d.SetStereoNoiseCancel(false))
}

func TestTEA5767PortsAndStandby(t *testing.T) {
	m, d := newTEA(t)
	_ = d.SetPort(1, true)
	if !bytes.Equal(teaLast(m), []byte{0x2F, 0xCA, 0x51, 0x1E, 0x00}) {
		t.Errorf("port 1 write = %x", teaLast(m))
	}
	_ = d.SetPort(2, true)
	if !bytes.Equal(teaLast(m), []byte{0x2F, 0xCA, 0x51, 0x9E, 0x00}) {
		t.Errorf("port 2 write = %x", teaLast(m))
	}
	_ = d.SetSearchIndicator(true)
	if !bytes.Equal(teaLast(m), []byte{0x2F, 0xCA, 0x51, 0x9F, 0x00}) {
		t.Errorf("indicator write = %x", teaLast(m))
	}
	if err := d.SetPort(3, true); !errors.Is(err, ErrTEA5767InvalidArgument) {
		t.Errorf("port range err = %v", err)
	}

	m, d = newTEA(t)
	_ = d.Standby(true)
	if !bytes.Equal(teaLast(m), []byte{0x2F, 0xCA, 0x50, 0x1E | teaSTBY, 0x00}) {
		t.Errorf("standby write = %x", teaLast(m))
	}
	m.queueRead(teaOK(0x2FCA))
	_ = d.Standby(false)
	if !bytes.Equal(teaLast(m), teaInit) {
		t.Errorf("wake write = %x", teaLast(m))
	}
}

func TestTEA5767Status(t *testing.T) {
	m, d := newTEA(t)
	m.queueRead(teaStatus(0x2FCA, false, false, false, 0x37, 0))
	if r, _ := d.IsReady(); r {
		t.Error("IsReady should be false")
	}
	m.queueRead(teaStatus(0x2FCA, true, true, false, 0x37, 0))
	if b, _ := d.BandLimitReached(); !b {
		t.Error("BandLimitReached should be true")
	}
	m.queueRead(teaStatus(0x2FCA, true, false, true, 0x37, 0))
	if s, _ := d.IsStereo(); !s {
		t.Error("IsStereo should be true")
	}
	m.queueRead(teaStatus(0x2FCA, true, false, false, 0x37, 11))
	if l, _ := d.SignalLevel(); l != 11 {
		t.Errorf("SignalLevel = %d", l)
	}
	m.queueRead(teaStatus(0x2FCA, true, false, false, 0x36, 0))
	if c, _ := d.IFCounter(); c != 0x36 {
		t.Errorf("IFCounter = %#x", c)
	}
	m.queueRead(teaStatus(12369, true, false, true, 0x38, 9))
	s, _ := d.ReadStatus()
	if !near(s.FrequencyMhz, 101.1) || !s.Ready || s.BandLimit || !s.Stereo || s.SignalLevel != 9 || s.IFCounter != 0x38 {
		t.Errorf("ReadStatus = %+v", s)
	}
}
