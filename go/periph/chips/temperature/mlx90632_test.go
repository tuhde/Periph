package temperature

import (
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// mlxWordConn models the MLX90632: 16-bit words at 16-bit addresses,
// status/control side effects and the EEPROM unlock.
type mlxWordConn struct {
	words       map[uint32]uint16
	unlocked    bool
	eeWrites    [][2]uint16
	resets      int
	socCount    int
	autoNewData bool
}

func mlxS32(m map[uint32]uint16, addr uint32, v int32) {
	m[addr] = uint16(uint32(v))
	m[addr+1] = uint16(uint32(v) >> 16)
}

func mlxCal() map[uint32]uint16 {
	m := map[uint32]uint16{}
	for _, c := range []struct {
		a uint32
		v int32
	}{{0x240C, 0x00587F5B}, {0x240E, 0x04A10289}, {0x2410, -432392}, {0x2412, 0x00001E0F},
		{0x2424, 4859535}, {0x2426, 5686508}, {0x2428, 53855361}, {0x242A, 42874149}, {0x242C, -14556410}} {
		mlxS32(m, c.a, c.v)
	}
	m[0x242E], m[0x242F], m[0x2481], m[0x2482] = 9728, 10752, 16384, 0
	return m
}

func newMlxWordConn(cal map[uint32]uint16) *mlxWordConn {
	c := &mlxWordConn{words: map[uint32]uint16{}, autoNewData: true}
	for k, v := range cal {
		c.words[k] = v
	}
	for k, v := range map[uint32]uint16{0x2405: 0x1111, 0x2406: 0x2222, 0x2407: 0x3333, 0x2409: 0x0105,
		0x24E1: 0x820D, 0x24E2: 0x821D, 0x3001: 0x0006, 0x3FFF: 0} {
		c.words[k] = v
	}
	return c
}

func (c *mlxWordConn) setRAM(n int, vals ...int) {
	for i, v := range vals {
		c.words[0x4000+uint32(n-1+i)] = uint16(int16(v))
	}
}

func (c *mlxWordConn) ReadReg(reg uint32, n int) ([]byte, error) {
	out := make([]byte, n)
	for i := 0; i < n/2; i++ {
		w := c.words[reg+uint32(i)]
		out[2*i], out[2*i+1] = byte(w>>8), byte(w)
	}
	return out, nil
}

func (c *mlxWordConn) WriteReg(reg uint32, data []byte) error {
	v := uint16(data[0])<<8 | uint16(data[1])
	switch {
	case reg == 0x3005:
		if v == 0x0006 {
			c.resets++
			c.words[0x3001] = 0x0006
			c.words[0x3FFF] &^= 0x0100
		} else if v == 0x554C {
			c.unlocked = true
		}
		return nil
	case reg >= 0x2400 && reg <= 0x24FF:
		if !c.unlocked || c.words[0x3001]&0x0006 != 0 {
			return errors.New("EEPROM write without unlock or outside halt")
		}
		c.unlocked = false
		c.eeWrites = append(c.eeWrites, [2]uint16{uint16(reg), v})
	case reg == 0x3001 && v&0x0008 != 0:
		c.socCount++
		v &^= 0x0008
		if c.autoNewData {
			c.words[0x3FFF] |= 0x0001
		}
	}
	c.words[reg] = v
	return nil
}

func (c *mlxWordConn) Write([]byte) error                        { return nil }
func (c *mlxWordConn) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (c *mlxWordConn) WriteRead(_ []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (c *mlxWordConn) Close() error                              { return nil }
func (c *mlxWordConn) Enable()                                   {}
func (c *mlxWordConn) Disable()                                  {}
func (c *mlxWordConn) IsEnabled() bool                           { return true }
func (c *mlxWordConn) IntPin() connection.InputPin               { return nil }
func (c *mlxWordConn) EnPin() connection.OutputPin               { return nil }

func init() { mlx90632Sleep = func(int) {} }

const (
	mlxRAM6 = 19874
	mlxRAM9 = 23030
)

func mlxPre(num, amb, ref, k float64) float64 { return ((num / 12) / (ref + k*amb/12)) * 524288 }

var (
	mlxAMB   = mlxPre(mlxRAM6, mlxRAM6, mlxRAM9, 9.5)
	mlxTaExp = float64(0x1E0F)/256 + (mlxAMB-float64(0x00587F5B)/256)/(float64(0x04A10289)/1048576) +
		(-432392/math.Ldexp(1, 44))*(mlxAMB-float64(0x00587F5B)/256)*(mlxAMB-float64(0x00587F5B)/256)
	mlxTaDut = (mlxAMB-5686508.0/256)/(4859535.0/65536) + 25
)

func mlxRawS(to, eps, fa float64) float64 {
	alpha := eps * fa * (1 + (-14556410/math.Ldexp(1, 36))*(to-25) + (42874149/math.Ldexp(1, 36))*(mlxTaDut-25))
	sto := alpha * (math.Pow(to+273.15, 4) - math.Pow(mlxTaDut+273.15, 4))
	return sto / 524288 * 12 * (mlxRAM9 + 10.5*mlxRAM6/12)
}

var mlxFa = 53855361 / math.Ldexp(1, 46)

func mlxNear(a float32, b, tol float64) bool { return math.Abs(float64(a)-b) < tol }

func TestMLX90632WorkedExample(t *testing.T) {
	if v := mlxPre(22500, 22500, 23000, 9.5); math.Abs(v-24086.738) > 0.001 {
		t.Fatalf("AMB = %f", v)
	}
	cal := mlxCal()
	mlxS32(cal, 0x240C, 0)
	mlxS32(cal, 0x240E, 1<<20)
	mlxS32(cal, 0x2410, 0)
	mlxS32(cal, 0x2412, 0)
	c := newMlxWordConn(cal)
	c.setRAM(4, 0, 0, 22500, 0, 0, 23000)
	m, err := NewMLX90632Minimal(c)
	if err != nil {
		t.Fatal(err)
	}
	c.words[0x3FFF] |= 0x0005
	_, amb, err := m.Read()
	if err != nil || !mlxNear(amb, 24086.738, 0.01) {
		t.Fatalf("ambient %f %v", amb, err)
	}
}

func TestMLX90632InitAndRead(t *testing.T) {
	c := newMlxWordConn(mlxCal())
	c.words[0x3FFF] = 0x0001
	m, err := NewMLX90632Minimal(c)
	if err != nil {
		t.Fatal(err)
	}
	if c.words[0x3FFF]&0x0100 == 0 || c.words[0x3FFF]&0x0001 != 0 {
		t.Fatalf("status after init 0x%04X", c.words[0x3FFF])
	}
	if math.Abs(m.pT-(-432392/math.Ldexp(1, 44))) > 1e-20 || m.gb != 9.5 || m.ka != 10.5 || m.ha != 1 {
		t.Fatal("calibration constants")
	}
	s1, s2 := mlxRawS(36.6, 1, mlxFa), mlxRawS(60, 1, mlxFa)
	c.setRAM(4, int(s1), int(s1)+1, mlxRAM6, int(s2), int(s2)+1, mlxRAM9)
	c.words[0x3FFF] |= 0x0001 | 1<<2
	obj, amb, err := m.Read()
	if err != nil || !mlxNear(obj, 36.6, 0.02) || !mlxNear(amb, mlxTaExp, 1e-3) {
		t.Fatalf("pos1 obj %f amb %f (want %f) %v", obj, amb, mlxTaExp, err)
	}
	if c.words[0x3FFF]&0x0001 != 0 {
		t.Fatal("new_data not cleared")
	}
	c.words[0x3FFF] = c.words[0x3FFF]&^0x7C | 0x0001 | 2<<2
	if obj, _, _ = m.Read(); !mlxNear(obj, 60, 0.02) {
		t.Fatalf("pos2 obj %f", obj)
	}
	c.autoNewData = false
	if _, _, err = m.Read(); err != ErrMLX90632Timeout {
		t.Fatalf("timeout: %v", err)
	}

	c2 := newMlxWordConn(mlxCal())
	c2.words[0x3FFF] = 0x0200
	if _, err := NewMLX90632Minimal(c2); err != ErrMLX90632EEPROMBusy {
		t.Fatalf("eeprom busy: %v", err)
	}
}

func TestMLX90632Full(t *testing.T) {
	c := newMlxWordConn(mlxCal())
	f, err := NewMLX90632Full(c)
	if err != nil {
		t.Fatal(err)
	}
	s1 := mlxRawS(36.6, 1, mlxFa)
	c.setRAM(4, int(s1), int(s1)+1, mlxRAM6, int(s1), int(s1)+1, mlxRAM9)
	c.words[0x3FFF] |= 0x0001 | 1<<2
	if o, _ := f.ReadObject(); !mlxNear(o, 36.6, 0.02) {
		t.Fatalf("ReadObject %f", o)
	}
	c.words[0x3FFF] |= 0x0001
	if a, _ := f.ReadAmbient(); !mlxNear(a, mlxTaExp, 1e-3) {
		t.Fatalf("ReadAmbient %f", a)
	}
	if r, _ := f.ReadRaw(); len(r) != 6 || r[2] != mlxRAM6 {
		t.Fatalf("ReadRaw %v", r)
	}
	c.words[0x3FFF] = c.words[0x3FFF]&^0x7C | 0x0001 | 2<<2
	if nd, _ := f.NewData(); !nd {
		t.Fatal("NewData")
	}
	if p, _ := f.CyclePosition(); p != 2 {
		t.Fatalf("CyclePosition %d", p)
	}
	f.ClearNewData()
	if nd, _ := f.NewData(); nd || c.words[0x3FFF]&0x0100 == 0 {
		t.Fatal("ClearNewData")
	}

	if f.SetEmissivity(0.05) != ErrMLX90632Argument || f.SetEmissivity(1.1) != ErrMLX90632Argument {
		t.Fatal("emissivity range")
	}
	f.SetEmissivity(0.95)
	se := mlxRawS(36.6, 0.95, mlxFa)
	c.setRAM(4, int(se), int(se), mlxRAM6, int(se), int(se), mlxRAM9)
	c.words[0x3FFF] = c.words[0x3FFF]&^0x7C | 0x0001 | 1<<2
	if o, _ := f.ReadObject(); !mlxNear(o, 36.6, 0.03) || !mlxNear(f.GetEmissivity(), 0.95, 1e-6) {
		t.Fatalf("emissivity applied %f", o)
	}
	f.SetEmissivity(1)

	for mode, bits := range map[MLX90632Mode]uint16{MLX90632ModeHalt: 0, MLX90632ModeSleepStep: 2, MLX90632ModeStep: 4, MLX90632ModeContinuous: 6} {
		f.SetMode(mode)
		if c.words[0x3001]&0x0006 != bits {
			t.Fatalf("mode %d", mode)
		}
	}
	if f.SetMode(4) != ErrMLX90632Argument {
		t.Fatal("mode invalid")
	}

	f.SetMode(MLX90632ModeStep)
	c.setRAM(4, int(s1), int(s1)+1, mlxRAM6, int(s1), int(s1)+1, mlxRAM9)
	c.socCount = 0
	o, a, err := f.MeasureOnce()
	if err != nil || c.socCount != 2 || !mlxNear(o, 36.6, 0.02) || !mlxNear(a, mlxTaExp, 1e-3) || c.words[0x3001]&6 != 4 {
		t.Fatalf("MeasureOnce %f %f %d %v", o, a, c.socCount, err)
	}

	f.SetMode(MLX90632ModeContinuous)
	c.resets = 0
	if err := f.SetMeasurementType(true); err != nil {
		t.Fatal(err)
	}
	if c.resets != 1 || (c.words[0x3001]>>4)&0x1F != 0x11 || c.words[0x3001]&6 != 6 || c.words[0x3FFF]&0x0100 == 0 {
		t.Fatalf("extended control 0x%04X", c.words[0x3001])
	}
	sx := mlxRawS(36.6, 1, mlxFa/2)
	half := int(sx / 2)
	c.setRAM(52, 200, 100, mlxRAM6, 50, 150, mlxRAM9, half, int(sx)-half-100, 0)
	c.words[0x3FFF] |= 0x0001
	if o, a, _ := f.Read(); !mlxNear(o, 36.6, 0.02) || !mlxNear(a, mlxTaExp, 1e-3) {
		t.Fatalf("extended %f %f", o, a)
	}
	if r, _ := f.ReadRaw(); len(r) != 9 {
		t.Fatal("extended raw length")
	}
	f.SetMeasurementType(false)
	if (c.words[0x3001]>>4)&0x1F != 0 {
		t.Fatal("medical meas_select")
	}

	if r, _ := f.GetRefreshRate(); r != 2 {
		t.Fatalf("refresh %f", r)
	}
	if f.SetRefreshRate(8, false) != ErrMLX90632EEPROMGuard || len(c.eeWrites) != 0 {
		t.Fatal("refresh guard")
	}
	if f.SetRefreshRate(3, true) != ErrMLX90632Argument {
		t.Fatal("refresh invalid")
	}
	if err := f.SetRefreshRate(8, true); err != nil {
		t.Fatal(err)
	}
	want := [][2]uint16{{0x24E1, 0}, {0x24E1, 0x840D}, {0x24E2, 0}, {0x24E2, 0x841D}}
	if len(c.eeWrites) != 4 || c.eeWrites[0] != want[0] || c.eeWrites[1] != want[1] || c.eeWrites[2] != want[2] || c.eeWrites[3] != want[3] {
		t.Fatalf("eeprom writes %v", c.eeWrites)
	}
	if r, _ := f.GetRefreshRate(); r != 8 || c.words[0x3001]&6 != 6 {
		t.Fatal("refresh after write")
	}
	c.eeWrites = nil
	f.SetRefreshRate(8, true)
	if len(c.eeWrites) != 0 {
		t.Fatal("unchanged rewrite")
	}

	if p, _ := f.ProductCode(); p != 0x0105 {
		t.Fatal("product code")
	}
	if id, _ := f.ChipID(); id != [3]uint16{0x1111, 0x2222, 0x3333} {
		t.Fatal("chip id")
	}
	c.resets = 0
	c.words[0x3001] = 0x0116
	if err := f.SoftReset(); err != nil || c.resets != 1 || c.words[0x3001] != 0x0006 || c.words[0x3FFF]&0x0100 == 0 {
		t.Fatal("soft reset")
	}
	if v, _ := f.ReadRegister(0x2409); v != 0x0105 {
		t.Fatal("read register")
	}
	if f.WriteRegister(0x24C0, 1) != ErrMLX90632Protected {
		t.Fatal("write register EEPROM")
	}
	if err := f.WriteRegister(0x25C0, 0x1234); err != nil || c.words[0x25C0] != 0x1234 {
		t.Fatal("write register")
	}
}
