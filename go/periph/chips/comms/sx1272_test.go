package comms

import (
	"reflect"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// sx1272Radio is an in-memory SX1272 register model implementing connection.Connection:
// the write bit is bit 7 of the address byte, writing RegOpMode with TX sets TxDone, with
// RXSINGLE/RXCONT delivers rxPacket (or RxTimeout), with CAD sets CadDone.
type sx1272Radio struct {
	regs        [128]byte
	fifo        []byte
	log         [][2]byte
	rxPacket    []byte
	hasRx       bool
	rxCrcError  bool
	txNeverDone bool
	cadDetect   bool
	intPin      connection.InputPin
}

func newSX1272Radio() *sx1272Radio {
	r := &sx1272Radio{}
	r.regs[0x42] = 0x22
	r.regs[0x31] = 0xC3
	return r
}

func (r *sx1272Radio) last(reg byte) int {
	for i := len(r.log) - 1; i >= 0; i-- {
		if r.log[i][0] == reg {
			return int(r.log[i][1])
		}
	}
	return -1
}

func (r *sx1272Radio) wrote(reg, v byte) bool {
	for _, e := range r.log {
		if e[0] == reg && e[1] == v {
			return true
		}
	}
	return false
}

func (r *sx1272Radio) deliver() {
	r.fifo = append([]byte(nil), r.rxPacket...)
	r.regs[0x10] = 0
	r.regs[0x13] = byte(len(r.rxPacket))
	r.regs[0x12] |= 0x40
	if r.rxCrcError {
		r.regs[0x12] |= 0x20
	}
}

func (r *sx1272Radio) Write(data []byte) error {
	reg := data[0] & 0x7F
	if reg == 0x00 {
		r.fifo = append([]byte(nil), data[1:]...)
		return nil
	}
	v := data[1]
	r.log = append(r.log, [2]byte{reg, v})
	if reg == 0x12 {
		r.regs[0x12] &^= v
		return nil
	}
	r.regs[reg] = v
	if reg == 0x01 {
		switch v & 0x07 {
		case 0x03:
			if !r.txNeverDone {
				r.regs[0x12] |= 0x08
			}
		case 0x05, 0x06:
			if r.hasRx {
				r.deliver()
			} else if v&0x07 == 0x06 {
				r.regs[0x12] |= 0x80
			}
		case 0x07:
			r.regs[0x12] |= 0x04
			if r.cadDetect {
				r.regs[0x12] |= 0x01
			}
		}
	}
	return nil
}

func (r *sx1272Radio) Read(n int) ([]byte, error) { return make([]byte, n), nil }

func (r *sx1272Radio) WriteRead(data []byte, n int) ([]byte, error) {
	reg := int(data[0] & 0x7F)
	out := make([]byte, n)
	for i := range out {
		if reg == 0 {
			if i < len(r.fifo) {
				out[i] = r.fifo[i]
			}
		} else {
			out[i] = r.regs[reg+i]
		}
	}
	return out, nil
}

func (r *sx1272Radio) Close() error                { return nil }
func (r *sx1272Radio) Enable()                     {}
func (r *sx1272Radio) Disable()                    {}
func (r *sx1272Radio) IsEnabled() bool             { return true }
func (r *sx1272Radio) IntPin() connection.InputPin { return r.intPin }
func (r *sx1272Radio) EnPin() connection.OutputPin { return nil }

type sx1272FakePin struct {
	level    bool
	handlers []func()
}

func (p *sx1272FakePin) OnEdge(trigger connection.Trigger, handler func()) func() {
	p.handlers = append(p.handlers, handler)
	return func() { p.handlers = nil }
}
func (p *sx1272FakePin) IsHigh() (bool, error) { return p.level, nil }

type sx1272FakeOut struct{ calls []bool }

func (p *sx1272FakeOut) Set(high bool) error {
	p.calls = append(p.calls, high)
	return nil
}

func sx1272Eq(t *testing.T, label string, got, want interface{}) {
	t.Helper()
	if !reflect.DeepEqual(got, want) {
		t.Errorf("%s: got %v, want %v", label, got, want)
	}
}

func newSX1272Full(t *testing.T, r *sx1272Radio) *SX1272Full {
	t.Helper()
	f, err := NewSX1272Full(r, 868000000, true, nil)
	if err != nil {
		t.Fatalf("NewSX1272Full: %v", err)
	}
	return f
}

func TestSX1272Init(t *testing.T) {
	r := newSX1272Radio()
	if _, err := NewSX1272Minimal(r, 868000000, true); err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "frf", []int{r.last(0x06), r.last(0x07), r.last(0x08)}, []int{0xD9, 0x00, 0x00})
	sx1272Eq(t, "cfg1", r.last(0x1D), 0x0A)
	sx1272Eq(t, "cfg2", r.last(0x1E), 0x74)
	sx1272Eq(t, "no modem config 3", r.last(0x26), -1)
	sx1272Eq(t, "pa config", r.last(0x09), 0x8F)
	sx1272Eq(t, "pa dac", r.last(0x5A), 0x84)
	sx1272Eq(t, "detect optimize keeps AutoIfOn clear", r.last(0x31), 0x43)
	sx1272Eq(t, "invert iq", []int{r.last(0x33), r.last(0x3B)}, []int{0x27, 0x1D})
	sx1272Eq(t, "standby", r.last(0x01), 0x81)

	r2 := newSX1272Radio()
	if _, err := NewSX1272Minimal(r2, 915000000, false); err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "frf 915", []int{r2.last(0x06), r2.last(0x07), r2.last(0x08)}, []int{0xE4, 0xC0, 0x00})
	sx1272Eq(t, "rfo 14", r2.last(0x09), 0x0F)

	bad := newSX1272Radio()
	bad.regs[0x42] = 0x12
	if _, err := NewSX1272Minimal(bad, 868000000, true); err == nil {
		t.Error("expected version mismatch error")
	}
	if _, err := NewSX1272Minimal(newSX1272Radio(), 433000000, true); err == nil {
		t.Error("expected low frequency error")
	}
	if _, err := NewSX1272Minimal(newSX1272Radio(), 1100000000, true); err == nil {
		t.Error("expected high frequency error")
	}
}

