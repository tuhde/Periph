package light

import (
	"bytes"
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// vcnl4040Mock keeps one 16-bit word per command code (low byte first on the
// bus); INT_FLAG (0x0B) clears on read.
type vcnl4040Mock struct {
	words  map[uint8]uint16
	writes [][]byte
	pin    connection.InputPin
}

func newVCNL4040Mock() *vcnl4040Mock {
	return &vcnl4040Mock{words: map[uint8]uint16{0x0C: 0x0186}}
}

func (m *vcnl4040Mock) ReadReg(reg uint32, length int) ([]byte, error) {
	m.writes = append(m.writes, []byte{byte(reg)})
	w := m.words[uint8(reg)]
	if reg == 0x0B {
		m.words[0x0B] = 0
	}
	return []byte{byte(w), byte(w >> 8)}[:length], nil
}

func (m *vcnl4040Mock) WriteReg(reg uint32, data []byte) error {
	m.writes = append(m.writes, append([]byte{byte(reg)}, data...))
	m.words[uint8(reg)] = uint16(data[0]) | uint16(data[1])<<8
	return nil
}

func (m *vcnl4040Mock) Write(data []byte) error                   { return nil }
func (m *vcnl4040Mock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *vcnl4040Mock) WriteRead(d []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *vcnl4040Mock) Close() error                              { return nil }
func (m *vcnl4040Mock) Enable()                                   {}
func (m *vcnl4040Mock) Disable()                                  {}
func (m *vcnl4040Mock) IsEnabled() bool                           { return true }
func (m *vcnl4040Mock) IntPin() connection.InputPin               { return m.pin }
func (m *vcnl4040Mock) EnPin() connection.OutputPin               { return nil }

var _ connection.RegisterConnection = (*vcnl4040Mock)(nil)

type vcnl4040FakePin struct{ handler func() }

func (p *vcnl4040FakePin) OnEdge(t connection.Trigger, h func()) func() {
	p.handler = h
	return func() { p.handler = nil }
}
func (p *vcnl4040FakePin) IsHigh() (bool, error) { return true, nil }

func vcnl4040Fresh(t *testing.T) (*vcnl4040Mock, *VCNL4040Full) {
	t.Helper()
	vcnl4040WaitScale = 0
	m := newVCNL4040Mock()
	d, err := NewVCNL4040Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return m, d
}

func vcnl4040Expect(t *testing.T, m *vcnl4040Mock, cmd uint8, want uint16) {
	t.Helper()
	if got := m.words[cmd]; got != want {
		t.Fatalf("word 0x%02X = 0x%04X, want 0x%04X", cmd, got, want)
	}
}

func TestVCNL4040Init(t *testing.T) {
	m, _ := vcnl4040Fresh(t)
	if !bytes.Equal(m.writes[0], []byte{0x0C}) {
		t.Fatal("init does not read the ID first")
	}
	if !bytes.Equal(m.writes[2], []byte{0x03, 0x80, 0x08}) {
		t.Fatalf("PS_CONF1/2 write %X, want low byte first", m.writes[2])
	}
	vcnl4040Expect(t, m, 0x00, 0x0000)
	vcnl4040Expect(t, m, 0x03, 0x0880)
	vcnl4040Expect(t, m, 0x04, 0x8000)

	bad := newVCNL4040Mock()
	bad.words[0x0C] = 0
	if _, err := NewVCNL4040Minimal(bad); !errors.Is(err, ErrVCNL4040ID) {
		t.Fatalf("bad ID: err = %v", err)
	}
}

func TestVCNL4040Data(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x08], m.words[0x09], m.words[0x0A] = 0x1234, 1000, 777
	if p, _ := d.ReadProximity(); p != 0x1234 {
		t.Fatalf("proximity %d", p)
	}
	if lx, _ := d.ReadLux(); lx < 99.999 || lx > 100.001 {
		t.Fatalf("lux %f", lx)
	}
	if a, _ := d.ReadALS(); a != 1000 {
		t.Fatalf("als %d", a)
	}
	if w, _ := d.ReadWhite(); w != 777 {
		t.Fatalf("white %d", w)
	}
	if s, err := VCNL4040ALSSensitivity(640); err != nil || s != 0.0125 {
		t.Fatalf("sensitivity %f %v", s, err)
	}
	if r, _ := VCNL4040ALSMaxRange(80); r < 6553.49 || r > 6553.51 {
		t.Fatalf("range %f", r)
	}
	if _, err := VCNL4040ALSSensitivity(100); err == nil {
		t.Fatal("invalid time accepted")
	}
}

