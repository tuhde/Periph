package temperature

import (
	"bytes"
	"errors"
	"math"
	"testing"
)

// newTMP007Connection reuses the word-addressed fake from mcp9808_test.go,
// preloaded with the TMP007 power-on register values.
func newTMP007Connection() *wordConnection {
	return &wordConnection{words: map[uint8]uint16{0x1F: 0x0078, 0x02: 0x1140, 0x04: 0x4000, 0x05: 0x0000}}
}

func newTMP007Full(t *testing.T, m *wordConnection) *TMP007Full {
	t.Helper()
	d, err := NewTMP007Full(m)
	if err != nil {
		t.Fatal(err)
	}
	return d
}

func tmp007Last(m *wordConnection, reg uint8) int {
	w := m.writesTo(reg)
	for i := len(w) - 1; i >= 0; i-- {
		if len(w[i]) == 3 {
			return int(w[i][1])<<8 | int(w[i][2])
		}
	}
	return -1
}

func tmp007Near(a, b, tol float64) bool { return math.Abs(a-b) <= tol }

func TestTMP007InitChecksDeviceID(t *testing.T) {
	m := newTMP007Connection()
	if _, err := NewTMP007Minimal(m); err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 1 || !bytes.Equal(m.writes[0], []byte{0x1F}) {
		t.Errorf("init: got % X, want one DEVICE_ID pointer read", m.writes)
	}
	bad := newTMP007Connection()
	bad.set(0x1F, 0x0000)
	if _, err := NewTMP007Minimal(bad); !errors.Is(err, ErrTMP007WrongDevice) {
		t.Errorf("wrong ID: got %v", err)
	}
}

func TestTMP007TemperatureDecoding(t *testing.T) {
	m := newTMP007Connection()
	d, _ := NewTMP007Minimal(m)
	for _, c := range []struct {
		raw  uint16
		want float32
	}{
		{0x0C80, 25.0}, {0x3200, 100.0}, {0xE000, -64.0}, {0xFFFC, -0.03125}, {0x0004, 0.03125},
	} {
		m.set(0x03, c.raw)
		if got, err := d.ObjectTemperature(); err != nil || got != c.want {
			t.Errorf("TOBJ 0x%04X: got %v (%v), want %v", c.raw, got, err, c.want)
		}
	}
	m.set(0x03, 0x3201)
	if _, err := d.ObjectTemperature(); !errors.Is(err, ErrTMP007DataInvalid) {
		t.Errorf("nDV: got %v", err)
	}
	m.set(0x01, 0x0C80)
	if got, _ := d.DieTemperature(); got != 25.0 {
		t.Errorf("TDIE: got %v", got)
	}
	m.set(0x01, 0xF300)
	if got, _ := d.DieTemperature(); got != -26.0 {
		t.Errorf("TDIE negative: got %v", got)
	}
}

func TestTMP007RawVoltageAndFlags(t *testing.T) {
	m := newTMP007Connection()
	d := newTMP007Full(t, m)
	m.set(0x03, 0x3200)
	m.set(0x01, 0x1900)
	m.set(0x00, 0x0100)
	if v, _ := d.ObjectTemperatureRaw(); v != 0x0C80 {
		t.Errorf("raw object: %d", v)
	}
	if v, _ := d.DieTemperatureRaw(); v != 0x0640 {
		t.Errorf("raw die: %d", v)
	}
	if v, _ := d.SensorVoltage(); !tmp007Near(float64(v), 256*156.25e-9, 1e-9) {
		t.Errorf("voltage: %v", v)
	}
	m.set(0x00, 0xFF00)
	if v, _ := d.SensorVoltage(); !tmp007Near(float64(v), -256*156.25e-9, 1e-9) {
		t.Errorf("voltage negative: %v", v)
	}
	if ok, _ := d.DataValid(); !ok {
		t.Error("DataValid should be true")
	}
	m.set(0x03, 0x3201)
	if ok, _ := d.DataValid(); ok {
		t.Error("DataValid should be false with nDV set")
	}
	if ok, _ := d.DataReady(); !ok {
		t.Error("DataReady should be true")
	}
	m.set(0x04, 0x0000)
	if ok, _ := d.DataReady(); ok {
		t.Error("DataReady should be false")
	}
	m.set(0x04, 0xE200)
	if s, _ := d.ReadStatus(); s != 0xE200 {
		t.Errorf("status: 0x%04X", s)
	}
	if id, _ := d.DeviceID(); id != 0x0078 {
		t.Errorf("device id: 0x%04X", id)
	}
}