func TestSX1272SendReceive(t *testing.T) {
	r := newSX1272Radio()
	m, _ := NewSX1272Minimal(r, 868000000, true)
	r.log = nil
	if err := m.Send([]byte("hello")); err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "fifo", string(r.fifo), "hello")
	sx1272Eq(t, "payload length", r.last(0x22), 5)
	sx1272Eq(t, "dio0 txdone", r.last(0x40), 0x40)
	if !r.wrote(0x01, 0x83) {
		t.Error("TX mode not entered")
	}
	sx1272Eq(t, "back to standby", r.last(0x01), 0x81)
	if m.Send(nil) == nil || m.Send(make([]byte, 256)) == nil {
		t.Error("bad lengths must fail")
	}
	r.txNeverDone = true
	if m.Send([]byte("x")) == nil {
		t.Error("expected TX timeout")
	}
	sx1272Eq(t, "standby after timeout", r.last(0x01), 0x81)

	r.hasRx, r.rxPacket = true, []byte{1, 2, 3}
	got, err := m.Receive(500)
	if err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "payload", got, []byte{1, 2, 3})
	r.rxCrcError = true
	got, _ = m.Receive(500)
	if got != nil {
		t.Error("crc error must return nil")
	}
	r.hasRx = false
	got, _ = m.Receive(100)
	if got != nil {
		t.Error("timeout must return nil")
	}
	sx1272Eq(t, "symb timeout", r.last(0x1F), 98)
	_, _ = m.Receive(1)
	sx1272Eq(t, "symb timeout min", r.last(0x1F), 4)
	_, _ = m.Receive(5000)
	sx1272Eq(t, "symb timeout max", []int{r.last(0x1E), r.last(0x1F)}, []int{0x77, 0xFF})
}