func TestVCNL4040ALSConf(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x00] = 0x000E
	if err := d.SetALSIntegrationTime(320); err != nil {
		t.Fatal(err)
	}
	vcnl4040Expect(t, m, 0x00, 0x008E)
	if it, _ := d.ALSIntegrationTime(); it != 320 {
		t.Fatalf("it %d", it)
	}
	m.words[0x09] = 4000
	if lx, _ := d.ReadLux(); lx < 99.999 || lx > 100.001 {
		t.Fatalf("lux at 320 ms %f", lx)
	}
	d.SetALSPersistence(2)
	vcnl4040Expect(t, m, 0x00, 0x0086)
	d.ALSDisable()
	vcnl4040Expect(t, m, 0x00, 0x0087)
	d.ALSEnable()
	vcnl4040Expect(t, m, 0x00, 0x0086)
	if d.SetALSIntegrationTime(100) == nil || d.SetALSPersistence(3) == nil {
		t.Fatal("invalid ALS arguments accepted")
	}
	m.words[0x00] = 0x00C0
	if it, _ := d.ALSIntegrationTime(); it != 640 {
		t.Fatalf("it %d", it)
	}
	d.SetALSThresholds(100, 50000)
	vcnl4040Expect(t, m, 0x02, 100)
	vcnl4040Expect(t, m, 0x01, 50000)
	if lo, hi, _ := d.ALSThresholds(); lo != 100 || hi != 50000 {
		t.Fatalf("thresholds %d %d", lo, hi)
	}
}

func TestVCNL4040PSConf12(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x03] = 0x0B3E
	steps := []struct {
		f    func() error
		want uint16
	}{
		{func() error { return d.SetPSDuty(40) }, 0x0B3E},
		{func() error { return d.SetPSDuty(320) }, 0x0BFE},
		{func() error { return d.SetPSIntegrationTime(1.5) }, 0x0BF2},
		{func() error { return d.SetPSIntegrationTime(8) }, 0x0BFE},
		{func() error { return d.SetPSPersistence(2) }, 0x0BDE},
		{func() error { return d.SetPSResolution(12) }, 0x03DE},
		{func() error { return d.SetPSResolution(16) }, 0x0BDE},
		{d.PSDisable, 0x0BDF},
		{d.PSEnable, 0x0BDE},
	}
	for i, s := range steps {
		if err := s.f(); err != nil {
			t.Fatalf("step %d: %v", i, err)
		}
		vcnl4040Expect(t, m, 0x03, s.want)
	}
	if d.SetPSDuty(100) == nil || d.SetPSIntegrationTime(5) == nil || d.SetPSPersistence(5) == nil || d.SetPSResolution(14) == nil {
		t.Fatal("invalid PS arguments accepted")
	}
}

func TestVCNL4040PSConf3MS(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x04] = 0x8719
	steps := []struct {
		f    func() error
		want uint16
	}{
		{func() error { return d.SetPSMultiPulse(8) }, 0x8779},
		{func() error { return d.SetLEDCurrent(75) }, 0x8179},
		{func() error { return d.SetWhiteChannel(true) }, 0x0179},
		{func() error { return d.SetWhiteChannel(false) }, 0x8179},
		{func() error { return d.SetPSSunlightCancel(false) }, 0x8178},
		{func() error { return d.SetPSSmartPersistence(false) }, 0x8168},
		{func() error { return d.SetPSActiveForce(false) }, 0x8160},
		{func() error { return d.SetPSLogicOutput(true) }, 0xC160},
		{func() error { return d.SetPSLogicOutput(false) }, 0x8160},
	}
	for i, s := range steps {
		if err := s.f(); err != nil {
			t.Fatalf("step %d: %v", i, err)
		}
		vcnl4040Expect(t, m, 0x04, s.want)
	}
	if d.SetPSMultiPulse(3) == nil || d.SetLEDCurrent(60) == nil {
		t.Fatal("invalid CONF3 arguments accepted")
	}
}