func TestTMP007ConfigReadModifyWrite(t *testing.T) {
	m := newTMP007Connection()
	d := newTMP007Full(t, m)
	d.SetConversionRate(3)
	if tmp007Last(m, 0x02) != 0x1140|3<<9 {
		t.Errorf("rate 3: 0x%04X", tmp007Last(m, 0x02))
	}
	if ct, _ := d.ConversionTime(); ct != 2.01 {
		t.Errorf("conversion time: %v", ct)
	}
	d.SetConversionRate(7)
	if tmp007Last(m, 0x02) != 0x1140|7<<9 {
		t.Errorf("rate 7 should replace the old bits: 0x%04X", tmp007Last(m, 0x02))
	}
	if err := d.SetConversionRate(8); !errors.Is(err, ErrTMP007Rate) {
		t.Errorf("rate 8: %v", err)
	}
	d.SetTransientCorrection(false)
	if v := tmp007Last(m, 0x02); v&0x0040 != 0 || v&0x1000 == 0 {
		t.Errorf("TC off: 0x%04X", v)
	}
	d.SetTransientCorrection(true)
	if tmp007Last(m, 0x02)&0x0040 == 0 {
		t.Error("TC on")
	}
	d.SetAlertMode(true)
	if tmp007Last(m, 0x02)&0x0020 == 0 {
		t.Error("comparator mode")
	}
	d.SetAlertMode(false)
	if tmp007Last(m, 0x02)&0x0020 != 0 {
		t.Error("interrupt mode")
	}
	d.PowerDown()
	if tmp007Last(m, 0x02)&0x1000 != 0 {
		t.Error("power down clears MOD")
	}
	d.PowerUp()
	if v := tmp007Last(m, 0x02); v&0x1000 == 0 || v&0x0100 == 0 {
		t.Errorf("power up sets MOD and keeps ALRTEN: 0x%04X", v)
	}
	m.writes = nil
	if err := d.Reset(); err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(m.writes[0], []byte{0x02, 0x80, 0x00}) {
		t.Errorf("reset: % X", m.writes[0])
	}
}

func TestTMP007Limits(t *testing.T) {
	m := newTMP007Connection()
	d := newTMP007Full(t, m)
	d.SetObjectLimits(20, 40)
	if tmp007Last(m, 0x07) != 40<<6 || tmp007Last(m, 0x06) != 80<<6 {
		t.Errorf("object limits: 0x%04X 0x%04X", tmp007Last(m, 0x07), tmp007Last(m, 0x06))
	}
	if lo, hi, _ := d.GetObjectLimits(); lo != 20 || hi != 40 {
		t.Errorf("get object limits: %v %v", lo, hi)
	}
	d.SetDieLimits(-10, 85.5)
	if tmp007Last(m, 0x09) != (-20&0x3FF)<<6 || tmp007Last(m, 0x08) != 171<<6 {
		t.Errorf("die limits: 0x%04X 0x%04X", tmp007Last(m, 0x09), tmp007Last(m, 0x08))
	}
	if lo, hi, _ := d.GetDieLimits(); lo != -10 || hi != 85.5 {
		t.Errorf("get die limits: %v %v", lo, hi)
	}
	d.SetObjectLimits(-300, 300)
	if lo, hi, _ := d.GetObjectLimits(); lo != -256 || hi != 255.5 {
		t.Errorf("clamped limits: %v %v", lo, hi)
	}
	d.SetObjectLimits(0.24, 0.26)
	if lo, hi, _ := d.GetObjectLimits(); lo != 0 || hi != 0.5 {
		t.Errorf("rounded limits: %v %v", lo, hi)
	}
}

