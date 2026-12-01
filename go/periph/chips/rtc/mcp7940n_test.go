package rtc

import (
	"bytes"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// mcp7940nMock is a register-map fake RegisterConnection: ReadReg/WriteReg address a flat
// register array (auto-increment), every WriteReg is logged, and IntPin returns pin.
type mcp7940nMock struct {
	regs   [0x60]byte
	writes [][]byte
	reads  int
	pin    connection.InputPin
}

func newMCP7940NMock() *mcp7940nMock {
	m := &mcp7940nMock{}
	m.regs[0x07] = 0x80
	return m
}

func (m *mcp7940nMock) Write(data []byte) error                   { return nil }
func (m *mcp7940nMock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *mcp7940nMock) WriteRead(d []byte, n int) ([]byte, error) { return m.ReadReg(uint32(d[0]), n) }
func (m *mcp7940nMock) ReadReg(reg uint32, n int) ([]byte, error) {
	m.reads++
	out := make([]byte, n)
	copy(out, m.regs[reg:int(reg)+n])
	return out, nil
}
func (m *mcp7940nMock) WriteReg(reg uint32, data []byte) error {
	m.writes = append(m.writes, append([]byte{byte(reg)}, data...))
	copy(m.regs[reg:], data)
	return nil
}
func (m *mcp7940nMock) Close() error                { return nil }
func (m *mcp7940nMock) Enable()                     {}
func (m *mcp7940nMock) Disable()                    {}
func (m *mcp7940nMock) IsEnabled() bool             { return true }
func (m *mcp7940nMock) IntPin() connection.InputPin { return m.pin }
func (m *mcp7940nMock) EnPin() connection.OutputPin { return nil }

type mcp7940nPin struct {
	handler func()
	trigger connection.Trigger
}

func (p *mcp7940nPin) OnEdge(t connection.Trigger, h func()) func() {
	p.handler, p.trigger = h, t
	return func() { p.handler = nil }
}
func (p *mcp7940nPin) IsHigh() (bool, error) { return true, nil }

func newMCP7940NFullMock(t *testing.T) (*MCP7940NFull, *mcp7940nMock) {
	t.Helper()
	m := newMCP7940NMock()
	d, err := NewMCP7940NFull(m)
	if err != nil {
		t.Fatalf("NewMCP7940NFull: %v", err)
	}
	return d, m
}

func mcp7940nReg(t *testing.T, m *mcp7940nMock, reg int, want byte) {
	t.Helper()
	if m.regs[reg] != want {
		t.Errorf("reg 0x%02X: got 0x%02X, want 0x%02X", reg, m.regs[reg], want)
	}
}

func TestMCP7940NInitReadsOnly(t *testing.T) {
	m := newMCP7940NMock()
	if _, err := NewMCP7940NMinimal(m); err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 0 || m.reads != 2 {
		t.Fatalf("writes %X reads %d", m.writes, m.reads)
	}
}

func TestMCP7940NDatetime(t *testing.T) {
	d, m := newMCP7940NFullMock(t)
	copy(m.regs[0:], []byte{0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26})
	y, mo, day, wd, h, mi, s, err := d.GetDatetime()
	if err != nil || [7]int{y, mo, day, wd, h, mi, s} != [7]int{2026, 11, 29, 0, 13, 45, 7} {
		t.Fatalf("GetDatetime %v %v", [7]int{y, mo, day, wd, h, mi, s}, err)
	}
	for _, c := range []struct {
		reg  byte
		hour int
	}{{0x52, 0}, {0x72, 12}, {0x71, 23}} {
		m.regs[2] = c.reg
		if _, _, _, _, h, _, _, _ := d.GetDatetime(); h != c.hour {
			t.Errorf("hour reg 0x%02X: got %d want %d", c.reg, h, c.hour)
		}
	}
	m.regs[3] = 0x1B
	m.writes = nil
	if err := d.SetDatetime(2027, 1, 2, 6, 23, 59, 58); err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27}) {
		t.Fatalf("SetDatetime writes %X", m.writes)
	}
	m.writes = nil
	for _, bad := range [][7]int{{2100, 1, 1, 0, 0, 0, 0}, {2027, 1, 1, 7, 0, 0, 0}, {2027, 13, 1, 0, 0, 0, 0}} {
		if d.SetDatetime(bad[0], bad[1], bad[2], bad[3], bad[4], bad[5], bad[6]) != ErrMCP7940NArgument {
			t.Errorf("SetDatetime %v accepted", bad)
		}
	}
	if len(m.writes) != 0 {
		t.Fatal("invalid SetDatetime wrote")
	}
}

