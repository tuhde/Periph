package light

import (
	"bytes"
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// vcnl4200Mock keeps one 16-bit word per command code (low byte first on the
// bus); INT_FLAG (0x0D) clears on read.
type vcnl4200Mock struct {
	words  map[uint8]uint16
	writes [][]byte
	pin    connection.InputPin
}

func newVCNL4200Mock() *vcnl4200Mock {
	return &vcnl4200Mock{words: map[uint8]uint16{0x0E: 0x1058}}
}

func (m *vcnl4200Mock) ReadReg(reg uint32, length int) ([]byte, error) {
	m.writes = append(m.writes, []byte{byte(reg)})
	w := m.words[uint8(reg)]
	if reg == 0x0D {
		m.words[0x0D] = 0
	}
	return []byte{byte(w), byte(w >> 8)}[:length], nil
}

func (m *vcnl4200Mock) WriteReg(reg uint32, data []byte) error {
	m.writes = append(m.writes, append([]byte{byte(reg)}, data...))
	m.words[uint8(reg)] = uint16(data[0]) | uint16(data[1])<<8
	return nil
}

func (m *vcnl4200Mock) Write(data []byte) error                   { return nil }
func (m *vcnl4200Mock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *vcnl4200Mock) WriteRead(d []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *vcnl4200Mock) Close() error                              { return nil }
func (m *vcnl4200Mock) Enable()                                   {}
func (m *vcnl4200Mock) Disable()                                  {}
func (m *vcnl4200Mock) IsEnabled() bool                           { return true }
func (m *vcnl4200Mock) IntPin() connection.InputPin               { return m.pin }
func (m *vcnl4200Mock) EnPin() connection.OutputPin               { return nil }

var _ connection.RegisterConnection = (*vcnl4200Mock)(nil)

type vcnl4200FakePin struct{ handler func() }

func (p *vcnl4200FakePin) OnEdge(t connection.Trigger, h func()) func() {
	p.handler = h
	return func() { p.handler = nil }
}
func (p *vcnl4200FakePin) IsHigh() (bool, error) { return true, nil }

func vcnl4200Fresh(t *testing.T) (*vcnl4200Mock, *VCNL4200Full) {
	t.Helper()
	vcnl4200WaitScale = 0
	m := newVCNL4200Mock()
	d, err := NewVCNL4200Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return m, d
}

func vcnl4200Expect(t *testing.T, m *vcnl4200Mock, cmd uint8, want uint16) {
	t.Helper()
	if got := m.words[cmd]; got != want {
		t.Fatalf("word 0x%02X = 0x%04X, want 0x%04X", cmd, got, want)
	}
}

func TestVCNL4200Init(t *testing.T) {
	m, _ := vcnl4200Fresh(t)
	if !bytes.Equal(m.writes[0], []byte{0x0E}) {
		t.Fatal("init does not read the ID first")
	}
	if !bytes.Equal(m.writes[2], []byte{0x03, 0x00, 0x08}) {
		t.Fatalf("PS_CONF1/2 write %X, want low byte first", m.writes[2])
	}
	if !bytes.Equal(m.writes[1], []byte{0x00, 0x00, 0x01}) {
		t.Fatalf("ALS_CONF write %X, want reserved high byte 0x01", m.writes[1])
	}
	vcnl4200Expect(t, m, 0x00, 0x0100)
	vcnl4200Expect(t, m, 0x03, 0x0800)
	vcnl4200Expect(t, m, 0x04, 0x0000)

	bad := newVCNL4200Mock()
	bad.words[0x0E] = 0x0186
	if _, err := NewVCNL4200Minimal(bad); !errors.Is(err, ErrVCNL4200ID) {
		t.Fatalf("bad ID: err = %v", err)
	}
	version := newVCNL4200Mock()
	version.words[0x0E] = 0x1358
	if _, err := NewVCNL4200Minimal(version); err != nil {
		t.Fatalf("version code rejected: %v", err)
	}
}

func TestVCNL4200Data(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x08], m.words[0x09], m.words[0x0A] = 0x1234, 1000, 777
	if p, _ := d.ReadProximity(); p != 0x1234 {
		t.Fatalf("proximity %d", p)
	}
	if lx, _ := d.ReadLux(); lx < 23.999 || lx > 24.001 {
		t.Fatalf("lux %f", lx)
	}
	if a, _ := d.ReadALS(); a != 1000 {
		t.Fatalf("als %d", a)
	}
	if w, _ := d.ReadWhite(); w != 777 {
		t.Fatalf("white %d", w)
	}
	if s, err := VCNL4200ALSSensitivity(400); err != nil || s != 0.003 {
		t.Fatalf("sensitivity %f %v", s, err)
	}
	if r, _ := VCNL4200ALSMaxRange(50); r != 1573 {
		t.Fatalf("range %f", r)
	}
	if r, _ := VCNL4200ALSMaxRange(400); r != 197 {
		t.Fatalf("range %f", r)
	}
	if _, err := VCNL4200ALSMaxRange(80); err == nil {
		t.Fatal("invalid time accepted")
	}
	if _, err := VCNL4200ALSSensitivity(80); err == nil {
		t.Fatal("invalid time accepted")
	}
}

