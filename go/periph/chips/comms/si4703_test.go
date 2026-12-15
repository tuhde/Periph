package comms

import (
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// si4703Sim simulates the register-pointer-less Si4703: writes start at 0x02, reads at 0x0A.
type si4703Sim struct {
	r          [16]uint16
	writes     [][]byte
	seekTarget uint16
	intPin     connection.InputPin
}

func newSi4703Sim(dev uint16, deviceID uint16) *si4703Sim {
	s := &si4703Sim{seekTarget: 0x0A0}
	s.r[0] = deviceID
	s.r[1] = dev << 6
	s.r[7] = 0x0100
	return s
}

func (s *si4703Sim) Write(data []byte) error {
	s.writes = append(s.writes, append([]byte(nil), data...))
	for i := 0; i < len(data)/2; i++ {
		idx := 2 + i
		old := s.r[idx]
		s.r[idx] = uint16(data[2*i])<<8 | uint16(data[2*i+1])
		if idx == 3 {
			if s.r[3]&0x8000 != 0 && old&0x8000 == 0 {
				s.r[11] = s.r[3] & 0x3FF
				s.r[10] |= 0x4000
			} else if s.r[3]&0x8000 == 0 {
				s.r[10] &^= 0x4000
			}
		}
		if idx == 2 {
			if s.r[2]&0x0100 != 0 && old&0x0100 == 0 {
				s.r[11] = s.seekTarget & 0x3FF
				s.r[10] |= 0x4000
				if s.seekTarget == 0xFFFF {
					s.r[10] |= 0x2000
				}
			} else if s.r[2]&0x0100 == 0 {
				s.r[10] &^= 0x4000 | 0x2000
			}
		}
	}
	return nil
}

func (s *si4703Sim) Read(n int) ([]byte, error) {
	out := make([]byte, n)
	idx := 0x0A
	for i := 0; i < n/2; i++ {
		out[2*i] = byte(s.r[idx] >> 8)
		out[2*i+1] = byte(s.r[idx])
		idx = (idx + 1) & 0x0F
	}
	return out, nil
}

func (s *si4703Sim) WriteRead(data []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (s *si4703Sim) Close() error                                 { return nil }
func (s *si4703Sim) IntPin() connection.InputPin                  { return s.intPin }
func (s *si4703Sim) Enable()                                      {}
func (s *si4703Sim) Disable()                                     {}
func (s *si4703Sim) IsEnabled() bool                              { return true }
func (s *si4703Sim) EnPin() connection.OutputPin                  { return nil }

func newSi4703Chip(t *testing.T, dev uint16) (*si4703Sim, *Si4703Full) {
	t.Helper()
	sim := newSi4703Sim(dev, 0x1242)
	fm, err := NewSi4703Full(sim, 100.0, 8, false)
	if err != nil {
		t.Fatalf("init: %v", err)
	}
	return sim, fm
}

func TestSi4703Init(t *testing.T) {
	sim, fm := newSi4703Chip(t, 9)
	if sim.r[2]&0x4001 != 0x4001 || sim.r[2]&si4703SKMODE == 0 {
		t.Errorf("POWERCFG = %04X", sim.r[2])
	}
	if sim.r[4]&si4703DE == 0 {
		t.Error("de-emphasis 50us not set")
	}
	if sim.r[5] != (0x19<<8)|0x10|8 {
		t.Errorf("SYSCONFIG2 = %04X", sim.r[5])
	}
	if sim.r[6] != 0x48 {
		t.Errorf("SYSCONFIG3 = %04X", sim.r[6])
	}
	if sim.r[3]&0x3FF != 125 || sim.r[3]&si4703TUNE != 0 {
		t.Errorf("CHANNEL = %04X", sim.r[3])
	}
	if sim.r[7] != 0x0100 {
		t.Error("register 0x07 was written")
	}
	for _, w := range sim.writes {
		if len(w) > 10 {
			t.Errorf("write of %d bytes reaches 0x07", len(w))
		}
	}
	if d, _, _ := fm.PartInfo(); d != 9 || !fm.HasRDS() {
		t.Error("part info")
	}
}

func TestSi4703NotFoundAndSi4702(t *testing.T) {
	if _, err := NewSi4703Minimal(newSi4703Sim(9, 0x1234), 100.0, 8, false); !errors.Is(err, ErrSi4703NotFound) {
		t.Errorf("err = %v", err)
	}
	_, fm := newSi4703Chip(t, 1)
	if fm.HasRDS() {
		t.Error("Si4702 reports RDS")
	}
	if err := fm.EnableRDS(true); !errors.Is(err, ErrSi4703NoRDS) {
		t.Errorf("EnableRDS err = %v", err)
	}
}

func TestSi4703Crystal(t *testing.T) {
	sim := newSi4703Sim(9, 0x1242)
	fm, err := NewSi4703Full(sim, 100.0, 8, true)
	if err != nil {
		t.Fatal(err)
	}
	if sim.r[7] != 0x8100 || len(sim.writes[0]) != 12 {
		t.Errorf("crystal start-up: reg7 %04X first write %d bytes", sim.r[7], len(sim.writes[0]))
	}
	if err := fm.SetGPIO(3, Si4703GPIOLow); !errors.Is(err, ErrSi4703Argument) {
		t.Errorf("GPIO3 with crystal: %v", err)
	}
}

func TestSi4703TuneVolumeMuteSeek(t *testing.T) {
	sim, fm := newSi4703Chip(t, 9)
	if err := fm.SetFrequency(97.5); err != nil || sim.r[3]&0x3FF != 100 {
		t.Errorf("SetFrequency: %v CHAN %d", err, sim.r[3]&0x3FF)
	}
	if f, _ := fm.Frequency(); f < 97.499 || f > 97.501 {
		t.Errorf("Frequency = %v", f)
	}
	if err := fm.SetFrequency(80.0); !errors.Is(err, ErrSi4703Argument) {
		t.Errorf("out-of-band err = %v", err)
	}
	if err := fm.SetVolume(15); err != nil || sim.r[5]&0xF != 15 {
		t.Errorf("SetVolume: %v", err)
	}
	if err := fm.SetVolume(16); !errors.Is(err, ErrSi4703Argument) {
		t.Errorf("volume range err = %v", err)
	}
	_ = fm.Mute(true)
	if sim.r[2]&si4703DMUTE != 0 {
		t.Error("mute")
	}
	_ = fm.Mute(false)
	if sim.r[2]&si4703DMUTE == 0 {
		t.Error("unmute")
	}
	f, err := fm.Seek(true)
	if err != nil || f == nil || *f < 103.499 || *f > 103.501 {
		t.Errorf("Seek = %v, %v", f, err)
	}
	if sim.r[2]&si4703SEEK != 0 || sim.r[2]&si4703SEEKUP == 0 {
		t.Error("SEEK/SEEKUP bits")
	}
	sim.seekTarget = 0xFFFF
	if f, err := fm.Seek(false); err != nil || f != nil {
		t.Errorf("band limit seek = %v, %v", f, err)
	}
	if sim.r[2]&si4703SEEKUP != 0 {
		t.Error("seek down left SEEKUP set")
	}
}

func TestSi4703Configuration(t *testing.T) {
	sim, fm := newSi4703Chip(t, 9)
	if err := fm.Configure(Si4703BandJapan, Si4703Space50K, 75, true); err != nil {
		t.Fatal(err)
	}
	if (sim.r[5]>>6)&3 != 2 || (sim.r[5]>>4)&3 != 2 || sim.r[4]&si4703DE != 0 || sim.r[2]&si4703SKMODE != 0 {
		t.Errorf("configure: r2=%04X r4=%04X r5=%04X", sim.r[2], sim.r[4], sim.r[5])
	}
	if f, _ := fm.Frequency(); f < 89.999 || f > 90.001 {
		t.Errorf("retuned to %v", f)
	}
	if err := fm.Configure(3, 0, 50, false); !errors.Is(err, ErrSi4703Argument) {
		t.Errorf("invalid band: %v", err)
	}
	_ = fm.ConfigureSeek(30, 5, 10)
	if sim.r[5]>>8 != 30 || sim.r[6]&0xFF != 0x5A {
		t.Errorf("ConfigureSeek: r5=%04X r6=%04X", sim.r[5], sim.r[6])
	}
	_ = fm.SetMono(true)
	_ = fm.SetSoftmute(false, 2, 3)
	if sim.r[2]&si4703MONO == 0 || sim.r[2]&si4703DSMUTE == 0 || sim.r[6]>>12 != 0xB {
		t.Errorf("mono/softmute: r2=%04X r6=%04X", sim.r[2], sim.r[6])
	}
	_ = fm.SetExtendedVolumeRange(true)
	_ = fm.SetStereoBlend(2)
	_ = fm.SetAGC(false)
	if sim.r[6]&si4703VOLEXT == 0 || (sim.r[4]>>6)&3 != 2 || sim.r[4]&si4703AGCD == 0 {
		t.Errorf("volext/blend/agc: r4=%04X r6=%04X", sim.r[4], sim.r[6])
	}
	_ = fm.SetGPIO(1, Si4703GPIOHigh)
	_ = fm.SetGPIO(2, Si4703GPIOFunction)
	_ = fm.SetGPIO(3, Si4703GPIOLow)
	if sim.r[4]&0x3F != 0x27 {
		t.Errorf("GPIO fields = %02X", sim.r[4]&0x3F)
	}
	if err := fm.SetGPIO(1, Si4703GPIOFunction); !errors.Is(err, ErrSi4703Argument) {
		t.Errorf("GPIO1 function: %v", err)
	}
}

func TestSi4703StatusAndRDS(t *testing.T) {
	sim, fm := newSi4703Chip(t, 9)
	sim.r[10] = 0x1000 | 0x0100 | 50
	if s, _ := fm.SignalStrength(); s != 50 {
		t.Errorf("rssi = %d", s)
	}
	if v, _ := fm.IsStereo(); !v {
		t.Error("stereo")
	}
	if v, _ := fm.IsStation(); v {
		t.Error("AFCRL must reject a station")
	}
	sim.r[10] = 0x0100 | 50
	if v, _ := fm.IsStation(); !v {
		t.Error("station")
	}
	sim.r[10] = 0x0100 | 10
	if v, _ := fm.IsStation(); v {
		t.Error("below threshold")
	}

	_ = fm.EnableRDS(true)
	if sim.r[4]&si4703RDS == 0 || sim.r[2]&si4703RDSM == 0 {
		t.Error("EnableRDS")
	}
	sim.r[10] = 0x8000 | 0x0800
	if v, _ := fm.RDSReady(); !v {
		t.Error("RDSReady")
	}
	if v, _ := fm.RDSSynchronized(); !v {
		t.Error("RDSSynchronized")
	}
	sim.r[12], sim.r[13], sim.r[14], sim.r[15] = 0x1111, 0x2222, 0x3333, 0x4444
	sim.r[11] = 0
	if g, _ := fm.ReadRDSGroup(2); g == nil || *g != [4]uint16{0x1111, 0x2222, 0x3333, 0x4444} {
		t.Errorf("group = %v", g)
	}
	sim.r[11] = 3 << 14
	if g, _ := fm.ReadRDSGroup(2); g != nil {
		t.Error("uncorrectable block accepted")
	}
	sim.r[11] = 1 << 14
	if g, _ := fm.ReadRDSGroup(1); g == nil {
		t.Error("level 1 rejected at max 1")
	}
	if g, _ := fm.ReadRDSGroup(0); g != nil {
		t.Error("level 1 accepted at max 0")
	}
	sim.r[10] = 0
	if g, _ := fm.ReadRDSGroup(2); g != nil {
		t.Error("group returned while not ready")
	}
}

func TestSi4703StandbyAndInterrupt(t *testing.T) {
	sim, fm := newSi4703Chip(t, 9)
	_ = fm.Mute(true)
	_ = fm.EnableRDS(true)
	if err := fm.Standby(true, true); err != nil {
		t.Fatal(err)
	}
	if sim.r[4]&si4703RDS != 0 || sim.r[7]&si4703AHIZEN == 0 {
		t.Errorf("standby: r4=%04X r7=%04X", sim.r[4], sim.r[7])
	}
	if err := fm.SetFrequency(100.0); !errors.Is(err, ErrSi4703Standby) {
		t.Errorf("standby SetFrequency: %v", err)
	}
	sim.r[2] = 0
	if err := fm.Standby(false, false); err != nil {
		t.Fatal(err)
	}
	if sim.r[7]&si4703AHIZEN != 0 || sim.r[2]&0x4001 != 0x0001 || sim.r[4]&si4703RDS == 0 || sim.r[3]&0x3FF != 125 {
		t.Errorf("wake: r2=%04X r3=%04X r4=%04X r7=%04X", sim.r[2], sim.r[3], sim.r[4], sim.r[7])
	}

	_ = fm.EnableInterrupt(Si4703SourceSeekTuneComplete | Si4703SourceRDSReady)
	if sim.r[4]&0xC000 != 0xC000 || (sim.r[4]>>2)&3 != 1 {
		t.Errorf("enable interrupt: %04X", sim.r[4])
	}
	_ = fm.DisableInterrupt(Si4703SourceRDSReady)
	if (sim.r[4]>>2)&3 != 1 {
		t.Error("GPIO2 released too early")
	}
	_ = fm.DisableInterrupt(Si4703SourceSeekTuneComplete)
	if (sim.r[4]>>2)&3 != 0 {
		t.Error("GPIO2 not released")
	}
	sim.r[10] = 0x8000 | 0x4000
	if s, _ := fm.PollInterrupt(); s != 3 {
		t.Errorf("PollInterrupt = %d", s)
	}
}

type si4703Pin struct {
	log  *[]string
	name string
}

func (p si4703Pin) Set(high bool) error {
	v := "L"
	if high {
		v = "H"
	}
	*p.log = append(*p.log, p.name+v)
	return nil
}

func TestSi4703Reset2Wire(t *testing.T) {
	var log []string
	if err := Si4703Reset2Wire(si4703Pin{&log, "rst"}, si4703Pin{&log, "sdio"}); err != nil {
		t.Fatal(err)
	}
	want := []string{"sdioL", "rstL", "rstH"}
	for i := range want {
		if log[i] != want[i] {
			t.Fatalf("sequence = %v", log)
		}
	}
	log = nil
	_ = Si4703Reset2Wire(si4703Pin{&log, "rst"}, nil)
	if len(log) != 2 || log[0] != "rstL" || log[1] != "rstH" {
		t.Errorf("method 2 sequence = %v", log)
	}
}