func TestSX1272Configure(t *testing.T) {
	r := newSX1272Radio()
	f := newSX1272Full(t, r)
	_ = f.Configure(12, 125, 8, false, 0)
	sx1272Eq(t, "cfg1 sf12", r.last(0x1D), (4<<3)|0x01)
	sx1272Eq(t, "sf12", r.last(0x1E)>>4, 12)
	_ = f.Configure(7, 500, 6, true, 0)
	sx1272Eq(t, "bw500", r.last(0x1D), (2<<6)|(2<<3)|0x02)
	_ = f.Configure(12, 250, 5, true, 0)
	sx1272Eq(t, "ldro 250", r.last(0x1D)&1, 1)
	_ = f.Configure(12, 500, 5, true, 0)
	sx1272Eq(t, "no ldro 500", r.last(0x1D)&1, 0)
	_ = f.Configure(10, 125, 5, true, 0)
	sx1272Eq(t, "no ldro sf10", r.last(0x1D)&1, 0)
	if f.Configure(7, 62, 5, true, 0) == nil || f.Configure(13, 125, 5, true, 0) == nil ||
		f.Configure(7, 125, 9, true, 0) == nil || f.Configure(6, 125, 5, true, 0) == nil {
		t.Error("invalid arguments accepted")
	}
	if err := f.Configure(6, 125, 5, true, 10); err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "implicit", r.last(0x1D)&0x04, 0x04)
	sx1272Eq(t, "sf6 detect", r.last(0x31)&7, 5)
	sx1272Eq(t, "sf6 thresh", r.last(0x37), 0x0C)
	sx1272Eq(t, "implicit length", r.last(0x22), 10)
	if f.Send([]byte("abc")) == nil {
		t.Error("wrong implicit length accepted")
	}
	if err := f.Send(make([]byte, 10)); err != nil {
		t.Error(err)
	}
	_ = f.Configure(7, 125, 5, true, 0)
	sx1272Eq(t, "detect restored", r.last(0x31)&7, 3)
	sx1272Eq(t, "thresh restored", r.last(0x37), 0x0A)

	f3, err := NewSX1273Full(newSX1272Radio(), 868000000, true, nil)
	if err != nil {
		t.Fatal(err)
	}
	if f3.Configure(10, 125, 5, true, 0) == nil {
		t.Error("SX1273 accepted SF10")
	}
	if err := f3.Configure(9, 125, 5, true, 0); err != nil {
		t.Error(err)
	}
}

func TestSX1272PowerFrequencyIQ(t *testing.T) {
	r := newSX1272Radio()
	f := newSX1272Full(t, r)
	if d := f.TimeOnAir(10) - 0.041216; d > 1e-9 || d < -1e-9 {
		t.Errorf("time on air sf7: %v", f.TimeOnAir(10))
	}
	_ = f.Configure(12, 125, 5, true, 0)
	if d := f.TimeOnAir(10) - 0.991232; d > 1e-9 || d < -1e-9 {
		t.Errorf("time on air sf12: %v", f.TimeOnAir(10))
	}
	_ = f.SetPreambleLength(0x1234)
	sx1272Eq(t, "preamble", []int{r.last(0x20), r.last(0x21)}, []int{0x12, 0x34})
	if f.SetPreambleLength(5) == nil {
		t.Error("short preamble accepted")
	}
	_ = f.SetFrequency(915000000)
	sx1272Eq(t, "frf", r.last(0x06), 0xE4)
	if f.SetFrequency(100000000) == nil {
		t.Error("bad frequency accepted")
	}
	_ = f.SetTxPower(20, nil)
	sx1272Eq(t, "20 dBm", []int{r.last(0x5A), r.last(0x0B), r.last(0x09)}, []int{0x87, 0x3B, 0x8F})
	_ = f.SetTxPower(19, nil)
	sx1272Eq(t, "19 dBm", []int{r.last(0x5A), r.last(0x0B), r.last(0x09)}, []int{0x84, 0x2B, 0x8F})
	_ = f.SetTxPower(0, nil)
	sx1272Eq(t, "0 dBm clamped", r.last(0x09), 0x80)
	rfo := false
	_ = f.SetTxPower(10, &rfo)
	sx1272Eq(t, "rfo 10", r.last(0x09), 0x0B)
	_ = f.SetTxPower(30, nil)
	sx1272Eq(t, "rfo kept, clamped", r.last(0x09), 0x0F)
	_ = f.SetSyncWord(0x34)
	sx1272Eq(t, "sync", r.last(0x39), 0x34)
	_ = f.SetInvertIQ(true, false)
	sx1272Eq(t, "iq rx", []int{r.last(0x33), r.last(0x3B)}, []int{0x67, 0x19})
	_ = f.SetInvertIQ(false, true)
	sx1272Eq(t, "iq tx", []int{r.last(0x33), r.last(0x3B)}, []int{0x26, 0x19})
	_ = f.SetInvertIQ(false, false)
	sx1272Eq(t, "iq none", []int{r.last(0x33), r.last(0x3B)}, []int{0x27, 0x1D})
	_ = f.Sleep()
	sx1272Eq(t, "sleep", r.last(0x01), 0x80)
	_ = f.Standby()
	sx1272Eq(t, "standby", r.last(0x01), 0x81)
	v, _ := f.Version()
	sx1272Eq(t, "version", v, uint8(0x22))
}

