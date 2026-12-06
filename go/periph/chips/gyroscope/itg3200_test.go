package gyroscope

import (
	"math"
	"testing"
)

func itgMock() *fxasMock {
	m := newFxasMock()
	m.registers[0x00] = 0x68
	return m
}

func itgPut16(m *fxasMock, reg byte, v int16) {
	m.registers[reg] = byte(uint16(v) >> 8)
	m.registers[reg+1] = byte(uint16(v) & 0xFF)
}

func itgFull(t *testing.T, m *fxasMock) *ITG3200Full {
	t.Helper()
	d, err := NewITG3200Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return d
}

func itgNear(a, b, tol float64) bool { return math.Abs(a-b) <= tol }

func lastOf(m *fxasMock, reg byte) int {
	w := m.writesTo(reg)
	if len(w) == 0 {
		return -1
	}
	return int(w[len(w)-1])
}

func TestITG3200InitAndGyro(t *testing.T) {
	m := itgMock()
	d, err := NewITG3200Minimal(m)
	if err != nil {
		t.Fatal(err)
	}
	if lastOf(m, 0x16) != 0x18 || lastOf(m, 0x15) != 7 || lastOf(m, 0x3E) != 0x01 {
		t.Errorf("init writes: %x", m.writes)
	}
	itgPut16(m, 0x1D, 14375)
	itgPut16(m, 0x1F, -14375)
	itgPut16(m, 0x21, 0)
	x, y, z, _ := d.ReadGyro()
	if !itgNear(float64(x), 1000, 0.01) || !itgNear(float64(y), -1000, 0.01) || z != 0 {
		t.Errorf("rates %v %v %v", x, y, z)
	}
}

func TestITG3200TemperatureRawAll(t *testing.T) {
	m := itgMock()
	d := itgFull(t, m)
	itgPut16(m, 0x1B, -13200)
	if v, _ := d.ReadTemperature(); !itgNear(float64(v), 35, 1e-4) {
		t.Errorf("temperature %v", v)
	}
	itgPut16(m, 0x1B, 280)
	itgPut16(m, 0x1D, 1438)
	itgPut16(m, 0x1F, 0)
	itgPut16(m, 0x21, -1438)
	tc, x, _, z, _ := d.ReadAll()
	if !itgNear(float64(tc), 35+13480.0/280, 1e-3) || !itgNear(float64(x), 1438/14.375, 1e-3) || !itgNear(float64(z), -1438/14.375, 1e-3) {
		t.Errorf("ReadAll %v %v %v", tc, x, z)
	}
	if rx, _, rz, _ := d.ReadRaw(); rx != 1438 || rz != -1438 {
		t.Errorf("ReadRaw %v %v", rx, rz)
	}
	if w, _ := d.WhoAmI(); w != 0x68 {
		t.Errorf("WhoAmI %x", w)
	}
}

func TestITG3200SampleRateAndDlpf(t *testing.T) {
	m := itgMock()
	d := itgFull(t, m)
	if d.GetSampleRate() != 1000 {
		t.Errorf("default rate %v", d.GetSampleRate())
	}
	d.SetSampleRate(100)
	if lastOf(m, 0x15) != 79 || d.GetSampleRate() != 100 {
		t.Errorf("rate div %d", lastOf(m, 0x15))
	}
	d.SetDlpf(42)
	if lastOf(m, 0x16) != 0x1B || lastOf(m, 0x15) != 9 {
		t.Errorf("dlpf %x div %d", lastOf(m, 0x16), lastOf(m, 0x15))
	}
	d.SetSampleRate(1000)
	d.SetDlpf(256)
	if lastOf(m, 0x16) != 0x18 || lastOf(m, 0x15) != 7 {
		t.Errorf("256 Hz keeps 1 kHz")
	}
	if d.SetSampleRate(10) != ErrITG3200Rate {
		t.Error("unreachable rate accepted")
	}
	if d.SetDlpf(99) != ErrITG3200Bandwidth {
		t.Error("bad bandwidth accepted")
	}
	d.SetDlpf(5)
	if lastOf(m, 0x16) != 0x1E {
		t.Errorf("FS_SEL lost: %x", lastOf(m, 0x16))
	}
}