func TestVCNL4200ALSConf(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x00] = 0x012E
	if err := d.SetALSIntegrationTime(200); err != nil {
		t.Fatal(err)
	}
	vcnl4200Expect(t, m, 0x00, 0x01AE)
	if it, _ := d.ALSIntegrationTime(); it != 200 {
		t.Fatalf("it %d", it)
	}
	m.words[0x09] = 4000
	if lx, _ := d.ReadLux(); lx < 23.999 || lx > 24.001 {
		t.Fatalf("lux at 200 ms %f", lx)
	}
	d.SetALSPersistence(2)
	vcnl4200Expect(t, m, 0x00, 0x01A6)
	d.ALSDisable()
	vcnl4200Expect(t, m, 0x00, 0x01A7)
	d.ALSEnable()
	vcnl4200Expect(t, m, 0x00, 0x01A6)
	d.SetALSInterruptChannel(false)
	vcnl4200Expect(t, m, 0x00, 0x0186)
	d.SetALSInterruptChannel(true)
	vcnl4200Expect(t, m, 0x00, 0x01A6)
	if d.SetALSIntegrationTime(80) == nil || d.SetALSPersistence(3) == nil {
		t.Fatal("invalid ALS arguments accepted")
	}
	m.words[0x00] = 0x01C0
	if it, _ := d.ALSIntegrationTime(); it != 400 {
		t.Fatalf("it %d", it)
	}
	d.SetALSThresholds(100, 50000)
	vcnl4200Expect(t, m, 0x02, 100)
	vcnl4200Expect(t, m, 0x01, 50000)
	if lo, hi, _ := d.ALSThresholds(); lo != 100 || hi != 50000 {
		t.Fatalf("thresholds %d %d", lo, hi)
	}
}

func TestVCNL4200PSConf12(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x03] = 0x0B3A
	steps := []struct {
		f    func() error
		want uint16
	}{
		{func() error { return d.SetPSDuty(160) }, 0x0B3A},
		{func() error { return d.SetPSDuty(1280) }, 0x0BFA},
		{func() error { return d.SetPSIntegrationTime(1.5) }, 0x0BF2},
		{func() error { return d.SetPSIntegrationTime(9) }, 0x0BFA},
		{func() error { return d.SetPSPersistence(2) }, 0x0BDA},
		{func() error { return d.SetPSResolution(12) }, 0x03DA},
		{func() error { return d.SetPSResolution(16) }, 0x0BDA},
		{d.PSDisable, 0x0BDB},
		{d.PSEnable, 0x0BDA},
	}
	for i, s := range steps {
		if err := s.f(); err != nil {
			t.Fatalf("step %d: %v", i, err)
		}
		vcnl4200Expect(t, m, 0x03, s.want)
	}
	if d.SetPSDuty(40) == nil || d.SetPSIntegrationTime(2.5) == nil || d.SetPSPersistence(5) == nil || d.SetPSResolution(14) == nil {
		t.Fatal("invalid PS arguments accepted")
	}
}

