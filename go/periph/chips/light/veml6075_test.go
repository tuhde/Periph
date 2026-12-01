package light

import (
	"bytes"
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// veml6075Mock keeps one 16-bit word per command code (low byte first on the bus).
type veml6075Mock struct {
	words  map[uint8]uint16
	writes [][]byte
}

func newVEML6075Mock() *veml6075Mock {
	return &veml6075Mock{words: map[uint8]uint16{0x0C: 0x0026}}
}

func (m *veml6075Mock) ReadReg(reg uint32, length int) ([]byte, error) {
	m.writes = append(m.writes, []byte{byte(reg)})
	w := m.words[uint8(reg)]
	return []byte{byte(w), byte(w >> 8)}[:length], nil
}

func (m *veml6075Mock) WriteReg(reg uint32, data []byte) error {
	m.writes = append(m.writes, append([]byte{byte(reg)}, data...))
	m.words[uint8(reg)] = uint16(data[0]) | uint16(data[1])<<8
	return nil
}

func (m *veml6075Mock) Write(data []byte) error                   { return nil }
func (m *veml6075Mock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *veml6075Mock) WriteRead(d []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *veml6075Mock) Close() error                              { return nil }
func (m *veml6075Mock) Enable()                                   {}
func (m *veml6075Mock) Disable()                                  {}
func (m *veml6075Mock) IsEnabled() bool                           { return true }
func (m *veml6075Mock) IntPin() connection.InputPin               { return nil }
func (m *veml6075Mock) EnPin() connection.OutputPin               { return nil }

var _ connection.RegisterConnection = (*veml6075Mock)(nil)

func veml6075Fresh(t *testing.T) (*veml6075Mock, *VEML6075Full) {
	t.Helper()
	veml6075WaitScale = 0
	m := newVEML6075Mock()
	d, err := NewVEML6075Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return m, d
}

func veml6075SetData(m *veml6075Mock) {
	m.words[0x07], m.words[0x09], m.words[0x0A], m.words[0x0B] = 1000, 800, 100, 50
}

func veml6075Near(a, b float32) bool {
	return math.Abs(float64(a-b)) <= 1e-4*math.Max(1, math.Abs(float64(b)))
}

func veml6075Expected() float32 {
	uvaComp := float32(1000) - 2.22*100 - 1.33*50
	uvbComp := float32(800) - 2.95*100 - 1.74*50
	return (uvaComp*0.001461 + uvbComp*0.002591) / 2
}

func veml6075Conf(t *testing.T, m *veml6075Mock, want uint16, label string) {
	t.Helper()
	if got := m.words[0x00]; got != want {
		t.Errorf("%s: UV_CONF = 0x%04X, want 0x%04X", label, got, want)
	}
}

func TestVEML6075Init(t *testing.T) {
	m, _ := veml6075Fresh(t)
	if !bytes.Equal(m.writes[0], []byte{0x0C}) || !bytes.Equal(m.writes[1], []byte{0x00, 0x10, 0x00}) {
		t.Errorf("init transfers = %v", m.writes)
	}
	masked := newVEML6075Mock()
	masked.words[0x0C] = 0x1026
	if _, err := NewVEML6075Minimal(masked); err != nil {
		t.Errorf("masked ID rejected: %v", err)
	}
	bad := newVEML6075Mock()
	bad.words[0x0C] = 0x0086
	if _, err := NewVEML6075Minimal(bad); !errors.Is(err, ErrVEML6075ID) {
		t.Errorf("bad ID: err = %v", err)
	}
}

func TestVEML6075ReadAndUVIndex(t *testing.T) {
	m, d := veml6075Fresh(t)
	veml6075SetData(m)
	r, err := d.Read()
	if err != nil || r.UVA != 1000 || r.UVB != 800 || !veml6075Near(r.UVIndex, veml6075Expected()) {
		t.Errorf("Read = %+v, %v", r, err)
	}
	if v, _ := d.ReadUVIndex(); !veml6075Near(v, veml6075Expected()) {
		t.Errorf("ReadUVIndex = %v", v)
	}
	if a, _ := d.ReadUVA(); a != 1000 {
		t.Errorf("ReadUVA = %d", a)
	}
	if b, _ := d.ReadUVB(); b != 800 {
		t.Errorf("ReadUVB = %d", b)
	}
	if c1, c2, _ := d.ReadComp(); c1 != 100 || c2 != 50 {
		t.Errorf("ReadComp = %d, %d", c1, c2)
	}
	if all, _ := d.ReadAll(); all != (VEML6075Channels{1000, 800, 100, 50}) {
		t.Errorf("ReadAll = %+v", all)
	}
	m.words[0x07] = 0x1234
	if a, _ := d.ReadUVA(); a != 0x1234 {
		t.Errorf("low byte first: 0x%04X", a)
	}
	m.words[0x07] = 1000
	_ = d.SetIntegrationTime(200)
	if v, _ := d.ReadUVIndex(); !veml6075Near(v, veml6075Expected()/2) {
		t.Errorf("UV index at 200 ms = %v", v)
	}
	_ = d.SetIntegrationTime(100)
	d.SetCompensationCoefficients(1, 2, 3, 4, 0.01, 0.02)
	custom := float32((1000-100-100)*0.01+(800-300-200)*0.02) / 2
	if v, _ := d.ReadUVIndex(); !veml6075Near(v, custom) {
		t.Errorf("custom coefficients = %v, want %v", v, custom)
	}
}

func TestVEML6075Irradiance(t *testing.T) {
	m, d := veml6075Fresh(t)
	m.words[0x07], m.words[0x09] = 930, 2100
	if v, _ := d.ReadUVAIrradiance(); !veml6075Near(v, 930/(0.93*2)*0.01) {
		t.Errorf("UVA irradiance = %v", v)
	}
	if v, _ := d.ReadUVBIrradiance(); !veml6075Near(v, 2100/(2.1*2)*0.01) {
		t.Errorf("UVB irradiance = %v", v)
	}
	_ = d.SetIntegrationTime(50)
	if v, _ := d.ReadUVAIrradiance(); !veml6075Near(v, 10) {
		t.Errorf("UVA irradiance at 50 ms = %v", v)
	}
}

func TestVEML6075ConfFields(t *testing.T) {
	m, d := veml6075Fresh(t)
	m.words[0x00] = 0x0B
	_ = d.SetIntegrationTime(800)
	veml6075Conf(t, m, 0x4B, "it 800")
	if ms, _ := d.GetIntegrationTime(); ms != 800 {
		t.Errorf("GetIntegrationTime = %d", ms)
	}
	_ = d.SetIntegrationTime(50)
	veml6075Conf(t, m, 0x0B, "it 50")
	if err := d.SetIntegrationTime(150); !errors.Is(err, ErrVEML6075Argument) {
		t.Errorf("invalid IT: %v", err)
	}
	m.words[0x00] = 0x50
	if _, err := d.GetIntegrationTime(); !errors.Is(err, ErrVEML6075ReservedIT) {
		t.Errorf("reserved IT: %v", err)
	}

	m.words[0x00] = 0x33
	_ = d.SetHighDynamic(true)
	veml6075Conf(t, m, 0x3B, "hd on")
	_ = d.SetHighDynamic(false)
	veml6075Conf(t, m, 0x33, "hd off")
	_ = d.PowerOn()
	veml6075Conf(t, m, 0x32, "power on")
	_ = d.Shutdown()
	veml6075Conf(t, m, 0x33, "shutdown")
	_ = d.SetActiveForce(false)
	veml6075Conf(t, m, 0x31, "af off")
	_ = d.SetActiveForce(true)
	veml6075Conf(t, m, 0x33, "af on")

	m.words[0x00] = 0xFF84
	_ = d.SetHighDynamic(true)
	veml6075Conf(t, m, 0x08, "reserved and trigger cleared")
}

func TestVEML6075Trigger(t *testing.T) {
	m, d := veml6075Fresh(t)
	veml6075SetData(m)
	_ = d.SetActiveForce(true)
	ch, err := d.Trigger()
	if err != nil || ch != (VEML6075Channels{1000, 800, 100, 50}) {
		t.Errorf("Trigger = %+v, %v", ch, err)
	}
	veml6075Conf(t, m, 0x16, "trigger")
}

func TestVEML6075DeviceID(t *testing.T) {
	m, d := veml6075Fresh(t)
	m.words[0x0C] = 0x1026
	if id, _ := d.DeviceID(); id != 0x1026 {
		t.Errorf("DeviceID = 0x%04X", id)
	}
}
