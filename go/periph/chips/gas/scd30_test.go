package gas

import (
	"bytes"
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// scd30Mock is a plain-connection fake: writes are logged, reads pop a queue.
type scd30Mock struct {
	writes [][]byte
	reads  [][]byte
	nack   int
}

func (m *scd30Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if m.nack > 0 {
		m.nack--
		return errors.New("NACK")
	}
	return nil
}

func (m *scd30Mock) Read(n int) ([]byte, error) {
	if len(m.reads) == 0 {
		return make([]byte, n), nil
	}
	r := m.reads[0]
	m.reads = m.reads[1:]
	return r, nil
}

func (m *scd30Mock) WriteRead(data []byte, n int) ([]byte, error) { return nil, errors.New("unused") }
func (m *scd30Mock) Close() error                                 { return nil }
func (m *scd30Mock) Enable()                                      {}
func (m *scd30Mock) Disable()                                     {}
func (m *scd30Mock) IsEnabled() bool                              { return true }
func (m *scd30Mock) IntPin() connection.InputPin                  { return nil }
func (m *scd30Mock) EnPin() connection.OutputPin                  { return nil }

func scd30Word(v uint16) []byte {
	b := []byte{byte(v >> 8), byte(v)}
	return append(b, SCD30CRC8(b))
}

func scd30Cmd(c uint16, arg ...uint16) []byte {
	b := []byte{byte(c >> 8), byte(c)}
	if len(arg) > 0 {
		b = append(b, scd30Word(arg[0])...)
	}
	return b
}

func scd30Meas(co2, t, rh float32) []byte {
	var out []byte
	for _, f := range []float32{co2, t, rh} {
		bits := math.Float32bits(f)
		out = append(out, scd30Word(uint16(bits>>16))...)
		out = append(out, scd30Word(uint16(bits))...)
	}
	return out
}

func (m *scd30Mock) queue(b ...[]byte) { m.reads = append(m.reads, b...) }

func (m *scd30Mock) last() []byte { return m.writes[len(m.writes)-1] }

func newSCD30(t *testing.T) (*scd30Mock, *SCD30Full) {
	t.Helper()
	m := &scd30Mock{}
	s, err := NewSCD30Full(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 0 {
		t.Fatal("constructor must not touch the bus")
	}
	s.readDelay, s.poll, s.resetTime = 0, 0, 0
	m.queue(scd30Word(0x0342), scd30Word(2))
	if err := s.Init(); err != nil {
		t.Fatal(err)
	}
	return m, s
}

func TestSCD30CRC(t *testing.T) {
	if SCD30CRC8([]byte{0xBE, 0xEF}) != 0x92 || SCD30CRC8([]byte{0, 0}) != 0x81 {
		t.Fatal("crc8")
	}
}

func TestSCD30NilConnection(t *testing.T) {
	if _, err := NewSCD30Full(nil); err != ErrSCD30Argument {
		t.Fatal("nil connection must be rejected")
	}
}

func TestSCD30InitAndRead(t *testing.T) {
	m, s := newSCD30(t)
	want := [][]byte{scd30Cmd(0xD100), scd30Cmd(0x4600), scd30Cmd(0x0010, 0)}
	for i, w := range want {
		if !bytes.Equal(m.writes[i], w) {
			t.Fatalf("init write %d = % X, want % X", i, m.writes[i], w)
		}
	}
	m.writes = nil
	m.queue(scd30Word(0), scd30Word(1), scd30Meas(812.5, 23.25, 45.5))
	r, err := s.Read()
	if err != nil || r != (SCD30Measurement{812.5, 23.25, 45.5}) {
		t.Fatalf("read = %+v, %v", r, err)
	}
	if len(m.writes) != 3 || !bytes.Equal(m.writes[2], scd30Cmd(0x0300)) {
		t.Fatal("read must poll data-ready twice, then read the measurement")
	}
}

func TestSCD30SingleValues(t *testing.T) {
	m, s := newSCD30(t)
	m.queue(scd30Word(1), scd30Meas(400, 20, 50))
	if v, _ := s.ReadCO2(); v != 400 {
		t.Fatal("ReadCO2")
	}
	m.queue(scd30Word(1), scd30Meas(400, -5.5, 50))
	if v, _ := s.ReadTemperature(); v != -5.5 {
		t.Fatal("ReadTemperature")
	}
	m.queue(scd30Word(1), scd30Meas(400, 20, 61.25))
	if v, _ := s.ReadHumidity(); v != 61.25 {
		t.Fatal("ReadHumidity")
	}
	m.queue(scd30Word(1), scd30Word(0))
	if r, _ := s.DataReady(); !r {
		t.Fatal("DataReady true")
	}
	if r, _ := s.DataReady(); r {
		t.Fatal("DataReady false")
	}
	m.writes = nil
	m.queue(scd30Meas(1000, 21, 40))
	if r, err := s.ReadMeasurement(); err != nil || r.CO2Ppm != 1000 || len(m.writes) != 1 {
		t.Fatal("ReadMeasurement")
	}
}

func TestSCD30Errors(t *testing.T) {
	m, s := newSCD30(t)
	bad := scd30Meas(1, 2, 3)
	bad[17] ^= 1
	m.queue(bad)
	if _, err := s.ReadMeasurement(); err != ErrSCD30CRC {
		t.Fatal("CRC error expected")
	}
	m.queue([]byte{0, 1})
	if _, err := s.ReadWord(0x0202); err == nil {
		t.Fatal("short read expected")
	}
	m.nack = 1
	if err := s.Stop(); err == nil {
		t.Fatal("bus error expected")
	}
	s.interval, s.margin = 0, 0
	m.queue(scd30Word(0))
	if _, err := s.Read(); err != ErrSCD30Timeout {
		t.Fatal("timeout expected")
	}
}

func TestSCD30StartStop(t *testing.T) {
	m, s := newSCD30(t)
	cases := map[uint32]uint16{101325: 1013, 70049: 700, 70050: 701, 0: 0}
	for pa, mbar := range cases {
		if err := s.Start(pa); err != nil || !bytes.Equal(m.last(), scd30Cmd(0x0010, mbar)) {
			t.Fatalf("Start(%d)", pa)
		}
	}
	n := len(m.writes)
	if s.Start(69999) != ErrSCD30Argument || s.Start(140001) != ErrSCD30Argument || len(m.writes) != n {
		t.Fatal("out-of-range pressure must be rejected without bus traffic")
	}
	if s.Stop() != nil || !bytes.Equal(m.last(), scd30Cmd(0x0104)) {
		t.Fatal("Stop")
	}
}

func TestSCD30Settings(t *testing.T) {
	m, s := newSCD30(t)
	check := func(name string, err error, want []byte) {
		t.Helper()
		if err != nil || !bytes.Equal(m.last(), want) {
			t.Fatalf("%s: % X, %v", name, m.last(), err)
		}
	}
	check("SetInterval", s.SetInterval(5), scd30Cmd(0x4600, 5))
	if s.SetInterval(1) != ErrSCD30Argument || s.SetInterval(1801) != ErrSCD30Argument {
		t.Fatal("interval range")
	}
	m.queue(scd30Word(5))
	if v, _ := s.GetInterval(); v != 5 {
		t.Fatal("GetInterval")
	}
	check("ASC on", s.SetAutoCalibration(true), scd30Cmd(0x5306, 1))
	check("ASC off", s.SetAutoCalibration(false), scd30Cmd(0x5306, 0))
	m.queue(scd30Word(1))
	if v, _ := s.GetAutoCalibration(); !v {
		t.Fatal("GetAutoCalibration")
	}
	check("FRC", s.SetForcedCalibration(420), scd30Cmd(0x5204, 420))
	if s.SetForcedCalibration(399) != ErrSCD30Argument || s.SetForcedCalibration(2001) != ErrSCD30Argument {
		t.Fatal("FRC range")
	}
	m.queue(scd30Word(400))
	if v, _ := s.GetForcedCalibration(); v != 400 {
		t.Fatal("GetForcedCalibration")
	}
	check("offset", s.SetTemperatureOffset(1.5), scd30Cmd(0x5403, 150))
	check("offset rounds", s.SetTemperatureOffset(0.014), scd30Cmd(0x5403, 1))
	if s.SetTemperatureOffset(-0.5) != ErrSCD30Argument || s.SetTemperatureOffset(655.36) != ErrSCD30Argument ||
		s.SetTemperatureOffset(math.NaN()) != ErrSCD30Argument {
		t.Fatal("offset range")
	}
	m.queue(scd30Word(275))
	if v, _ := s.GetTemperatureOffset(); math.Abs(v-2.75) > 1e-9 {
		t.Fatal("GetTemperatureOffset")
	}
	check("altitude", s.SetAltitude(520), scd30Cmd(0x5102, 520))
	m.queue(scd30Word(520))
	if v, _ := s.GetAltitude(); v != 520 {
		t.Fatal("GetAltitude")
	}
	m.queue(scd30Word(0x0342))
	if ma, mi, _ := s.FirmwareVersion(); ma != 3 || mi != 66 {
		t.Fatal("FirmwareVersion")
	}
}

func TestSCD30RawAndReset(t *testing.T) {
	m, s := newSCD30(t)
	m.queue(scd30Word(0xBEEF))
	if v, _ := s.ReadWord(0x1234); v != 0xBEEF || !bytes.Equal(m.last(), scd30Cmd(0x1234)) {
		t.Fatal("ReadWord")
	}
	if s.WriteWord(0x5102, 0xBEEF) != nil || !bytes.Equal(m.last(), []byte{0x51, 0x02, 0xBE, 0xEF, 0x92}) {
		t.Fatal("WriteWord")
	}
	s.Start(95000)
	m.writes = nil
	if s.SoftReset() != nil || len(m.writes) != 2 || !bytes.Equal(m.writes[1], scd30Cmd(0x0010, 950)) {
		t.Fatal("SoftReset must restart the measurement")
	}
	s.Stop()
	m.writes = nil
	if s.SoftReset() != nil || len(m.writes) != 1 {
		t.Fatal("SoftReset must not restart a stopped measurement")
	}
}

func TestSCD30BadIntervalFallback(t *testing.T) {
	m := &scd30Mock{}
	s, _ := NewSCD30Full(m)
	s.readDelay = 0
	m.queue(scd30Word(0x0342), scd30Word(0))
	if err := s.Init(); err != nil || s.interval != 2 {
		t.Fatal("out-of-range stored interval must fall back to 2 s")
	}
}