func TestMCP7940NOscillatorBatteryPowerFail(t *testing.T) {
	d, m := newMCP7940NFullMock(t)
	m.regs[0] = 0x45
	m.regs[3] = 0x34
	if ok, _ := d.OscillatorRunning(); !ok {
		t.Error("OSCRUN")
	}
	_ = d.StartOscillator()
	mcp7940nReg(t, m, 0, 0xC5)
	_ = d.StopOscillator()
	mcp7940nReg(t, m, 0, 0x45)
	m.regs[3] = 0x14
	if pf, _ := d.PowerFailed(); !pf {
		t.Error("PWRFAIL")
	}
	_ = d.EnableBattery(true)
	mcp7940nReg(t, m, 3, 0x0C)
	_ = d.EnableBattery(false)
	mcp7940nReg(t, m, 3, 0x04)
	m.regs[3] = 0x1C
	_ = d.ClearPowerFail()
	mcp7940nReg(t, m, 3, 0x0C)
	m.regs[5] = 0x22
	if leap, _ := d.IsLeapYear(); !leap {
		t.Error("LPYR")
	}
	copy(m.regs[0x18:], []byte{0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63})
	down, up, err := d.ReadPowerFailTimes()
	if err != nil || down != (MCP7940NPowerFailTime{3, 14, 9, 26}) || up != (MCP7940NPowerFailTime{3, 15, 21, 5}) {
		t.Fatalf("stamps %+v %+v %v", down, up, err)
	}
}

func TestMCP7940NAlarms(t *testing.T) {
	d, m := newMCP7940NFullMock(t)
	if err := d.SetAlarm(0, MCP7940NAlarm{Second: 30, Minute: 15, Hour: 7, Weekday: 1, Date: 24, Month: 12, Match: MCP7940NMatchAll}); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(m.regs[0x0A:0x10], []byte{0x30, 0x15, 0x07, 0x72, 0x24, 0x12}) {
		t.Fatalf("alarm 0 regs %X", m.regs[0x0A:0x10])
	}
	mcp7940nReg(t, m, 7, 0x90)
	a, _ := d.GetAlarm(0)
	if a != (MCP7940NAlarm{30, 15, 7, 1, 24, 12, MCP7940NMatchAll, false, false, true}) {
		t.Fatalf("GetAlarm %+v", a)
	}
	m.regs[0x0D] = 0x7A
	_ = d.SetAlarm(1, MCP7940NAlarm{Second: 5, Date: 1, Month: 1, Match: MCP7940NMatchSeconds, ActiveHigh: true})
	if !bytes.Equal(m.regs[0x11:0x17], []byte{0x05, 0x00, 0x00, 0x01, 0x01, 0x01}) {
		t.Fatalf("alarm 1 regs %X", m.regs[0x11:0x17])
	}
	mcp7940nReg(t, m, 0x0D, 0xFA)
	mcp7940nReg(t, m, 7, 0xB0)
	for code, match := range []int{MCP7940NMatchSeconds, MCP7940NMatchMinutes, MCP7940NMatchHours, MCP7940NMatchWeekday, MCP7940NMatchDate} {
		_ = d.SetAlarm(0, MCP7940NAlarm{Date: 1, Month: 1, Match: match})
		if int(m.regs[0x0D]&0x70)>>4 != code {
			t.Errorf("match %d code 0x%02X", match, m.regs[0x0D])
		}
	}
	m.writes = nil
	for _, bad := range []MCP7940NAlarm{{Date: 1, Month: 1, Match: 5}, {Hour: 24, Date: 1, Month: 1}, {Weekday: 7, Date: 1, Month: 1},
		{Date: 0, Month: 1}, {Date: 1, Month: 13}} {
		if d.SetAlarm(0, bad) != ErrMCP7940NArgument {
			t.Errorf("SetAlarm %+v accepted", bad)
		}
	}
	if d.SetAlarm(2, MCP7940NAlarm{Date: 1, Month: 1}) != ErrMCP7940NArgument || len(m.writes) != 0 {
		t.Fatal("invalid SetAlarm wrote")
	}
	m.regs[0x0D] = 0x7B
	if f0, _ := d.AlarmFlag(0); !f0 {
		t.Error("ALM0IF")
	}
	if f1, _ := d.AlarmFlag(1); f1 {
		t.Error("ALM1IF")
	}
	_ = d.ClearAlarmFlag(0)
	mcp7940nReg(t, m, 0x0D, 0x73)
	m.regs[7] = 0xB0
	_ = d.DisableAlarm(1)
	mcp7940nReg(t, m, 7, 0x90)
	if d.DisableAlarm(2) != ErrMCP7940NArgument {
		t.Error("bad index")
	}
}

