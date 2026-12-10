package imu

import (
	"bytes"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// lsmMock models the LSM6DSL: SW_RESET self-clears, the status register always
// reports data, the self-test shifts the outputs and FIFO_DATA is a queue.
type lsmMock struct {
	regs    map[byte]byte
	log     [][]byte
	fifo    []byte
	stShift bool
}

func lsmLe(vals ...int16) []byte {
	var out []byte
	for _, v := range vals {
		out = append(out, byte(uint16(v)), byte(uint16(v)>>8))
	}
	return out
}

func newLsmMock() *lsmMock {
	m := &lsmMock{regs: map[byte]byte{}, stShift: true}
	m.regs[regLsmWhoAmI] = whoAmILsm6dslValue
	m.regs[regLsmStatus] = 0x07
	return m
}

func (m *lsmMock) set(reg byte, values ...byte) {
	for i, v := range values {
		m.regs[reg+byte(i)] = v
	}
}

func (m *lsmMock) wrote(want ...byte) bool {
	for _, w := range m.log {
		if bytes.Equal(w, want) {
			return true
		}
	}
	return false
}

// last returns the last value written to a register, -1 if never written.
func (m *lsmMock) last(reg byte) int {
	v := -1
	for _, w := range m.log {
		if len(w) == 2 && w[0] == reg {
			v = int(w[1])
		}
	}
	return v
}

func (m *lsmMock) count(reg byte) int {
	n := 0
	for _, w := range m.log {
		if len(w) == 2 && w[0] == reg {
			n++
		}
	}
	return n
}

func (m *lsmMock) Write(data []byte) error {
	m.log = append(m.log, append([]byte(nil), data...))
	for i := 1; i < len(data); i++ {
		m.regs[data[0]+byte(i-1)] = data[i]
	}
	if len(data) == 2 && data[0] == regLsmCtrl3C {
		m.regs[regLsmCtrl3C] = data[1] &^ 0x01
	}
	if len(data) == 2 && data[0] == regLsmCtrl5C && m.stShift {
		switch on := data[1] & 0x0F; {
		case on&0x01 != 0:
			m.set(regLsmOutxLXl, lsmLe(3278, 3278, 3278)...)
		case on&0x04 != 0:
			m.set(regLsmOutxLG, lsmLe(4286, 4286, 4286)...)
		default:
			m.set(regLsmOutxLXl, lsmLe(0, 0, 0)...)
			m.set(regLsmOutxLG, lsmLe(0, 0, 0)...)
		}
	}
	return nil
}

func (m *lsmMock) Read(n int) ([]byte, error) { return make([]byte, n), nil }

func (m *lsmMock) WriteRead(data []byte, n int) ([]byte, error) {
	out := make([]byte, n)
	for i := 0; i < n; i++ {
		if data[0] == regLsmFifoData {
			if len(m.fifo) > 0 {
				out[i] = m.fifo[0]
				m.fifo = m.fifo[1:]
			}
		} else {
			out[i] = m.regs[data[0]+byte(i)]
		}
	}
	return out, nil
}

func (m *lsmMock) ReadReg(reg uint32, length int) ([]byte, error) {
	return m.WriteRead([]byte{byte(reg)}, length)
}

func (m *lsmMock) WriteReg(reg uint32, data []byte) error {
	return m.Write(append([]byte{byte(reg)}, data...))
}

func (m *lsmMock) Close() error                { return nil }
func (m *lsmMock) Enable()                     {}
func (m *lsmMock) Disable()                    {}
func (m *lsmMock) IsEnabled() bool             { return true }
func (m *lsmMock) IntPin() connection.InputPin { return nil }
func (m *lsmMock) EnPin() connection.OutputPin { return nil }

func newLSM(t *testing.T) (*lsmMock, *LSM6DSLFull) {
	t.Helper()
	m := newLsmMock()
	s, err := NewLSM6DSLFull(m)
	if err != nil {
		t.Fatalf("NewLSM6DSLFull: %v", err)
	}
	return m, s
}

func lsmNear(a, b, tol float64) bool { return math.Abs(a-b) < tol }

func TestLSM6DSLInit(t *testing.T) {
	m, _ := newLSM(t)
	if !bytes.Equal(m.log[0], []byte{regLsmCtrl3C, 0x01}) {
		t.Errorf("first write = %v", m.log[0])
	}
	if !m.wrote(regLsmCtrl3C, 0x44) || !m.wrote(regLsmCtrl1Xl, 0x40) {
		t.Error("init writes missing")
	}
	if !bytes.Equal(m.log[len(m.log)-1], []byte{regLsmCtrl2G, 0x40}) {
		t.Errorf("last init write = %v", m.log[len(m.log)-1])
	}
}

func TestLSM6DSLWhoAmIMismatch(t *testing.T) {
	m := newLsmMock()
	m.regs[regLsmWhoAmI] = 0x00
	if _, err := NewLSM6DSLFull(m); err == nil {
		t.Error("expected WHO_AM_I error")
	}
}

func TestLSM6DSLAccelGyro(t *testing.T) {
	m, s := newLSM(t)
	m.set(regLsmOutxLXl, lsmLe(16384, -8192, 0)...)
	x, y, z, err := s.Accel()
	if err != nil || !lsmNear(float64(x), 16384*0.061/1000*lsmG, 1e-3) ||
		!lsmNear(float64(y), -8192*0.061/1000*lsmG, 1e-3) || z != 0 {
		t.Errorf("accel = %v %v %v (%v)", x, y, z, err)
	}
	m.set(regLsmOutxLG, lsmLe(1000, -2000, 0)...)
	x, y, _, err = s.Gyro()
	if err != nil || !lsmNear(float64(x), 1000*8.75/1000*lsmDegRad, 1e-4) ||
		!lsmNear(float64(y), -2000*8.75/1000*lsmDegRad, 1e-4) {
		t.Errorf("gyro = %v %v (%v)", x, y, err)
	}
}

func TestLSM6DSLRawReadAllTemperature(t *testing.T) {
	m, s := newLSM(t)
	m.set(regLsmOutTempL, lsmLe(512, 1, 2, 3, 4, 5, 6)...)
	a, g, tc, err := s.ReadAll()
	if err != nil || !lsmNear(float64(tc), 27, 1e-3) || !lsmNear(float64(g[0]), 8.75/1000*lsmDegRad, 1e-5) ||
		!lsmNear(float64(a[2]), 6*0.061/1000*lsmG, 1e-5) {
		t.Errorf("readAll = %v %v %v (%v)", a, g, tc, err)
	}
	if tt, _ := s.Temperature(); !lsmNear(float64(tt), 27, 1e-3) {
		t.Errorf("temperature = %v", tt)
	}
	m.set(regLsmOutxLXl, lsmLe(16384, -8192, 0)...)
	if x, y, z, _ := s.AccelRaw(); x != 16384 || y != -8192 || z != 0 {
		t.Errorf("accel raw = %v %v %v", x, y, z)
	}
	m.set(regLsmOutxLG, lsmLe(1000, -2000, 0)...)
	if x, y, z, _ := s.GyroRaw(); x != 1000 || y != -2000 || z != 0 {
		t.Errorf("gyro raw = %v %v %v", x, y, z)
	}
	m.set(regLsmStatus, 0x05)
	if xl, g2, tt, _ := s.DataReady(); !xl || g2 || !tt {
		t.Errorf("data ready = %v %v %v", xl, g2, tt)
	}
}

func TestLSM6DSLConfigure(t *testing.T) {
	m, s := newLSM(t)
	_ = s.ConfigureAccel(3, 6, false)
	if m.last(regLsmCtrl1Xl) != 0x64 {
		t.Errorf("ctrl1 = %x", m.last(regLsmCtrl1Xl))
	}
	m.set(regLsmOutxLXl, lsmLe(1000, 0, 0)...)
	if x, _, _, _ := s.Accel(); !lsmNear(float64(x), 1000*0.488/1000*lsmG, 1e-3) {
		t.Errorf("accel ±16 g = %v", x)
	}
	_ = s.ConfigureAccel(1, 4, false)
	if m.last(regLsmCtrl1Xl) != 0x48 {
		t.Errorf("ctrl1 ±4 g = %x", m.last(regLsmCtrl1Xl))
	}
	_ = s.ConfigureAccel(0, 11, false)
	if m.last(regLsmCtrl6C)&0x10 == 0 {
		t.Error("low-power flag missing for odr 11")
	}
	_ = s.ConfigureAccel(0, 4, false)
	if m.last(regLsmCtrl6C)&0x10 != 0 {
		t.Error("low-power flag not cleared")
	}
	_ = s.ConfigureGyro(0, 3, false)
	if m.last(regLsmCtrl2G) != 0x32 {
		t.Errorf("gyro ±125 = %x", m.last(regLsmCtrl2G))
	}
	_ = s.ConfigureGyro(4, 7, true)
	if m.last(regLsmCtrl2G) != 0x7C || m.last(regLsmCtrl7G)&0x80 == 0 {
		t.Errorf("gyro ±2000 = %x ctrl7 = %x", m.last(regLsmCtrl2G), m.last(regLsmCtrl7G))
	}
	m.set(regLsmOutxLG, lsmLe(100, 0, 0)...)
	if x, _, _, _ := s.Gyro(); !lsmNear(float64(x), 100*70.0/1000*lsmDegRad, 1e-4) {
		t.Errorf("gyro ±2000 sens = %v", x)
	}
	if s.ConfigureAccel(4, 4, false) == nil || s.ConfigureGyro(5, 4, false) == nil {
		t.Error("expected invalid-argument errors")
	}
}

func TestLSM6DSLFiltersTimestampOffsets(t *testing.T) {
	m, s := newLSM(t)
	_ = s.ConfigureAccelFilters(true, true, true, 2, false, true)
	if m.last(regLsmCtrl1Xl)&0x03 != 0x03 || m.last(regLsmCtrl8Xl) != 0xC8 || m.last(regLsmCtrl10C)&0x04 == 0 {
		t.Errorf("accel filters: %x %x %x", m.last(regLsmCtrl1Xl), m.last(regLsmCtrl8Xl), m.last(regLsmCtrl10C))
	}
	_ = s.ConfigureAccelFilters(false, false, false, 0, false, false)
	if m.last(regLsmCtrl10C)&0x04 != 0 {
		t.Error("FUNC_EN not cleared")
	}
	_ = s.ConfigureGyroFilters(true, 2, true, 3)
	if m.last(regLsmCtrl4C)&0x02 == 0 || m.last(regLsmCtrl6C)&0x03 != 0x02 || m.last(regLsmCtrl7G)&0x70 != 0x70 {
		t.Error("gyro filters wrong")
	}
	_ = s.SetGyroSleep(true)
	if m.last(regLsmCtrl4C)&0x40 == 0 {
		t.Error("gyro sleep missing")
	}
	_ = s.EnableTimestamp(true, true)
	if m.last(regLsmCtrl10C)&0x20 == 0 || m.last(regLsmWakeUpDur)&0x10 == 0 {
		t.Error("timestamp enable wrong")
	}
	m.set(regLsmTimestamp0, 1, 2, 3)
	if ts, _ := s.Timestamp(); ts != 0x030201 {
		t.Errorf("timestamp = %x", ts)
	}
	_ = s.ResetTimestamp()
	if m.last(regLsmTimestamp2) != 0xAA {
		t.Error("timestamp reset missing")
	}
	_ = s.SetAccelOffset(lsmG*0.0625, 0, lsmG*0.0625)
	if m.last(regLsmXOfsUsr) != 64 || m.last(regLsmXOfsUsr+2) != 0xC0 || m.last(regLsmCtrl6C)&0x08 != 0 {
		t.Errorf("fine offset: %x %x %x", m.last(regLsmXOfsUsr), m.last(regLsmXOfsUsr+2), m.last(regLsmCtrl6C))
	}
	_ = s.SetAccelOffset(lsmG, 0, 0)
	if m.last(regLsmXOfsUsr) != 64 || m.last(regLsmCtrl6C)&0x08 == 0 {
		t.Errorf("coarse offset: %x %x", m.last(regLsmXOfsUsr), m.last(regLsmCtrl6C))
	}
}

func TestLSM6DSLFifo(t *testing.T) {
	m, s := newLSM(t)
	m.log = nil
	_ = s.ConfigureFifo(6, 4, 1, 2, 300, true, true)
	if !bytes.Equal(m.log[0], []byte{regLsmFifoCtrl5, 0}) || m.last(regLsmFifoCtrl1) != 300&0xFF ||
		m.last(regLsmFifoCtrl2) != 0x09 || m.last(regLsmFifoCtrl3) != 0x0A ||
		m.last(regLsmFifoCtrl4) != 0x88 || m.last(regLsmFifoCtrl5) != 0x26 {
		t.Errorf("fifo config log = %v", m.log)
	}
	m.set(regLsmFifoStatus1, 0x03, 0x01, 0x05, 0x01)
	if n, _ := s.FifoCount(); n != 0x103 {
		t.Errorf("fifo count = %x", n)
	}
	if p, _ := s.FifoPattern(); p != 0x105 {
		t.Errorf("fifo pattern = %x", p)
	}
	m.set(regLsmFifoStatus2, 0xA0)
	if st, _ := s.FifoStatus(); st != 0xA0 {
		t.Errorf("fifo status = %x", st)
	}
	m.set(regLsmFifoStatus1, 0x02, 0x00)
	m.fifo = []byte{1, 2, 3, 4}
	if b, _ := s.ReadFifo(-1); !bytes.Equal(b, []byte{1, 2, 3, 4}) {
		t.Errorf("read fifo = %v", b)
	}
	m.set(regLsmFifoStatus1, 0x05, 0x00)
	if b, _ := s.ReadFifo(1); len(b) != 2 {
		t.Errorf("read fifo limit = %v", b)
	}
	m.log = nil
	_ = s.ResetFifo()
	if m.count(regLsmFifoCtrl5) != 2 || m.last(regLsmFifoCtrl5) != 0x26 {
		t.Error("fifo reset wrong")
	}
	_ = s.ConfigureFifo(0, 4, 1, 1, 0, false, false)
	if m.last(regLsmFifoCtrl5) != 0 {
		t.Error("bypass wrong")
	}
	if s.ConfigureFifo(2, 4, 1, 1, 0, false, false) == nil {
		t.Error("expected invalid mode error")
	}
}

func TestLSM6DSLEmbeddedFunctions(t *testing.T) {
	m, s := newLSM(t)
	_ = s.ConfigureWakeUp(0.5, 2, false)
	if m.last(regLsmWakeUpThs) != 16 || m.last(regLsmWakeUpDur)&0x60 != 0x40 || m.last(regLsmTapCfg)&0x90 != 0x90 {
		t.Error("wake-up wrong")
	}
	_ = s.ConfigureFreeFall(300, 35)
	if m.last(regLsmFreeFall) != (35&0x1F)<<3|3 || m.last(regLsmWakeUpDur)&0x80 == 0 {
		t.Error("free fall wrong")
	}
	_ = s.ConfigureTap(1.0, 0x05, 1, 2, 5, true)
	if m.last(regLsmTapThs6D)&0x1F != 16 || m.last(regLsmTapCfg)&0x0E != 0x0A || m.last(regLsmIntDur2) != 0x59 ||
		m.last(regLsmWakeUpThs)&0x80 == 0 {
		t.Error("tap wrong")
	}
	m.set(regLsmWakeUpSrc+1, 0x3C)
	if c, a, n, _ := s.TapStatus(); c != 2 || a != 1 || !n {
		t.Errorf("tap status = %v %v %v", c, a, n)
	}
	m.set(regLsmWakeUpSrc+1, 0x21)
	if c, a, n, _ := s.TapStatus(); c != 1 || a != 4 || n {
		t.Errorf("tap status = %v %v %v", c, a, n)
	}
	_ = s.ConfigureOrientation(60, true)
	if m.last(regLsmTapThs6D)&0xE0 != 0xC0 {
		t.Error("orientation wrong")
	}
	m.set(regLsmWakeUpSrc+2, 0x42)
	if o, _ := s.Orientation(); o != 0x42 {
		t.Errorf("orientation = %x", o)
	}
	_ = s.ConfigureInactivity(2, 3)
	if m.last(regLsmTapCfg)&0x60 != 0x40 || m.last(regLsmWakeUpDur)&0x0F != 3 {
		t.Error("inactivity wrong")
	}
	if s.ConfigureInactivity(4, 0) == nil {
		t.Error("expected invalid mode error")
	}
}

func TestLSM6DSLPedometerTiltSignificantMotion(t *testing.T) {
	m, s := newLSM(t)
	m.log = nil
	_ = s.ConfigurePedometer(20, true, 10, 5)
	if !m.wrote(regLsmFuncCfgAccess, 0x80) || !m.wrote(lsmBankAPedoThs, 0x94) || !m.wrote(lsmBankAPedoDeb, 0x55) ||
		m.last(regLsmFuncCfgAccess) != 0 || m.log[0][1]&0xF0 != 0 {
		t.Errorf("pedometer log = %v", m.log)
	}
	_ = s.EnablePedometer(true)
	if m.last(regLsmCtrl10C)&0x14 != 0x14 {
		t.Error("pedometer enable wrong")
	}
	_ = s.EnableTilt(true)
	if m.last(regLsmCtrl10C)&0x0C != 0x0C {
		t.Error("tilt enable wrong")
	}
	_ = s.EnablePedometer(false)
	if m.last(regLsmCtrl10C)&0x04 == 0 {
		t.Error("FUNC_EN dropped while tilt is on")
	}
	_ = s.EnableTilt(false)
	if m.last(regLsmCtrl10C)&0x04 != 0 {
		t.Error("FUNC_EN not cleared")
	}
	m.log = nil
	_ = s.ConfigureSignificantMotion(10)
	if !m.wrote(lsmBankASmThs, 0x0A) {
		t.Error("SM_THS missing")
	}
	_ = s.EnableSignificantMotion(true)
	if m.last(regLsmCtrl10C)&0x05 != 0x05 {
		t.Error("significant motion enable wrong")
	}
	m.set(regLsmStepCounter, 0x34, 0x12)
	if n, _ := s.StepCount(); n != 0x1234 {
		t.Errorf("step count = %x", n)
	}
	m.log = nil
	_ = s.ResetStepCount()
	if m.count(regLsmCtrl10C) != 2 || m.last(regLsmCtrl10C)&0x02 != 0 {
		t.Error("step reset wrong")
	}
}

func TestLSM6DSLSelfTest(t *testing.T) {
	m, s := newLSM(t)
	ok, d, err := s.SelfTestAccel()
	if err != nil || !ok || !lsmNear(float64(d[0]), 3278*0.061/1000*lsmG, 0.01) {
		t.Errorf("accel self-test = %v %v %v", ok, d, err)
	}
	ok, _, err = s.SelfTestGyro()
	if err != nil || !ok {
		t.Errorf("gyro self-test = %v %v", ok, err)
	}
	m.stShift = false
	ok, _, _ = s.SelfTestAccel()
	if ok {
		t.Error("self-test should fail without output shift")
	}
	if m.last(regLsmCtrl5C) != 0 || m.last(regLsmCtrl1Xl) != 0x40 {
		t.Error("self-test did not restore the configuration")
	}
}

func TestLSM6DSLInterrupts(t *testing.T) {
	m, s := newLSM(t)
	m.log = nil
	_ = s.EnableInterrupt(LSM6DSLSourceDataReadyXL, 1)
	if m.last(regLsmInt1Ctrl) != 0x01 {
		t.Error("INT1 drdy wrong")
	}
	_ = s.EnableInterrupt(LSM6DSLSourceFifoThreshold, 2)
	if m.last(regLsmInt2Ctrl) != 0x08 {
		t.Error("INT2 fth wrong")
	}
	_ = s.EnableInterrupt(LSM6DSLSourceSingleTap, 1)
	if m.last(regLsmMd1Cfg) != 0x40 {
		t.Error("MD1 tap wrong")
	}
	_ = s.EnableInterrupt(LSM6DSLSourceStepDetected, 1)
	if m.last(regLsmInt1Ctrl) != 0x81 {
		t.Error("INT1 step wrong")
	}
	if s.EnableInterrupt(LSM6DSLSourceStepDetected, 2) == nil || s.EnableInterrupt(0x0003, 1) == nil {
		t.Error("expected invalid-argument errors")
	}
	_ = s.DisableInterrupt(LSM6DSLSourceSingleTap, 1)
	if m.last(regLsmMd1Cfg) != 0 || m.last(regLsmTapCfg)&0x80 != 0 {
		t.Error("tap disable wrong")
	}
	_ = s.ConfigureInterruptPins(true, true, true, true, true)
	if m.last(regLsmCtrl3C)&0x30 != 0x30 || m.last(regLsmTapCfg)&0x01 == 0 || m.last(regLsmDrdyPulse) != 0x80 ||
		m.last(regLsmCtrl4C)&0x20 == 0 {
		t.Error("interrupt pins wrong")
	}
	m.set(regLsmWakeUpSrc, 0x28, 0x20, 0x40, 0x07)
	m.set(regLsmFifoStatus2, 0xE0)
	m.set(regLsmFuncSrc1, 0x78)
	want := LSM6DSLSourceDataReadyXL | LSM6DSLSourceDataReadyG | LSM6DSLSourceDataReadyTemp |
		LSM6DSLSourceFifoThreshold | LSM6DSLSourceFifoOverrun | LSM6DSLSourceFifoFull | LSM6DSLSourceWakeUp |
		LSM6DSLSourceFreeFall | LSM6DSLSourceSingleTap | LSM6DSLSourceOrientation | LSM6DSLSourceTilt |
		LSM6DSLSourceStepDetected | LSM6DSLSourceSignificantMotion | LSM6DSLSourceStepOverflow
	if got, err := s.PollInterrupt(); err != nil || got != want {
		t.Errorf("poll = %x want %x (%v)", got, want, err)
	}
}

func TestLSM6DSLReset(t *testing.T) {
	m, s := newLSM(t)
	_ = s.ConfigureAccel(3, 6, false)
	m.log = nil
	if err := s.Reset(); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(m.log[0], []byte{regLsmCtrl3C, 0x01}) {
		t.Error("reset write missing")
	}
	m.set(regLsmOutxLXl, lsmLe(16384, 0, 0)...)
	if x, _, _, _ := s.Accel(); !lsmNear(float64(x), 16384*0.061/1000*lsmG, 1e-3) {
		t.Errorf("sensitivity not reset: %v", x)
	}
}
