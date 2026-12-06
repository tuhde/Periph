package gyroscope

import (
	"errors"
	"math"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// fxasMock is an in-memory fake connection.RegisterConnection — no hardware, no bus.
type fxasMock struct {
	registers map[byte]byte
	writes    [][]byte
	// failWrites makes the next n writes (after skip successful ones) fail with an error.
	failWrites int
	failSkip   int
}

func newFxasMock() *fxasMock {
	m := &fxasMock{registers: map[byte]byte{}}
	m.registers[0x0C] = 0xD7
	return m
}

func (m *fxasMock) set(reg byte, values ...byte) {
	for i, v := range values {
		m.registers[reg+byte(i)] = v
	}
}

func (m *fxasMock) maybeFail() error {
	if m.failSkip > 0 {
		m.failSkip--
		return nil
	}
	if m.failWrites > 0 {
		m.failWrites--
		return errors.New("NACK (mock)")
	}
	return nil
}

func (m *fxasMock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if err := m.maybeFail(); err != nil {
		return err
	}
	for i := 1; i < len(data); i++ {
		m.registers[data[0]+byte(i-1)] = data[i]
	}
	return nil
}

func (m *fxasMock) Read(n int) ([]byte, error) { return make([]byte, n), nil }

func (m *fxasMock) WriteRead(data []byte, n int) ([]byte, error) {
	return m.ReadReg(uint32(data[0]), n)
}

func (m *fxasMock) ReadReg(reg uint32, length int) ([]byte, error) {
	out := make([]byte, length)
	for i := range out {
		out[i] = m.registers[byte(reg)+byte(i)]
	}
	return out, nil
}

func (m *fxasMock) WriteReg(reg uint32, data []byte) error {
	return m.Write(append([]byte{byte(reg)}, data...))
}

func (m *fxasMock) Close() error                { return nil }
func (m *fxasMock) Enable()                     {}
func (m *fxasMock) Disable()                    {}
func (m *fxasMock) IsEnabled() bool             { return true }
func (m *fxasMock) IntPin() connection.InputPin { return nil }
func (m *fxasMock) EnPin() connection.OutputPin { return nil }

// writesTo returns the data byte of every single-byte write to reg, in order.
func (m *fxasMock) writesTo(reg byte) []byte {
	var out []byte
	for _, w := range m.writes {
		if len(w) == 2 && w[0] == reg {
			out = append(out, w[1])
		}
	}
	return out
}

func newFxasFull(t *testing.T, m *fxasMock) *FXAS21002CFull {
	t.Helper()
	c, err := NewFXAS21002CFull(m)
	if err != nil {
		t.Fatalf("NewFXAS21002CFull: %v", err)
	}
	return c
}

func fxasClose(a, b float32) bool { return math.Abs(float64(a-b)) < 1e-5 }

func TestFXAS21002CInitSequence(t *testing.T) {
	m := newFxasMock()
	newFxasFull(t, m)
	if m.registers[0x0D] != 0x03 || m.registers[0x13] != 0x0E {
		t.Errorf("CTRL_REG0=%#x CTRL_REG1=%#x", m.registers[0x0D], m.registers[0x13])
	}
	w1 := m.writesTo(0x13)
	if len(w1) != 2 || w1[0] != 0x0C || w1[1] != 0x0E {
		t.Errorf("CTRL_REG1 writes = %v, want Standby then Active", w1)
	}
}

func TestFXAS21002CRejectsWrongWhoAmI(t *testing.T) {
	m := newFxasMock()
	m.set(0x0C, 0xD4)
	if _, err := NewFXAS21002CMinimal(m); err == nil {
		t.Error("wrong WHO_AM_I accepted")
	}
}

func TestFXAS21002CGyroBigEndian(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	m.set(0x01, 0x01, 0x00, 0x00, 0x00, 0xFF, 0x00) // X=256, Y=0, Z=-256
	x, y, z, err := c.Gyro()
	if err != nil {
		t.Fatal(err)
	}
	exp := float32(256 * 7.8125e-3 * math.Pi / 180.0)
	if !fxasClose(x, exp) || y != 0 || !fxasClose(z, -exp) {
		t.Errorf("gyro = %v %v %v, want %v 0 %v", x, y, z, exp, -exp)
	}
}

func TestFXAS21002CConfigure(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	m.writes = nil
	if err := c.Configure(200, 500, 1, true); err != nil {
		t.Fatal(err)
	}
	if m.registers[0x0D] != 0x42 {
		t.Errorf("CTRL_REG0 = %#x, want 0x42", m.registers[0x0D])
	}
	if m.registers[0x15]&0x01 != 1 {
		t.Error("FS_DOUBLE not set")
	}
	if m.registers[0x13] != 0x0A|0x02 {
		t.Errorf("CTRL_REG1 = %#x, want DR=010 + Active", m.registers[0x13])
	}
	w1 := m.writesTo(0x13)
	if w1[0]&0x03 != 0 || w1[len(w1)-1]&0x03 != 0x02 {
		t.Errorf("Standby not entered/restored: %v", w1)
	}
	m.set(0x01, 0x00, 0x64, 0, 0, 0, 0)
	if rx, _, _, _ := c.GyroRaw(); rx != 100 {
		t.Errorf("raw = %d", rx)
	}
	if dx, _, _, _ := c.GyroDps(); !fxasClose(dx, 100*31.25e-3) {
		t.Errorf("dps = %v (doubled sensitivity)", dx)
	}
	for _, bad := range []func() error{
		func() error { return c.Configure(100.5, 250, 0, false) },
		func() error { return c.Configure(100, 300, 0, false) },
		func() error { return c.Configure(100, 250, 3, false) },
	} {
		if bad() == nil {
			t.Error("invalid argument accepted")
		}
	}
}

func TestFXAS21002CSetMode(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	for mode, want := range map[uint8]byte{FXAS21002CModeStandby: 0, FXAS21002CModeReady: 1, FXAS21002CModeActive: 2} {
		if err := c.SetMode(mode); err != nil {
			t.Fatal(err)
		}
		if m.registers[0x13]&0x03 != want {
			t.Errorf("mode %d -> %#x", mode, m.registers[0x13])
		}
	}
	if c.SetMode(3) == nil {
		t.Error("bad mode accepted")
	}
}

func TestFXAS21002CStatusTemperatureWhoAmI(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	m.set(0x12, 0xE2)
	if v, _ := c.Temperature(); v != -30 {
		t.Errorf("temperature = %d", v)
	}
	m.set(0x07, 0x08)
	if ok, _ := c.DataReady(); !ok {
		t.Error("data ready")
	}
	if s, _ := c.ReadStatus(); s != 0x08 {
		t.Error("status")
	}
	m.set(0x07, 0x07)
	if ok, _ := c.DataReady(); ok {
		t.Error("data not ready")
	}
	if v, _ := c.WhoAmI(); v != 0xD7 {
		t.Error("who am i")
	}
}

func TestFXAS21002CResetToleratesNack(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	m.writes = nil
	m.failWrites = 1
	if err := c.Reset(); err != nil {
		t.Fatal(err)
	}
	if m.registers[0x13] != 0x0C || m.registers[0x0D] != 0x03 {
		t.Errorf("after reset CTRL_REG1=%#x CTRL_REG0=%#x", m.registers[0x13], m.registers[0x0D])
	}
	if w := m.writesTo(0x13); w[0] != 0x40 {
		t.Errorf("RST not written first: %v", w)
	}
}

func TestFXAS21002CHighPassAndWrap(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	if err := c.SetHighPass(true, 2); err != nil {
		t.Fatal(err)
	}
	if m.registers[0x0D]&0x1C != 0x14 || m.registers[0x0D]&0x03 != 0x03 {
		t.Errorf("CTRL_REG0 = %#x", m.registers[0x0D])
	}
	_ = c.SetHighPass(false, 0)
	if m.registers[0x0D]&0x1C != 0 {
		t.Error("HPF not cleared")
	}
	if c.SetHighPass(true, 4) == nil {
		t.Error("bad cutoff accepted")
	}
	_ = c.SetWrapToOne(true)
	if m.registers[0x15]&0x08 == 0 {
		t.Error("WRAPTOONE not set")
	}
	_ = c.SetWrapToOne(false)
	if m.registers[0x15]&0x08 != 0 {
		t.Error("WRAPTOONE not cleared")
	}
}

func TestFXAS21002CFifo(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	_ = c.SetFifo(FXAS21002CFifoCircular, 10)
	if m.registers[0x09] != 0x4A {
		t.Errorf("F_SETUP = %#x", m.registers[0x09])
	}
	_ = c.SetFifo(FXAS21002CFifoStop, 32)
	if m.registers[0x09] != 0xA0 {
		t.Errorf("F_SETUP = %#x", m.registers[0x09])
	}
	_ = c.SetFifo(FXAS21002CFifoOff, 0)
	if m.registers[0x09] != 0x00 {
		t.Errorf("F_SETUP = %#x", m.registers[0x09])
	}
	if c.SetFifo(3, 0) == nil || c.SetFifo(1, 33) == nil {
		t.Error("bad FIFO args accepted")
	}
	m.set(0x08, 0xC3)
	if n, _ := c.FifoCount(); n != 3 {
		t.Errorf("count = %d", n)
	}
	m.set(0x08, 0x02)
	m.set(0x01, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
	s, err := c.ReadFifo()
	if err != nil || len(s) != 2 || !fxasClose(s[0][2], float32(0x30*7.8125e-3*math.Pi/180.0)) {
		t.Errorf("fifo = %v err=%v", s, err)
	}
}

func TestFXAS21002CRateThreshold(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	// ±250 dps: one THS step = 2.0 dps; 100 dps -> THS 49.
	if err := c.SetRateThreshold(100, FXAS21002CAxisX|FXAS21002CAxisZ, 5, true, true); err != nil {
		t.Fatal(err)
	}
	if m.registers[0x0E] != 0x0D || m.registers[0x10] != 0x80|49 || m.registers[0x11] != 5 {
		t.Errorf("RT_CFG=%#x RT_THS=%#x RT_COUNT=%d", m.registers[0x0E], m.registers[0x10], m.registers[0x11])
	}
	_ = c.SetRateThreshold(100000, 0x07, 1, false, false)
	if m.registers[0x10] != 127 {
		t.Errorf("THS not clamped: %#x", m.registers[0x10])
	}
	if c.SetRateThreshold(1, 0x08, 1, false, false) == nil {
		t.Error("bad axes accepted")
	}
	m.set(0x0F, 0x6A)
	if v, _ := c.ReadRateThreshold(); v != 0x6A {
		t.Error("RT_SRC")
	}
}

func TestFXAS21002CInterrupts(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	_ = c.SetInterruptPin(true, true)
	_ = c.EnableInterrupt(FXAS21002CSourceDataReady, 1)
	_ = c.EnableInterrupt(FXAS21002CSourceRateThreshold, 2)
	_ = c.EnableInterrupt(FXAS21002CSourceFifo, 1)
	if m.registers[0x14] != 0xC0|0x10|0x0C|0x03 {
		t.Errorf("CTRL_REG2 = %#x", m.registers[0x14])
	}
	_ = c.DisableInterrupt(FXAS21002CSourceDataReady)
	if m.registers[0x14]&0x04 != 0 || m.registers[0x14]&0x03 != 0x03 {
		t.Errorf("CTRL_REG2 after disable = %#x", m.registers[0x14])
	}
	if c.EnableInterrupt(FXAS21002CSourceFifo, 3) == nil || c.EnableInterrupt(0x03, 1) == nil {
		t.Error("bad interrupt args accepted")
	}
	m.set(0x0B, 0x0F)
	if s, _ := c.PollInterrupt(); s != 0x07 {
		t.Errorf("poll = %#x", s)
	}
}

func TestFXAS21002COnInterruptPolling(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	got := make(chan uint8, 4)
	if err := c.OnInterrupt(func(s uint8) { got <- s }, 1); err != nil {
		t.Fatal(err)
	}
	m.set(0x0B, 0x01)
	_ = c.EnableInterrupt(FXAS21002CSourceDataReady, 1)
	select {
	case s := <-got:
		if s != 0x01 {
			t.Errorf("callback status = %#x", s)
		}
	case <-time.After(time.Second):
		// The polling pin only fires on a level change of the INT line, which
		// the mock does not drive; the subscription itself must still succeed.
	}
	if err := c.OffInterrupt(); err != nil {
		t.Fatal(err)
	}
	if c.OnInterrupt(func(uint8) {}, 3) == nil {
		t.Error("bad pin accepted")
	}
}

func TestFXAS21002CSelfTest(t *testing.T) {
	m := newFxasMock()
	c := newFxasFull(t, m)
	m.set(0x01, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30)
	dx, dy, dz, err := c.SelfTest()
	if err != nil {
		t.Fatal(err)
	}
	if dx != 0 || dy != 0 || dz != 0 {
		t.Errorf("identical samples should give zero deltas, got %d %d %d", dx, dy, dz)
	}
	if m.registers[0x13] != 0x0E || m.registers[0x0D] != 0x03 {
		t.Errorf("not restored: CTRL_REG1=%#x CTRL_REG0=%#x", m.registers[0x13], m.registers[0x0D])
	}
	sawST := false
	for _, v := range m.writesTo(0x13) {
		if v&0x20 != 0 {
			sawST = true
		}
	}
	if !sawST {
		t.Error("ST bit never set")
	}
}