func TestMCP7940NMFPTrimSRAM(t *testing.T) {
	d, m := newMCP7940NFullMock(t)
	m.regs[7] = 0xB4
	for _, c := range []struct {
		hz   int
		want byte
	}{{4096, 0xC1}, {64, 0xC4}, {1, 0xC0}, {0, 0x80}} {
		_ = d.SetSquareWave(c.hz)
		mcp7940nReg(t, m, 7, c.want)
	}
	if d.SetSquareWave(2) != ErrMCP7940NArgument {
		t.Error("2 Hz accepted")
	}
	_ = d.SetOutput(false)
	mcp7940nReg(t, m, 7, 0x00)
	_ = d.SetOutput(true)
	_ = d.UseExternalClock(true)
	mcp7940nReg(t, m, 7, 0x88)
	_ = d.UseExternalClock(false)

	_ = d.SetTrim(10, false)
	mcp7940nReg(t, m, 8, 0x8A)
	if tr, _ := d.GetTrim(); math.Abs(tr-10*MCP7940NTrimFinePPM) > 1e-9 {
		t.Errorf("GetTrim %v", tr)
	}
	_ = d.SetTrim(-5.2, false)
	mcp7940nReg(t, m, 8, 0x05)
	_ = d.SetTrim(2*MCP7940NTrimCoarsePPM, true)
	mcp7940nReg(t, m, 8, 0x82)
	mcp7940nReg(t, m, 7, 0x84)
	if tr, _ := d.GetTrim(); math.Abs(tr-2*MCP7940NTrimCoarsePPM) > 1e-6 {
		t.Errorf("GetTrim coarse %v", tr)
	}
	if d.SetTrim(130, false) != ErrMCP7940NArgument || d.SetTrim(-129, false) != nil {
		t.Error("trim range")
	}
	if math.Abs(MCP7940NTrimFinePPM-1.0173) > 1e-4 {
		t.Error("trim step")
	}

	_ = d.WriteSRAM(0, []byte{1, 2, 3})
	if b, _ := d.ReadSRAM(1, 2); !bytes.Equal(b, []byte{2, 3}) || !bytes.Equal(m.regs[0x20:0x23], []byte{1, 2, 3}) {
		t.Errorf("SRAM %X", m.regs[0x20:0x23])
	}
	_ = d.WriteSRAM(63, []byte{0xAA})
	mcp7940nReg(t, m, 0x5F, 0xAA)
	if _, err := d.ReadSRAM(60, 5); err != ErrMCP7940NArgument {
		t.Error("SRAM range")
	}
	if d.WriteSRAM(64, []byte{1}) != ErrMCP7940NArgument || d.WriteSRAM(0, nil) != ErrMCP7940NArgument {
		t.Error("SRAM range write")
	}
}

func TestMCP7940NInterrupts(t *testing.T) {
	d, m := newMCP7940NFullMock(t)
	m.regs[7] = 0x40
	_ = d.EnableInterrupt(MCP7940NSourceAlarm0 | MCP7940NSourceAlarm1)
	mcp7940nReg(t, m, 7, 0x30)
	_ = d.DisableInterrupt(MCP7940NSourceAlarm1)
	mcp7940nReg(t, m, 7, 0x10)
	if d.EnableInterrupt(0) != ErrMCP7940NArgument || d.DisableInterrupt(4) != ErrMCP7940NArgument {
		t.Error("bad source accepted")
	}
	m.regs[0x0D], m.regs[0x14] = 0xF9, 0x09
	if f, _ := d.PollInterrupt(); f != MCP7940NSourceAlarm0|MCP7940NSourceAlarm1 {
		t.Errorf("PollInterrupt %d", f)
	}
	mcp7940nReg(t, m, 0x0D, 0xF1)
	mcp7940nReg(t, m, 0x14, 0x01)
	if f, _ := d.PollInterrupt(); f != 0 {
		t.Errorf("PollInterrupt after clear %d", f)
	}

	pin := &mcp7940nPin{}
	m.pin = pin
	var got []uint8
	m.regs[0x0D] = 0x80
	if err := d.OnInterrupt(func(f uint8) { got = append(got, f) }); err != nil || pin.trigger != connection.Rising {
		t.Fatalf("OnInterrupt rising: %v %v", err, pin.trigger)
	}
	m.regs[0x14] = 0x08
	pin.handler()
	if len(got) != 1 || got[0] != MCP7940NSourceAlarm1 {
		t.Fatalf("callback %v", got)
	}
	_ = d.OffInterrupt()
	if pin.handler != nil {
		t.Fatal("not unsubscribed")
	}
	m.regs[0x0D] = 0x00
	_ = d.OnInterrupt(func(uint8) {})
	if pin.trigger != connection.Falling {
		t.Error("falling")
	}
	_ = d.OffInterrupt()
}