func TestTMP007Coefficients(t *testing.T) {
	m := newTMP007Connection()
	d := newTMP007Full(t, m)
	for r, v := range map[uint8]uint16{0x0A: 0x260E, 0x0B: 0x0106, 0x0C: 0xFF9B, 0x0D: 0xFF3A, 0x0E: 0xFF71,
		0x0F: 0x0553, 0x10: 0xFFF0, 0x11: 0x0034, 0x12: 0x0000} {
		m.set(r, v)
	}
	c, err := d.GetCoefficients()
	if err != nil {
		t.Fatal(err)
	}
	if !tmp007Near(float64(c.S0)/4.5475e-18, float64(0x260E), 1) {
		t.Errorf("S0: %v", c.S0)
	}
	if !tmp007Near(float64(c.A2)/5.96e-08, -101, 0.01) || !tmp007Near(float64(c.B0)/1.5625e-07, -198, 0.01) {
		t.Errorf("signed coefficients: %v %v", c.A2, c.B0)
	}
	if !tmp007Near(float64(c.C2), -4.768e-02, 1e-6) {
		t.Errorf("C2 12-bit signed: %v", c.C2)
	}
	if !tmp007Near(float64(c.TC0)/5e-06, 52, 0.01) {
		t.Errorf("TC0: %v", c.TC0)
	}
	d.SetCoefficient(TMP007CoeffA1, 0.001)
	if tmp007Last(m, 0x0B) != 262 {
		t.Errorf("A1 write: %d", tmp007Last(m, 0x0B))
	}
	d.SetCoefficient(TMP007CoeffC2, -0.0477)
	if tmp007Last(m, 0x10) != (-1&0xFFF)<<4 {
		t.Errorf("C2 write: 0x%04X", tmp007Last(m, 0x10))
	}
	if err := d.SetCoefficient(9, 1); !errors.Is(err, ErrTMP007Coefficient) {
		t.Errorf("unknown coefficient: %v", err)
	}
	if err := d.SetCoefficients(c); err != nil {
		t.Fatal(err)
	}
	if tmp007Last(m, 0x12) != 0 || tmp007Last(m, 0x11) != 0x0034 {
		t.Error("SetCoefficients")
	}
}

func TestTMP007Interrupt(t *testing.T) {
	m := newTMP007Connection()
	d := newTMP007Full(t, m)
	d.EnableInterrupt(TMP007SourceObjectHigh)
	if tmp007Last(m, 0x05) != 0xA000 {
		t.Errorf("enable: 0x%04X", tmp007Last(m, 0x05))
	}
	d.EnableInterrupt(TMP007SourceObjectLow | TMP007SourceDataInvalid)
	if tmp007Last(m, 0x05) != 0xB200 {
		t.Errorf("enable combination: 0x%04X", tmp007Last(m, 0x05))
	}
	d.DisableInterrupt(TMP007SourceObjectHigh)
	if tmp007Last(m, 0x05) != 0x9200 {
		t.Errorf("disable: 0x%04X", tmp007Last(m, 0x05))
	}
	for _, bad := range []uint16{0, 0x0001, 0x8000} {
		if err := d.EnableInterrupt(bad); !errors.Is(err, ErrTMP007Source) {
			t.Errorf("source 0x%04X: %v", bad, err)
		}
	}
	m.set(0x04, 0xA000)
	if s, _ := d.PollInterrupt(); s != 0xA000 {
		t.Errorf("poll: 0x%04X", s)
	}
}
