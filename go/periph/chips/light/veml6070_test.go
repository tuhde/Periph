package light

import (
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// veml6070Mock is an in-memory fake connection.Connection: it logs writes, serves plain reads
// from a FIFO queue and can fail the next write or read.
type veml6070Mock struct {
	name      string
	order     *[]string
	writes    [][]byte
	readQueue [][]byte
	failWrite bool
	failRead  bool
	pin       connection.InputPin
}

func (m *veml6070Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if m.failWrite {
		m.failWrite = false
		return errors.New("NACK")
	}
	return nil
}

func (m *veml6070Mock) Read(n int) ([]byte, error) {
	if m.order != nil {
		*m.order = append(*m.order, m.name)
	}
	if m.failRead {
		m.failRead = false
		return nil, errors.New("NACK")
	}
	out := make([]byte, n)
	if len(m.readQueue) > 0 {
		copy(out, m.readQueue[0])
		m.readQueue = m.readQueue[1:]
	}
	return out, nil
}

func (m *veml6070Mock) WriteRead(data []byte, n int) ([]byte, error) {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return make([]byte, n), nil
}
func (m *veml6070Mock) Close() error                { return nil }
func (m *veml6070Mock) Enable()                     {}
func (m *veml6070Mock) Disable()                    {}
func (m *veml6070Mock) IsEnabled() bool             { return true }
func (m *veml6070Mock) IntPin() connection.InputPin { return m.pin }
func (m *veml6070Mock) EnPin() connection.OutputPin { return nil }

func (m *veml6070Mock) cmds() []byte {
	var out []byte
	for _, w := range m.writes {
		out = append(out, w[0])
	}
	return out
}

func (m *veml6070Mock) last() byte { return m.writes[len(m.writes)-1][0] }

func veml6070QueueUva(lsb, msb *veml6070Mock, v uint16) {
	msb.readQueue = append(msb.readQueue, []byte{byte(v >> 8)})
	lsb.readQueue = append(lsb.readQueue, []byte{byte(v)})
}

func veml6070Close(a, b float32) bool { return math.Abs(float64(a-b)) < 1e-5 }

type veml6070FakePin struct{ handler func() }

func (p *veml6070FakePin) OnEdge(_ connection.Trigger, h func()) func() {
	p.handler = h
	return func() { p.handler = nil }
}
func (p *veml6070FakePin) IsHigh() (bool, error) { return true, nil }

func TestVEML6070MinimalInitAndRead(t *testing.T) {
	var order []string
	lsb := &veml6070Mock{name: "lsb", order: &order}
	msb := &veml6070Mock{name: "msb", order: &order}
	m := NewVEML6070Minimal(lsb, msb)
	if len(lsb.writes) != 0 || len(msb.writes) != 0 {
		t.Fatal("constructor accessed the bus")
	}
	if err := m.Init(); err != nil || string(lsb.cmds()) != "\x06" {
		t.Fatalf("init: %v %v", err, lsb.cmds())
	}
	veml6070QueueUva(lsb, msb, 0x1234)
	v, err := m.ReadUva()
	if err != nil || v != 0x1234 {
		t.Fatalf("read: %v %#x", err, v)
	}
	if len(order) != 2 || order[0] != "msb" || order[1] != "lsb" {
		t.Fatalf("read order %v", order)
	}
	msb.failRead = true
	if _, err := m.ReadUva(); err == nil {
		t.Fatal("expected MSB read error")
	}
	if len(msb.writes) != 0 {
		t.Fatal("MSB address written")
	}
}

func TestVEML6070FullInitAraNackIgnored(t *testing.T) {
	lsb, msb, ara := &veml6070Mock{}, &veml6070Mock{}, &veml6070Mock{failRead: true}
	s := NewVEML6070Full(lsb, msb, ara)
	if err := s.Init(); err != nil || s.Command() != 0x06 || string(lsb.cmds()) != "\x06" {
		t.Fatalf("init: %v %v", err, lsb.cmds())
	}
}

func TestVEML6070IntegrationTime(t *testing.T) {
	lsb := &veml6070Mock{}
	s := NewVEML6070Full(lsb, &veml6070Mock{}, nil)
	want := map[float32]byte{0.5: 0x02, 1: 0x06, 2: 0x0A, 4: 0x0E}
	for f, c := range want {
		if err := s.SetIntegrationTime(f); err != nil || lsb.last() != c || s.GetIntegrationTime() != f {
			t.Fatalf("IT %v: %v %#x", f, err, lsb.last())
		}
	}
	n := len(lsb.writes)
	if err := s.SetIntegrationTime(3); err != ErrVEML6070InvalidArgument || len(lsb.writes) != n {
		t.Fatal("invalid IT accepted")
	}
}

func TestVEML6070RefreshAndIrradiance(t *testing.T) {
	lsb, msb := &veml6070Mock{}, &veml6070Mock{}
	s := NewVEML6070Full(lsb, msb, nil)
	if r, _ := s.RefreshTime(300); !veml6070Close(r, 0.125) {
		t.Fatalf("refresh 300k %v", r)
	}
	if r, _ := s.RefreshTime(240); !veml6070Close(r, 0.1) {
		t.Fatalf("refresh 240k %v", r)
	}
	_ = s.SetIntegrationTime(4)
	if r, _ := s.RefreshTime(600); !veml6070Close(r, 1.0) {
		t.Fatalf("refresh 600k 4T %v", r)
	}
	_ = s.SetIntegrationTime(1)
	if _, err := s.RefreshTime(0); err != ErrVEML6070InvalidArgument {
		t.Fatal("RSET 0 accepted")
	}
	veml6070QueueUva(lsb, msb, 100)
	if e, err := s.ReadIrradiance(240); err != nil || !veml6070Close(e, 5) {
		t.Fatalf("irradiance 240k %v %v", e, err)
	}
	veml6070QueueUva(lsb, msb, 100)
	if e, _ := s.ReadIrradiance(300); !veml6070Close(e, 4) {
		t.Fatalf("irradiance 300k %v", e)
	}
}

func TestVEML6070ShutdownAndAck(t *testing.T) {
	lsb := &veml6070Mock{}
	s := NewVEML6070Full(lsb, &veml6070Mock{}, nil)
	_ = s.SetIntegrationTime(2)
	if _ = s.Shutdown(); lsb.last() != 0x0B {
		t.Fatalf("shutdown %#x", lsb.last())
	}
	if _ = s.Wake(); lsb.last() != 0x0A {
		t.Fatalf("wake %#x", lsb.last())
	}
	_ = s.SetIntegrationTime(1)
	cases := []struct {
		en   bool
		thd  int
		want byte
	}{{true, 102, 0x26}, {true, 145, 0x36}, {false, 145, 0x16}, {false, 102, 0x06}}
	for _, c := range cases {
		if err := s.SetAck(c.en, c.thd); err != nil || s.Command() != c.want {
			t.Fatalf("ack %v %d: %#x", c.en, c.thd, s.Command())
		}
	}
	if err := s.SetAck(true, 100); err != ErrVEML6070InvalidArgument || s.Command() != 0x06 {
		t.Fatal("invalid threshold accepted")
	}
	_ = s.EnableInterrupt(145)
	if lsb.last() != 0x36 {
		t.Fatalf("enable %#x", lsb.last())
	}
	_ = s.DisableInterrupt()
	if lsb.last() != 0x16 {
		t.Fatalf("disable %#x", lsb.last())
	}
	lsb.failWrite = true
	if err := s.SetAck(true, 102); err == nil || s.Command() != 0x16 {
		t.Fatal("failed write changed the shadow")
	}
	for _, c := range lsb.cmds() {
		if c&0xC2 != 0x02 {
			t.Fatalf("reserved bits in %#x", c)
		}
	}
}

func TestVEML6070PollInterrupt(t *testing.T) {
	ara := &veml6070Mock{}
	s := NewVEML6070Full(&veml6070Mock{}, &veml6070Mock{}, ara)
	if v, err := s.PollInterrupt(); err != nil || v != 1 {
		t.Fatalf("ack: %v %v", v, err)
	}
	ara.failRead = true
	if v, err := s.PollInterrupt(); err != nil || v != 0 {
		t.Fatalf("nack: %v %v", v, err)
	}
	s2 := NewVEML6070Full(&veml6070Mock{}, &veml6070Mock{}, nil)
	if _, err := s2.PollInterrupt(); err != ErrVEML6070Unsupported {
		t.Fatal("expected unsupported")
	}
	if err := s2.OnInterrupt(func(uint8) {}); err != ErrVEML6070Unsupported {
		t.Fatal("expected unsupported subscribe")
	}
}

func TestVEML6070OnInterruptPin(t *testing.T) {
	pin := &veml6070FakePin{}
	ara := &veml6070Mock{}
	s := NewVEML6070Full(&veml6070Mock{pin: pin}, &veml6070Mock{}, ara)
	var got []uint8
	if err := s.OnInterrupt(func(v uint8) { got = append(got, v) }); err != nil {
		t.Fatal(err)
	}
	pin.handler()
	ara.failRead = true
	pin.handler()
	if len(got) != 1 || got[0] != 1 {
		t.Fatalf("callbacks %v", got)
	}
	_ = s.OffInterrupt()
	if pin.handler != nil {
		t.Fatal("not unsubscribed")
	}

	pin2 := &veml6070FakePin{}
	s2 := NewVEML6070Full(&veml6070Mock{pin: pin2}, &veml6070Mock{}, nil)
	got = nil
	_ = s2.OnInterrupt(func(v uint8) { got = append(got, v) })
	pin2.handler()
	if len(got) != 1 || got[0] != 1 {
		t.Fatalf("callbacks without ARA %v", got)
	}
	_ = s2.OffInterrupt()
}