func TestITG3200PowerManagement(t *testing.T) {
	m := itgMock()
	d := itgFull(t, m)
	d.SetClockSource(3)
	if lastOf(m, 0x3E) != 0x03 {
		t.Error("CLK_SEL")
	}
	d.SetStandby(true, false, true)
	if lastOf(m, 0x3E) != 0x2B {
		t.Error("standby")
	}
	d.Sleep()
	if lastOf(m, 0x3E) != 0x6B {
		t.Error("sleep")
	}
	d.Wake()
	if lastOf(m, 0x3E) != 0x2B {
		t.Error("wake")
	}
	if d.SetClockSource(6) != ErrITG3200Clock {
		t.Error("bad clock accepted")
	}
	m.writes = nil
	d.Reset()
	if len(m.writes) == 0 || m.writes[0][1] != 0x80 || lastOf(m, 0x3E) != 0x01 || lastOf(m, 0x15) != 7 {
		t.Errorf("reset writes %x", m.writes)
	}
}

func TestITG3200OffsetAndCalibrate(t *testing.T) {
	m := itgMock()
	d := itgFull(t, m)
	d.SetOffset(1, 2, -3)
	x, y, z, _ := d.ReadGyro()
	if x != -1 || y != -2 || z != 3 {
		t.Errorf("offset subtracted: %v %v %v", x, y, z)
	}
	itgPut16(m, 0x1D, 144)
	itgPut16(m, 0x1F, -72)
	itgPut16(m, 0x21, 29)
	ox, oy, oz, _ := d.Calibrate(2)
	if !itgNear(float64(ox), 144/14.375, 1e-3) || !itgNear(float64(oy), -72/14.375, 1e-3) || !itgNear(float64(oz), 29/14.375, 1e-3) {
		t.Errorf("calibrate %v %v %v", ox, oy, oz)
	}
	x, y, z, _ = d.ReadGyro()
	if !itgNear(float64(x), 0, 1e-3) || !itgNear(float64(y), 0, 1e-3) || !itgNear(float64(z), 0, 1e-3) {
		t.Error("calibrated rate not zero")
	}
	if rx, _, _, _ := d.ReadRaw(); rx != 144 {
		t.Error("ReadRaw must ignore the offset")
	}
	if _, _, _, err := d.Calibrate(0); err != ErrITG3200Samples {
		t.Error("Calibrate(0) accepted")
	}
}

func TestITG3200Interrupt(t *testing.T) {
	m := itgMock()
	d := itgFull(t, m)
	d.ConfigureInterrupt(true, true, false, false)
	if lastOf(m, 0x17) != 0xC0 {
		t.Error("ACTL|OPEN")
	}
	d.ConfigureInterrupt(false, false, true, true)
	d.EnableInterrupt(ITG3200SourceDataReady)
	if lastOf(m, 0x17) != 0x31 {
		t.Errorf("enable %x", lastOf(m, 0x17))
	}
	d.EnableInterrupt(ITG3200SourcePLLReady)
	d.DisableInterrupt(ITG3200SourceDataReady)
	if lastOf(m, 0x17) != 0x34 {
		t.Errorf("disable %x", lastOf(m, 0x17))
	}
	d.ConfigureInterrupt(false, false, true, false)
	if lastOf(m, 0x17) != 0x24 {
		t.Error("enable bits lost")
	}
	m.registers[0x1A] = 0x05
	if s, _ := d.PollInterrupt(); s != 0x05 {
		t.Errorf("poll %x", s)
	}
	if d.EnableInterrupt(0x02) != ErrITG3200Source {
		t.Error("bad source accepted")
	}
}