func TestVCNL4200PSConf3MS(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x04] = 0x1F1B
	steps := []struct {
		f    func() error
		want uint16
	}{
		{func() error { return d.SetPSMultiPulse(8) }, 0x1F7B},
		{func() error { return d.SetLEDCurrent(75) }, 0x197B},
		{func() error { return d.SetPSSunlight(false, false, false, false) }, 0x0178},
		{func() error { return d.SetPSSunlight(true, true, true, true) }, 0x197B},
		{func() error { return d.SetPSSunlight(true, false, false, true) }, 0x0979},
		{func() error { return d.SetPSSmartPersistence(false) }, 0x0969},
		{func() error { return d.SetPSActiveForce(false) }, 0x0961},
		{func() error { return d.SetPSLogicOutput(true) }, 0x2961},
		{func() error { return d.SetPSLogicOutput(false) }, 0x0961},
	}
	for i, s := range steps {
		if err := s.f(); err != nil {
			t.Fatalf("step %d: %v", i, err)
		}
		vcnl4200Expect(t, m, 0x04, s.want)
	}
	if d.SetPSMultiPulse(3) == nil || d.SetLEDCurrent(60) == nil {
		t.Fatal("invalid CONF3 arguments accepted")
	}
}

func TestVCNL4200Trigger(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x08] = 4321
	d.SetPSActiveForce(true)
	v, err := d.TriggerPS()
	if err != nil || v != 4321 {
		t.Fatalf("trigger %d %v", v, err)
	}
	vcnl4200Expect(t, m, 0x04, 0x000C)
}

func TestVCNL4200PSThresholds(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	d.SetPSThresholds(300, 60000)
	vcnl4200Expect(t, m, 0x06, 300)
	vcnl4200Expect(t, m, 0x07, 60000)
	if lo, hi, _ := d.PSThresholds(); lo != 300 || hi != 60000 {
		t.Fatalf("thresholds %d %d", lo, hi)
	}
	d.SetPSResolution(12)
	if !errors.Is(d.SetPSThresholds(0, 4096), ErrVCNL4200Argument) {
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

func TestVCNL4200Status(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x0D] = 0xF300
	if id, _ := d.DeviceID(); id != 0x1058 {
		t.Fatalf("id 0x%04X", id)
	}
	if s, _ := d.Status(); s != 0xF3 {
		t.Fatalf("status 0x%02X", s)
	}
	if s, _ := d.Status(); s != 0 {
		t.Fatal("status not cleared")
	}
	if VCNL4200FlagPSSaturated != 0x80 || VCNL4200FlagSunlightProtect != 0x40 {
		t.Fatal("flag constants")
	}
}

func TestVCNL4200Interrupts(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	m.words[0x00], m.words[0x03] = 0x0140, 0x0800
	d.EnableInterrupt(VCNL4200SourceALSHigh)
	vcnl4200Expect(t, m, 0x00, 0x0142)
	d.EnableInterrupt(VCNL4200SourcePSClose)
	vcnl4200Expect(t, m, 0x03, 0x0900)
	d.EnableInterrupt(VCNL4200SourcePSAway)
	vcnl4200Expect(t, m, 0x03, 0x0B00)
	d.DisableInterrupt(VCNL4200SourcePSClose)
	vcnl4200Expect(t, m, 0x03, 0x0A00)
	d.DisableInterrupt(VCNL4200SourceALSLow | VCNL4200SourcePSAway)
	vcnl4200Expect(t, m, 0x00, 0x0140)
	vcnl4200Expect(t, m, 0x03, 0x0800)
	if !errors.Is(d.EnableInterrupt(0x04), ErrVCNL4200Argument) || !errors.Is(d.EnableInterrupt(0), ErrVCNL4200Argument) {
		t.Fatal("invalid source accepted")
	}
	d.SetPSLogicOutput(true)
	if !errors.Is(d.EnableInterrupt(VCNL4200SourceALSLow), ErrVCNL4200LogicOutput) {
		t.Fatal("ALS interrupt allowed in logic-output mode")
	}
	if err := d.EnableInterrupt(VCNL4200SourcePSClose); err != nil || m.words[0x03]&0x0100 == 0 {
		t.Fatal("PS interrupt refused in logic-output mode")
	}
}

func TestVCNL4200Delivery(t *testing.T) {
	m, d := vcnl4200Fresh(t)
	pin := &vcnl4200FakePin{}
	m.pin = pin
	m.words[0x0D] = 0x0200
	if f, _ := d.PollInterrupt(); f != 0x02 {
		t.Fatalf("poll 0x%02X", f)
	}
	var got []uint8
	d.OnInterrupt(func(f uint8) { got = append(got, f) })
	m.words[0x0D] = 0x1100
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
