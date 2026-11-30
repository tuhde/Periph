package gas

import (
	"bytes"
	"errors"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// scd41Mock is a plain-connection fake: writes are logged, reads pop a queue.
type scd41Mock struct {
	writes [][]byte
	reads  [][]byte
	nack   int
}

func (m *scd41Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if m.nack > 0 {
		m.nack--
		return errors.New("NACK")
	}
	return nil
}

func (m *scd41Mock) Read(n int) ([]byte, error) {
	if len(m.reads) == 0 {
		return make([]byte, n), nil
	}
	r := m.reads[0]
	m.reads = m.reads[1:]
	return r, nil
}

func (m *scd41Mock) WriteRead(data []byte, n int) ([]byte, error) { return nil, errors.New("unused") }
func (m *scd41Mock) Close() error                                 { return nil }
func (m *scd41Mock) Enable()                                      {}
func (m *scd41Mock) Disable()                                     {}
func (m *scd41Mock) IsEnabled() bool                              { return true }
func (m *scd41Mock) IntPin() connection.InputPin                  { return nil }
func (m *scd41Mock) EnPin() connection.OutputPin                  { return nil }

func scd41Word(v uint16) []byte {
	b := []byte{byte(v >> 8), byte(v)}
	return append(b, SCD41CRC8(b))
}

func scd41Cmd(c uint16, arg ...uint16) []byte {
	b := []byte{byte(c >> 8), byte(c)}
	if len(arg) > 0 {
		b = append(b, scd41Word(arg[0])...)
	}
	return b
}

func (m *scd41Mock) queue(b ...[]byte) { m.reads = append(m.reads, b...) }

func (m *scd41Mock) last(k int) []byte { return m.writes[len(m.writes)-k] }

func scd41Words(ws ...uint16) []byte {
	var out []byte
	for _, w := range ws {
		out = append(out, scd41Word(w)...)
	}
	return out
}

var (
	scd41Stop    = scd41Cmd(0x3F86)
	scd41Start   = scd41Cmd(0x21B1)
	scd41StartLP = scd41Cmd(0x21AC)
)

func scd41Expect(t *testing.T, m *scd41Mock, label string, want ...[]byte) {
	t.Helper()
	if len(m.writes) != len(want) {
		t.Fatalf("%s: %d writes, want %d: % X", label, len(m.writes), len(want), m.writes)
	}
	for i, w := range want {
		if !bytes.Equal(m.writes[i], w) {
			t.Fatalf("%s: write %d = % X, want % X", label, i, m.writes[i], w)
		}
	}
	m.writes = nil
}

// newSCD41 returns an initialised driver on a fake clock: sleeps advance *clock.
func newSCD41(t *testing.T) (*scd41Mock, *SCD41Full, *time.Duration) {
	t.Helper()
	m := &scd41Mock{}
	s, err := NewSCD41Full(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 0 {
		t.Fatal("constructor must not touch the bus")
	}
	clock := new(time.Duration)
	base := time.Unix(0, 0)
	s.sleep = func(d time.Duration) { *clock += d }
	s.now = func() time.Time { return base.Add(*clock) }
	m.queue(scd41Words(0x1234, 0x5678, 0x9ABC))
	if err := s.Init(); err != nil {
		t.Fatal(err)
	}
	scd41Expect(t, m, "init", scd41Stop, scd41Cmd(0x3682), scd41Start)
	return m, s, clock
}

func scd41Near(a, b float64) bool { return a-b < 0.01 && b-a < 0.01 }

func TestSCD41CRC(t *testing.T) {
	if SCD41CRC8([]byte{0xBE, 0xEF}) != 0x92 || SCD41CRC8([]byte{0x07, 0xE6}) != 0x48 {
		t.Fatal("crc8")
	}
}

func TestSCD41NilConnection(t *testing.T) {
	if _, err := NewSCD41Full(nil); err != ErrSCD41Argument {
		t.Fatal("nil connection must be rejected")
	}
}

func TestSCD41Read(t *testing.T) {
	m, s, _ := newSCD41(t)
	m.queue(scd41Word(0), scd41Word(0x8000), scd41Word(0x8006),
		[]byte{0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C})
	r, err := s.Read()
	if err != nil || r.CO2Ppm != 500 || !scd41Near(r.TemperatureC, 25) || !scd41Near(r.HumidityRH, 37) {
		t.Fatalf("read = %+v, %v", r, err)
	}
	scd41Expect(t, m, "read", scd41Cmd(0xE4B8), scd41Cmd(0xE4B8), scd41Cmd(0xE4B8), scd41Cmd(0xEC05))

	m.queue(scd41Word(1), scd41Words(812, 0x6667, 0x5EB9))
	if v, _ := s.ReadCO2(); v != 812 {
		t.Fatal("ReadCO2", v)
	}
	m.queue(scd41Word(1), scd41Words(400, 0, 0x5EB9))
	if v, _ := s.ReadTemperature(); v != -45 {
		t.Fatal("ReadTemperature", v)
	}
	m.queue(scd41Word(1), scd41Words(400, 0x6667, 0x8000))
	if v, _ := s.ReadHumidity(); v != 50 {
		t.Fatal("ReadHumidity", v)
	}
	m.queue(scd41Word(0x07FF), scd41Word(0xF800))
	if r, _ := s.DataReady(); !r {
		t.Fatal("DataReady true")
	}
	if r, _ := s.DataReady(); r {
		t.Fatal("DataReady false")
	}
	m.writes = nil
	m.queue(scd41Words(1000, 0x6667, 0x5EB9))
	if r, _ := s.ReadMeasurement(); r.CO2Ppm != 1000 {
		t.Fatal("ReadMeasurement")
	}
	scd41Expect(t, m, "read measurement", scd41Cmd(0xEC05))
}

func TestSCD41Errors(t *testing.T) {
	m, s, clock := newSCD41(t)
	bad := scd41Words(1, 2, 3)
	bad[8] ^= 1
	m.queue(bad)
	if _, err := s.ReadMeasurement(); err != ErrSCD41CRC {
		t.Fatal("CRC error", err)
	}
	m.queue([]byte{0, 1})
	if _, err := s.ReadWord(0xE4B8); err == nil {
		t.Fatal("short read")
	}
	m.nack = 1
	if _, err := s.ReadWord(0xE4B8); err == nil {
		t.Fatal("bus error")
	}
	*clock = 0
	for i := 0; i < 80; i++ {
		m.queue(scd41Word(0))
	}
	if _, err := s.Read(); err != ErrSCD41Timeout {
		t.Fatal("timeout", err)
	}
	if *clock < 6*time.Second || *clock >= 6300*time.Millisecond {
		t.Fatal("timeout after", *clock)
	}
}

func TestSCD41Settings(t *testing.T) {
	m, s, _ := newSCD41(t)
	if err := s.SetTemperatureOffset(5.4); err != nil {
		t.Fatal(err)
	}
	scd41Expect(t, m, "offset", scd41Stop, scd41Cmd(0x241D, 0x07E6), scd41Start)
	m.queue(scd41Word(1498))
	if v, _ := s.GetTemperatureOffset(); !scd41Near(v, 4) {
		t.Fatal("GetTemperatureOffset", v)
	}
	for _, k := range []float64{-0.5, 175} {
		if s.SetTemperatureOffset(k) != ErrSCD41Argument {
			t.Fatal("offset rejected", k)
		}
	}
	m.writes = nil
	s.SetAltitude(520)
	scd41Expect(t, m, "altitude", scd41Stop, scd41Cmd(0x2427, 520), scd41Start)
	m.queue(scd41Word(520))
	if v, _ := s.GetAltitude(); v != 520 {
		t.Fatal("GetAltitude", v)
	}
	m.writes = nil
	s.SetAmbientPressure(101325)
	s.SetAmbientPressure(101350)
	scd41Expect(t, m, "pressure", scd41Cmd(0xE000, 1013), scd41Cmd(0xE000, 1014))
	if s.SetAmbientPressure(6553550) != ErrSCD41Argument {
		t.Fatal("pressure rejected")
	}
	s.SetAutoCalibration(false)
	s.SetAutoCalibration(true)
	scd41Expect(t, m, "asc", scd41Stop, scd41Cmd(0x2416, 0), scd41Start, scd41Stop, scd41Cmd(0x2416, 1), scd41Start)
	m.queue(scd41Word(1), scd41Word(0))
	if v, _ := s.GetAutoCalibration(); !v {
		t.Fatal("GetAutoCalibration on")
	}
	if v, _ := s.GetAutoCalibration(); v {
		t.Fatal("GetAutoCalibration off")
	}
}

func TestSCD41Calibration(t *testing.T) {
	m, s, _ := newSCD41(t)
	m.queue(scd41Word(0x8000 - 20))
	if v, err := s.ForceRecalibration(420); err != nil || v != -20 {
		t.Fatal("ForceRecalibration", v, err)
	}
	scd41Expect(t, m, "frc", scd41Stop, scd41Cmd(0x362F, 420), scd41Start)
	m.queue(scd41Word(0xFFFF))
	if _, err := s.ForceRecalibration(420); err != ErrSCD41Recalibration {
		t.Fatal("FRC failure", err)
	}
	if !bytes.Equal(m.last(1), scd41Start) {
		t.Fatal("FRC failure must restart")
	}
}

func TestSCD41Maintenance(t *testing.T) {
	m, s, _ := newSCD41(t)
	m.queue(scd41Words(0x1234, 0x5678, 0x9ABC))
	if v, _ := s.SerialNumber(); v != 0x123456789ABC {
		t.Fatalf("SerialNumber %X", v)
	}
	m.queue(scd41Word(0), scd41Word(1))
	if ok, _ := s.SelfTest(); !ok {
		t.Fatal("SelfTest ok")
	}
	if ok, _ := s.SelfTest(); ok {
		t.Fatal("SelfTest fail")
	}
	m.writes = nil
	s.PersistSettings()
	s.FactoryReset()
	s.Reinit()
	scd41Expect(t, m, "maintenance", scd41Stop, scd41Cmd(0x3615), scd41Start, scd41Stop, scd41Cmd(0x3632), scd41Start,
		scd41Stop, scd41Cmd(0x3646), scd41Start)
}

func TestSCD41Modes(t *testing.T) {
	m, s, _ := newSCD41(t)
	s.StartLowPowerPeriodic()
	s.SetAltitude(0)
	scd41Expect(t, m, "low power", scd41Stop, scd41StartLP, scd41Stop, scd41Cmd(0x2427, 0), scd41StartLP)
	s.StopPeriodic()
	s.SetAltitude(100)
	s.StartPeriodic()
	scd41Expect(t, m, "idle", scd41Stop, scd41Cmd(0x2427, 100), scd41Start)
}

func TestSCD41SingleShot(t *testing.T) {
	m, s, clock := newSCD41(t)
	m.queue(scd41Words(650, 0x6667, 0x5EB9))
	*clock = 0
	v, err := s.MeasureSingleShot()
	if err != nil || v.CO2Ppm != 650 || !scd41Near(v.TemperatureC, 25) || !scd41Near(v.HumidityRH, 37) {
		t.Fatal("MeasureSingleShot", v, err)
	}
	if *clock < 5500*time.Millisecond {
		t.Fatal("single shot waited only", *clock)
	}
	scd41Expect(t, m, "single shot", scd41Stop, scd41Cmd(0x219D), scd41Cmd(0xEC05), scd41Start)
	m.queue(scd41Words(0, 0x6667, 0x8000))
	tc, rh, err := s.MeasureSingleShotRHTOnly()
	if err != nil || !scd41Near(tc, 25) || rh != 50 {
		t.Fatal("MeasureSingleShotRHTOnly", tc, rh, err)
	}
	scd41Expect(t, m, "single shot rht", scd41Stop, scd41Cmd(0x2196), scd41Cmd(0xEC05), scd41Start)
	s.StopPeriodic()
	m.writes = nil
	m.queue(scd41Words(700, 0x6667, 0x5EB9))
	if v, _ := s.MeasureSingleShot(); v.CO2Ppm != 700 {
		t.Fatal("idle single shot", v)
	}
	scd41Expect(t, m, "idle single shot", scd41Cmd(0x219D), scd41Cmd(0xEC05))
	bad := scd41Words(1, 2, 3)
	bad[2] ^= 1
	m.queue(bad)
	if _, err := s.MeasureSingleShot(); err != ErrSCD41CRC {
		t.Fatal("single shot CRC error", err)
	}
}

func TestSCD41Raw(t *testing.T) {
	m, s, _ := newSCD41(t)
	m.queue(scd41Word(0xBEEF))
	if v, _ := s.ReadWord(0x1234); v != 0xBEEF {
		t.Fatal("ReadWord")
	}
	s.WriteWord(0x2427, 0xBEEF)
	scd41Expect(t, m, "raw", scd41Cmd(0x1234), []byte{0x24, 0x27, 0xBE, 0xEF, 0x92})
}
