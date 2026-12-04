package temperature

import (
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// Datasheet Table 12, EEPROM 0x2410-0x243F.
var mlx40Cal = []uint16{0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
	0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
	0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
	0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
	0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
	0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889}

const (
	mlx40PixelWord = 0x08A0     // pixel (12, 16): offset 2, alpha 10, Kta 0
	mlx40Failed    = 5          // EEPROM word 0x0000
	mlx40Outlier   = 100        // outlier flag set
	mlx40Example   = 11*32 + 15 // pixel (12, 16) -> frame index 367
	mlx40ExampleTo = 80.153     // see the note in TestMLX90640Frame
)

// mlx40Conn models the MLX90640: 16-bit words at 16-bit addresses; clearing
// new_data makes the other subpage available.
type mlx40Conn struct {
	words       map[uint32]uint16
	autoNewData bool
	maxRead     int
	writes      [][2]uint32
}

func newMlx40Conn() *mlx40Conn {
	c := &mlx40Conn{words: map[uint32]uint16{0x240C: 0x1901, 0x240F: 0xBE33, 0x800D: 0x1901, 0x8000: 0x0008},
		autoNewData: true}
	for i, v := range mlx40Cal {
		c.words[0x2410+uint32(i)] = v
	}
	for p := uint32(0); p < 768; p++ {
		c.words[0x2440+p] = mlx40PixelWord
		c.words[0x0400+p] = 609
	}
	c.words[0x2440+mlx40Failed] = 0
	c.words[0x2440+mlx40Outlier] = mlx40PixelWord | 1
	for a, v := range map[uint32]uint16{0x0700: 0x4BF2, 0x0708: 0xFFCA, 0x070A: 0x1881, 0x0720: 0x06AF,
		0x0728: 0xFFC8, 0x072A: 0xCCC5} {
		c.words[a] = v
	}
	return c
}

func (c *mlx40Conn) ReadReg(reg uint32, n int) ([]byte, error) {
	if n > c.maxRead {
		c.maxRead = n
	}
	out := make([]byte, n)
	for i := 0; i < n/2; i++ {
		w := c.words[reg+uint32(i)]
		out[2*i], out[2*i+1] = byte(w>>8), byte(w)
	}
	return out, nil
}

func (c *mlx40Conn) WriteReg(reg uint32, data []byte) error {
	v := uint16(data[0])<<8 | uint16(data[1])
	c.writes = append(c.writes, [2]uint32{reg, uint32(v)})
	if reg == 0x8000 {
		old := c.words[0x8000]
		if v&0x0008 == 0 && old&0x0008 != 0 {
			nd := uint16(0)
			if c.autoNewData {
				nd = 0x0008
			}
			c.words[0x8000] = (old^1)&0x0007 | nd
		}
		return nil
	}
	c.words[reg] = v
	return nil
}

func (c *mlx40Conn) Write([]byte) error                        { return nil }
func (c *mlx40Conn) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (c *mlx40Conn) WriteRead(_ []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (c *mlx40Conn) Close() error                              { return nil }
func (c *mlx40Conn) Enable()                                   {}
func (c *mlx40Conn) Disable()                                  {}
func (c *mlx40Conn) IsEnabled() bool                           { return true }
func (c *mlx40Conn) IntPin() connection.InputPin               { return nil }
func (c *mlx40Conn) EnPin() connection.OutputPin               { return nil }

func (c *mlx40Conn) ram() *[832]int16 {
	var r [832]int16
	for i := range r {
		r[i] = int16(c.words[0x0400+uint32(i)])
	}
	return &r
}

func mlx40Close(a, b, tol float64) bool { return math.Abs(a-b) <= tol }

func init() { mlx90640Sleep = func(int) {} }

func TestMLX90640Restore(t *testing.T) {
	c := newMlx40Conn()
	m, err := NewMLX90640Minimal(c)
	if err != nil {
		t.Fatal(err)
	}
	if c.maxRead > 64 || len(c.writes) != 0 {
		t.Errorf("init: max read %d, writes %v", c.maxRead, c.writes)
	}
	vdd, ta := m.vddTa(c.ram(), 0x1901)
	if !mlx40Close(vdd, 3.3186237, 1e-6) || !mlx40Close(ta, 39.184, 1e-3) {
		t.Errorf("vdd %v ta %v", vdd, ta)
	}
	if m.kVdd != -3168 || m.vdd25 != -13056 || m.ktPTAT != 42.25 || m.vPTAT25 != 12273 || m.alphaPTAT != 9 {
		t.Errorf("vdd/ptat params")
	}
	off, alpha, kta, kv := m.pixelParams(mlx40Example)
	if off != -75 || !mlx40Close(alpha, 1.26223312690854e-07, 1e-15) || kta != 0.005126953125 || kv != 0.5 {
		t.Errorf("pixel params %v %v %v %v", off, alpha, kta, kv)
	}
	if m.gainEE != 6383 || m.ksTa != -0.001953125 || m.tgc != 1 || m.resEE != 2 {
		t.Errorf("gain/ksta/tgc/res")
	}
	if m.ct != [4]float64{-40, 0, 160, 320} || !mlx40Close(m.ksTo[1], -0.00080108642578125, 1e-12) {
		t.Errorf("ct %v ksto %v", m.ct, m.ksTo)
	}
	if m.offsetCP != [2]float64{-75, -77} || !mlx40Close(m.alphaCP[0], 4.07453626394272e-09, 1e-18) ||
		!mlx40Close(m.alphaCP[1], 3.85171006200835e-09, 1e-18) || m.ktaCP != 0.00457763671875 || m.kvCP != 0.5 {
		t.Errorf("cp params")
	}
	if m.ilChess != [3]float64{1.25, 3, 0.125} || !m.calChess {
		t.Errorf("il chess %v", m.ilChess)
	}
}

// The datasheet prints To = 80.36 °C for pixel (12, 16) using
// pix_OS_CP_SP1 = 21.63, an arithmetic slip (the formula gives 25.78); with
// the pixel's own subpage-0 compensation pixel the same steps give 80.153 °C.
func TestMLX90640Frame(t *testing.T) {
	c := newMlx40Conn()
	m, _ := NewMLX90640Minimal(c)
	f, err := m.ReadFrame()
	if err != nil {
		t.Fatal(err)
	}
	if len(f) != 768 || !mlx40Close(float64(f[mlx40Example]), mlx40ExampleTo, 0.01) || !math.IsNaN(float64(f[mlx40Failed])) {
		t.Errorf("frame pixel %v failed %v", f[mlx40Example], f[mlx40Failed])
	}
	valid := 0
	for _, v := range f {
		if !math.IsNaN(float64(v)) {
			valid++
		}
	}
	if valid != 767 || c.maxRead > 64 {
		t.Errorf("valid %d max read %d", valid, c.maxRead)
	}
	clears := 0
	for _, w := range c.writes {
		if w[0] == 0x8000 && w[1]&0x0008 == 0 {
			clears++
		}
	}
	if clears != 2 {
		t.Errorf("clears %d", clears)
	}
	if a, _ := m.ReadAmbient(); !mlx40Close(float64(a), 39.184, 1e-3) {
		t.Errorf("ambient %v", a)
	}
	c.autoNewData = false
	c.words[0x8000] = 0
	if _, err := m.ReadFrame(); !errors.Is(err, ErrMLX90640Timeout) {
		t.Errorf("timeout %v", err)
	}
}

func TestMLX90640Full(t *testing.T) {
	c := newMlx40Conn()
	f, err := NewMLX90640Full(c)
	if err != nil {
		t.Fatal(err)
	}
	sp, v, _ := f.ReadSubpage()
	if sp != 0 || !math.IsNaN(float64(v[mlx40Example-1])) || !mlx40Close(float64(v[mlx40Example]), mlx40ExampleTo, 0.01) {
		t.Errorf("subpage 0")
	}
	sp, v, _ = f.ReadSubpage()
	if sp != 1 || math.IsNaN(float64(v[mlx40Example-1])) || !math.IsNaN(float64(v[mlx40Example])) {
		t.Errorf("subpage 1")
	}
	if p, _ := f.ReadPixel(11, 15); !mlx40Close(float64(p), mlx40ExampleTo, 0.01) {
		t.Errorf("read pixel %v", p)
	}
	if _, err := f.ReadPixel(24, 0); err != ErrMLX90640Argument {
		t.Errorf("read pixel range")
	}
	if r, _ := f.ReadRaw(); len(r) != 832 || r[810] != -13115 || r[367] != 609 {
		t.Errorf("read raw")
	}
	c.words[0x8000] = 0x0009
	if ok, _ := f.DataReady(); !ok {
		t.Errorf("data ready")
	}
	f.ClearDataReady()
	if c.writes[len(c.writes)-1] != [2]uint32{0x8000, 0x0001} {
		t.Errorf("clear data ready %v", c.writes[len(c.writes)-1])
	}
	f.SetRefreshRate(4)
	if hz, _ := f.GetRefreshRate(); c.words[0x800D] != 0x1981 || hz != 4 {
		t.Errorf("refresh rate")
	}
	if f.SetRefreshRate(3) != ErrMLX90640Argument {
		t.Errorf("refresh rate bad")
	}
	f.SetRefreshRate(2)
	f.SetResolution(16)
	if b, _ := f.GetResolution(); c.words[0x800D] != 0x1101 || b != 16 {
		t.Errorf("resolution")
	}
	if vdd, _ := f.vddTa(c.ram(), c.words[0x800D]); !mlx40Close(vdd, (4*-13115.0+13056)/-3168.0+3.3, 1e-9) {
		t.Errorf("resolution correction %v", vdd)
	}
	if f.SetResolution(20) != ErrMLX90640Argument {
		t.Errorf("resolution bad")
	}
	f.SetResolution(18)
	f.SetChessMode(false)
	if c.words[0x800D] != 0x0901 {
		t.Errorf("chess off")
	}
	f.SetChessMode(true)
	f.SetSubpageMode(MLX90640Subpage1)
	if c.words[0x800D] != 0x1919 {
		t.Errorf("subpage1 %04X", c.words[0x800D])
	}
	f.SetSubpageMode(MLX90640Subpage0)
	if c.words[0x800D] != 0x1909 {
		t.Errorf("subpage0")
	}
	f.SetSubpageMode(MLX90640Alternate)
	if c.words[0x800D] != 0x1901 || f.SetSubpageMode(9) != ErrMLX90640Argument {
		t.Errorf("alternate")
	}
	if f.SetEmissivity(0.05) != ErrMLX90640Argument || f.SetEmissivity(1.1) != ErrMLX90640Argument {
		t.Errorf("emissivity range")
	}
	f.SetEmissivity(0.95)
	if f.GetEmissivity() != 0.95 {
		t.Errorf("emissivity get")
	}
	c.words[0x8000] = 0x0008
	if _, v, _ := f.ReadSubpage(); !(v[mlx40Example] > mlx40ExampleTo+0.5) {
		t.Errorf("emissivity effect %v", v[mlx40Example])
	}
	f.SetEmissivity(0.9)
	f.SetReflectedTemperature(60)
	c.words[0x8000] = 0x0008
	_, hot, _ := f.ReadSubpage()
	f.SetReflectedTemperature(float32(math.NaN()))
	c.words[0x8000] = 0x0008
	_, auto, _ := f.ReadSubpage()
	if !(hot[mlx40Example] < auto[mlx40Example]) {
		t.Errorf("reflected temperature")
	}
	f.SetEmissivity(1)
	c.words[0x8000] = 0
	f.StepMeasurement()
	if c.writes[len(c.writes)-1] != [2]uint32{0x8000, 0x0020} {
		t.Errorf("step measurement")
	}
	if b := f.BadPixels(); len(b) != 2 || b[0] != mlx40Failed || b[1] != mlx40Outlier {
		t.Errorf("bad pixels %v", b)
	}
	c.words[0x8000] = 0x0008
	plain, _ := f.ReadFrame()
	plain = append([]float32(nil), plain...)
	f.CorrectBadPixels(true)
	c.words[0x8000] = 0x0008
	fixed, _ := f.ReadFrame()
	want := (float64(plain[mlx40Failed-1]) + float64(plain[mlx40Failed+1]) + float64(plain[mlx40Failed+32])) / 3
	if !mlx40Close(float64(fixed[mlx40Failed]), want, 1e-4) {
		t.Errorf("failed corrected %v %v", fixed[mlx40Failed], want)
	}
	want = (float64(plain[mlx40Outlier-32]) + float64(plain[mlx40Outlier+32]) + float64(plain[mlx40Outlier-1]) + float64(plain[mlx40Outlier+1])) / 4
	if !mlx40Close(float64(fixed[mlx40Outlier]), want, 1e-4) || math.IsNaN(float64(plain[mlx40Outlier])) {
		t.Errorf("outlier corrected")
	}
	f.CorrectBadPixels(false)
	if f.SetI2CAddress(0x34, false) != ErrMLX90640EEPROMGuard || f.SetI2CAddress(0x80, true) != ErrMLX90640Argument {
		t.Errorf("i2c address guard")
	}
	c.writes = nil
	f.SetI2CAddress(0x34, true)
	if len(c.writes) != 2 || c.writes[0] != [2]uint32{0x240F, 0} || c.writes[1] != [2]uint32{0x240F, 0xBE34} {
		t.Errorf("i2c address write %v", c.writes)
	}
	if r, _ := f.ReadRegister(0x800D); r != 0x1901 {
		t.Errorf("read register")
	}
	f.WriteRegister(0x800D, 0x1981)
	if c.words[0x800D] != 0x1981 || f.WriteRegister(0x2410, 0) != ErrMLX90640Protected {
		t.Errorf("write register")
	}
}
