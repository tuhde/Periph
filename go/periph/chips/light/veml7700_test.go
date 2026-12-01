package light

import (
	"bytes"
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// veml7700Mock keeps one 16-bit word per command code (low byte first on the
// bus). With lux > 0 it returns an ALS count proportional to gain × integration time.
type veml7700Mock struct {
	words  map[uint8]uint16
	writes [][]byte
	lux    float32
}

func newVEML7700Mock() *veml7700Mock {
	return &veml7700Mock{words: map[uint8]uint16{0x00: 0x0001, 0x07: 0xC481}}
}

func (m *veml7700Mock) ReadReg(reg uint32, length int) ([]byte, error) {
	m.writes = append(m.writes, []byte{byte(reg)})
	if reg == 0x04 && m.lux > 0 {
		conf := m.words[0x00]
		gain := veml7700Gains[(conf>>11)&3]
		it := map[uint16]uint16{12: 25, 8: 50, 0: 100, 1: 200, 2: 400, 3: 800}[(conf>>6)&15]
		counts := m.lux / VEML7700Resolution(gain, it)
		if counts > 65535 {
			counts = 65535
		}
		m.words[0x04] = uint16(counts)
	}
	w := m.words[uint8(reg)]
	return []byte{byte(w), byte(w >> 8)}[:length], nil
}

func (m *veml7700Mock) WriteReg(reg uint32, data []byte) error {
	m.writes = append(m.writes, append([]byte{byte(reg)}, data...))
	m.words[uint8(reg)] = uint16(data[0]) | uint16(data[1])<<8
	return nil
}

func (m *veml7700Mock) Write(data []byte) error                   { return nil }
func (m *veml7700Mock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *veml7700Mock) WriteRead(d []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *veml7700Mock) Close() error                              { return nil }
func (m *veml7700Mock) Enable()                                   {}
func (m *veml7700Mock) Disable()                                  {}
func (m *veml7700Mock) IsEnabled() bool                           { return true }
func (m *veml7700Mock) IntPin() connection.InputPin               { return nil }
func (m *veml7700Mock) EnPin() connection.OutputPin               { return nil }

var _ connection.RegisterConnection = (*veml7700Mock)(nil)

func veml7700Fresh(t *testing.T, m *veml7700Mock) *VEML7700Full {
	t.Helper()
	veml7700WaitScale = 0
	d, err := NewVEML7700Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return d
}

func veml7700Near(a, b, eps float32) bool {
	return math.Abs(float64(a-b)) <= float64(eps)*math.Max(1, math.Abs(float64(b)))
}

func veml7700Conf(t *testing.T, m *veml7700Mock, want uint16, label string) {
	t.Helper()
	if got := m.words[0x00]; got != want {
		t.Errorf("%s: ALS_CONF_0 = 0x%04X, want 0x%04X", label, got, want)
	}
}

func TestVEML7700Init(t *testing.T) {
	m := newVEML7700Mock()
	m.words[0x03] = 0x0007
	veml7700Fresh(t, m)
	if !bytes.Equal(m.writes[0], []byte{0x07}) || !bytes.Equal(m.writes[1], []byte{0x00, 0x00, 0x00}) ||
		!bytes.Equal(m.writes[2], []byte{0x03, 0x00, 0x00}) {
		t.Errorf("init writes = %v", m.writes)
	}
	opt := newVEML7700Mock()
	opt.words[0x07] = 0xD481
	veml7700Fresh(t, opt)
	bad := newVEML7700Mock()
	bad.words[0x07] = 0x0026
	if _, err := NewVEML7700Minimal(bad); !errors.Is(err, ErrVEML7700ID) {
		t.Errorf("bad ID: err = %v", err)
	}
}

func TestVEML7700LuxAndResolution(t *testing.T) {
	m := newVEML7700Mock()
	m.words[0x04] = 1000
	d := veml7700Fresh(t, m)
	if lux, _ := d.ReadLux(); !veml7700Near(lux, 67.2, 1e-4) {
		t.Errorf("ReadLux = %v", lux)
	}
	for _, c := range []struct {
		gain float32
		it   uint16
		want float32
	}{{2, 800, 0.0042}, {2, 100, 0.0336}, {1, 100, 0.0672}, {0.125, 25, 2.1504}} {
		if got := VEML7700Resolution(c.gain, c.it); !veml7700Near(got, c.want, 1e-4) {
			t.Errorf("resolution(%v, %v) = %v", c.gain, c.it, got)
		}
	}
}

func TestVEML7700Channels(t *testing.T) {
	m := newVEML7700Mock()
	m.words[0x04], m.words[0x05] = 0xABCD, 0x1357
	d := veml7700Fresh(t, m)
	raw, _ := d.ReadRaw()
	white, _ := d.ReadWhite()
	id, _ := d.ReadID()
	if raw != 0xABCD || white != 0x1357 || id != 0xC481 {
		t.Errorf("raw 0x%04X white 0x%04X id 0x%04X", raw, white, id)
	}
}

func TestVEML7700GainAndIntegrationTime(t *testing.T) {
	m := newVEML7700Mock()
	m.words[0x04] = 1000
	d := veml7700Fresh(t, m)
	_ = d.SetPersistence(8)
	_ = d.EnableThresholdFlags(true)
	for _, c := range []struct {
		gain float32
		code uint16
	}{{2, 1}, {0.125, 2}, {0.25, 3}, {1, 0}} {
		if err := d.SetGain(c.gain); err != nil || d.GetGain() != c.gain {
			t.Errorf("SetGain(%v): %v", c.gain, err)
		}
		veml7700Conf(t, m, c.code<<11|0x0032, "gain")
	}
	for _, c := range []struct{ ms, code uint16 }{{25, 12}, {50, 8}, {200, 1}, {400, 2}, {800, 3}, {100, 0}} {
		if err := d.SetIntegrationTime(c.ms); err != nil || d.GetIntegrationTime() != c.ms {
			t.Errorf("SetIntegrationTime(%v): %v", c.ms, err)
		}
		veml7700Conf(t, m, c.code<<6|0x0032, "integration time")
	}
	_ = d.SetGain(2)
	_ = d.SetIntegrationTime(800)
	veml7700Conf(t, m, 0x08F2, "combined")
	if lux, _ := d.ReadLux(); !veml7700Near(d.Resolution(), 0.0042, 1e-4) || !veml7700Near(lux, 4.2, 1e-4) {
		t.Errorf("resolution %v lux %v", d.Resolution(), lux)
	}
	if !errors.Is(d.SetGain(4), ErrVEML7700Argument) || !errors.Is(d.SetIntegrationTime(150), ErrVEML7700Argument) {
		t.Error("invalid gain/integration time accepted")
	}
	veml7700Conf(t, m, 0x08F2, "invalid kept")
}

func TestVEML7700PersistenceFlagsPower(t *testing.T) {
	m := newVEML7700Mock()
	d := veml7700Fresh(t, m)
	_ = d.SetGain(0.25)
	for _, c := range []struct {
		count uint8
		code  uint16
	}{{2, 1}, {4, 2}, {8, 3}, {1, 0}} {
		_ = d.SetPersistence(c.count)
		veml7700Conf(t, m, 0x1800|c.code<<4, "persistence")
	}
	if !errors.Is(d.SetPersistence(3), ErrVEML7700Argument) {
		t.Error("persistence 3 accepted")
	}
	_ = d.EnableThresholdFlags(true)
	veml7700Conf(t, m, 0x1802, "int_en on")
	_ = d.Shutdown()
	veml7700Conf(t, m, 0x1803, "shutdown")
	_ = d.Wake()
	veml7700Conf(t, m, 0x1802, "wake")
	_ = d.EnableThresholdFlags(false)
	veml7700Conf(t, m, 0x1800, "int_en off")
	for mode := uint8(1); mode <= 4; mode++ {
		_ = d.SetPowerSaving(mode, true)
		if got := m.words[0x03]; got != uint16(mode-1)<<1|1 {
			t.Errorf("power saving %d = 0x%04X", mode, got)
		}
	}
	_ = d.SetPowerSaving(3, false)
	if m.words[0x03] != 0x0004 {
		t.Errorf("power saving disabled = 0x%04X", m.words[0x03])
	}
	if !errors.Is(d.SetPowerSaving(0, true), ErrVEML7700Argument) || !errors.Is(d.SetPowerSaving(5, true), ErrVEML7700Argument) {
		t.Error("invalid power-saving mode accepted")
	}

	_ = d.SetThresholds(0x0102, 0xFEDC)
	if m.words[0x02] != 0x0102 || m.words[0x01] != 0xFEDC {
		t.Errorf("thresholds WL 0x%04X WH 0x%04X", m.words[0x02], m.words[0x01])
	}
	if low, high, _ := d.GetThresholds(); low != 0x0102 || high != 0xFEDC {
		t.Errorf("GetThresholds = %v, %v", low, high)
	}
	m.words[0x06] = 0xFFFF
	if f, _ := d.ReadInterruptFlags(); f != 0xC000 {
		t.Errorf("flags = 0x%04X", f)
	}
}

func TestVEML7700AutoRange(t *testing.T) {
	for _, c := range []struct {
		lux  float32
		gain float32
		it   uint16
	}{{1000, 1, 100}, {10, 2, 400}, {30000, 0.25, 25}, {0.001, 2, 800}, {500000, 0.125, 25}} {
		m := newVEML7700Mock()
		m.lux = c.lux
		d := veml7700Fresh(t, m)
		lux, err := d.AutoRange()
		if err != nil || d.GetGain() != c.gain || d.GetIntegrationTime() != c.it {
			t.Errorf("%v lx: gain %v, %v ms, err %v", c.lux, d.GetGain(), d.GetIntegrationTime(), err)
		}
		if c.lux >= 10 && c.lux < 100000 && !veml7700Near(lux, c.lux, 1e-3) {
			t.Errorf("%v lx: AutoRange = %v", c.lux, lux)
		}
	}
}