func TestVCNL4040Trigger(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x08] = 4321
	d.SetPSActiveForce(true)
	v, err := d.TriggerPS()
	if err != nil || v != 4321 {
		t.Fatalf("trigger %d %v", v, err)
	}
	vcnl4040Expect(t, m, 0x04, 0x800C)
}

func TestVCNL4040PSThresholds(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	d.SetPSThresholds(300, 60000)
	vcnl4040Expect(t, m, 0x06, 300)
	vcnl4040Expect(t, m, 0x07, 60000)
	if lo, hi, _ := d.PSThresholds(); lo != 300 || hi != 60000 {
		t.Fatalf("thresholds %d %d", lo, hi)
	}
	d.SetPSResolution(12)
	if !errors.Is(d.SetPSThresholds(0, 4096), ErrVCNL4040Argument) {
		t.Fatal("12-bit limit not enforced")
	}
	if err := d.SetPSThresholds(0, 4095); err != nil {
		t.Fatal(err)
	}
	d.SetPSCancellation(0xABCD)
	if !bytes.Equal(m.writes[len(m.writes)-1], []byte{0x05, 0xCD, 0xAB}) {
		t.Fatalf("cancellation write %X", m.writes[len(m.writes)-1])
	}
}

func TestVCNL4040Status(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x0B] = 0x7300
	if id, _ := d.DeviceID(); id != 0x0186 {
		t.Fatalf("id 0x%04X", id)
	}
	if s, _ := d.Status(); s != 0x73 {
		t.Fatalf("status 0x%02X", s)
	}
	if s, _ := d.Status(); s != 0 {
		t.Fatal("status not cleared")
	}
}

func TestVCNL4040Interrupts(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	m.words[0x00], m.words[0x03] = 0x0040, 0x0880
	d.EnableInterrupt(VCNL4040SourceALSHigh)
	vcnl4040Expect(t, m, 0x00, 0x0042)
	d.EnableInterrupt(VCNL4040SourcePSClose)
	vcnl4040Expect(t, m, 0x03, 0x0980)
	d.EnableInterrupt(VCNL4040SourcePSAway)
	vcnl4040Expect(t, m, 0x03, 0x0B80)
	d.DisableInterrupt(VCNL4040SourcePSClose)
	vcnl4040Expect(t, m, 0x03, 0x0A80)
	d.DisableInterrupt(VCNL4040SourceALSLow | VCNL4040SourcePSAway)
	vcnl4040Expect(t, m, 0x00, 0x0040)
	vcnl4040Expect(t, m, 0x03, 0x0880)
	if !errors.Is(d.EnableInterrupt(0x04), ErrVCNL4040Argument) || !errors.Is(d.EnableInterrupt(0), ErrVCNL4040Argument) {
		t.Fatal("invalid source accepted")
	}
	d.SetPSLogicOutput(true)
	if !errors.Is(d.EnableInterrupt(VCNL4040SourceALSLow), ErrVCNL4040LogicOutput) {
		t.Fatal("ALS interrupt allowed in logic-output mode")
	}
	if err := d.EnableInterrupt(VCNL4040SourcePSClose); err != nil || m.words[0x03]&0x0100 == 0 {
		t.Fatal("PS interrupt refused in logic-output mode")
	}
}

func TestVCNL4040Delivery(t *testing.T) {
	m, d := vcnl4040Fresh(t)
	pin := &vcnl4040FakePin{}
	m.pin = pin
	m.words[0x0B] = 0x0200
	if f, _ := d.PollInterrupt(); f != 0x02 {
		t.Fatalf("poll 0x%02X", f)
	}
	var got []uint8
	d.OnInterrupt(func(f uint8) { got = append(got, f) })
	m.words[0x0B] = 0x1100
	pin.handler()
	pin.handler()
	if len(got) != 1 || got[0] != 0x11 {
		t.Fatalf("callback %v", got)
	}
	d.OffInterrupt()
	if pin.handler != nil {
		t.Fatal("handler still subscribed")
	}
}