func TestSX1272LinkQualityCADContinuous(t *testing.T) {
	r := newSX1272Radio()
	f := newSX1272Full(t, r)
	r.regs[0x1B] = 60
	rssi, _ := f.RSSI()
	sx1272Eq(t, "rssi", rssi, -79.0)
	r.regs[0x1A], r.regs[0x19] = 100, 20
	snr, _ := f.LastPacketSNR()
	sx1272Eq(t, "snr+", snr, 5.0)
	pr, _ := f.LastPacketRSSI()
	sx1272Eq(t, "pkt rssi+", pr, -39.0)
	r.regs[0x19] = 0xF0
	snr, _ = f.LastPacketSNR()
	sx1272Eq(t, "snr-", snr, -4.0)
	pr, _ = f.LastPacketRSSI()
	sx1272Eq(t, "pkt rssi-", pr, -43.0)

	busy, err := f.ChannelActive()
	if err != nil || busy {
		t.Errorf("idle channel: %v %v", busy, err)
	}
	if !r.wrote(0x40, 0x80) {
		t.Error("DIO0 not mapped to CadDone")
	}
	r.cadDetect = true
	busy, _ = f.ChannelActive()
	if !busy {
		t.Error("CAD must detect")
	}

	_ = f.ReceiveContinuous()
	sx1272Eq(t, "cont mode", r.last(0x01), 0x85)
	if p, _ := f.ReadPacket(); p != nil {
		t.Error("no packet expected")
	}
	r.rxPacket = []byte("abc")
	r.deliver()
	p, _ := f.ReadPacket()
	sx1272Eq(t, "cont packet", string(p), "abc")
	r.deliver()
	flags, _ := f.PollInterrupt()
	if flags&SX1272SourceRxDone == 0 {
		t.Error("RxDone expected")
	}
	sx1272Eq(t, "flags cleared", r.regs[0x12], byte(0))
	p, _ = f.ReadPacket()
	sx1272Eq(t, "packet after poll", string(p), "abc")
	if p, _ = f.ReadPacket(); p != nil {
		t.Error("pending flag must be consumed")
	}
	r.rxCrcError = true
	r.deliver()
	flags, _ = f.PollInterrupt()
	if flags&SX1272SourcePayloadCrcError == 0 {
		t.Error("CRC error flag expected")
	}
	if p, _ = f.ReadPacket(); p != nil {
		t.Error("crc error packet must be dropped")
	}
	_ = f.StopReceive()
	sx1272Eq(t, "stop", r.last(0x01), 0x81)
}

func TestSX1272InterruptAndReset(t *testing.T) {
	pin := &sx1272FakePin{}
	r := newSX1272Radio()
	r.intPin = pin
	f := newSX1272Full(t, r)
	r.hasRx, r.rxPacket = true, []byte("xyz")
	pin.level = true
	got, _ := f.Receive(500, true)
	sx1272Eq(t, "interrupt receive", string(got), "xyz")
	r.hasRx = false
	pin.level = false
	if got, _ = f.Receive(50, true); got != nil {
		t.Error("expected timeout")
	}
	if _, err := newSX1272Full(t, newSX1272Radio()).Receive(10, true); err == nil {
		t.Error("useInterrupt without int pin must fail")
	}

	var seen []uint8
	f.OnInterrupt(func(s uint8) { seen = append(seen, s) })
	sx1272Eq(t, "handler registered", len(pin.handlers), 1)
	r.regs[0x12] = 0x08
	pin.handlers[0]()
	sx1272Eq(t, "callback status", seen, []uint8{0x08})
	f.OffInterrupt()
	sx1272Eq(t, "handler removed", len(pin.handlers), 0)

	out := &sx1272FakeOut{}
	f2, err := NewSX1272Full(newSX1272Radio(), 868000000, true, out)
	if err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "reset pulse at init", out.calls, []bool{true, false})
	if err := f2.Reset(); err != nil {
		t.Fatal(err)
	}
	sx1272Eq(t, "second pulse", out.calls, []bool{true, false, true, false})
	if newSX1272Full(t, newSX1272Radio()).Reset() == nil {
		t.Error("Reset without pin must fail")
	}
}
