package magnetometer

import (
	"bytes"
	"errors"
	"math"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

func akMock(asa [3]byte, wia byte) *connection.MockConnection {
	c := connection.NewMockConnection()
	c.SetRegister(0x00, wia)
	c.SetRegister(0x10, asa[0], asa[1], asa[2])
	return c
}

func akPut(c *connection.MockConnection, x, y, z int16, st1, st2 byte) {
	c.SetRegister(0x02, st1)
	c.SetRegister(0x03, byte(x), byte(x>>8), byte(y), byte(y>>8), byte(z), byte(z>>8), st2)
}

func akNear(a, b, tol float64) bool { return math.Abs(a-b) <= tol }

func akFull(t *testing.T, c *connection.MockConnection) *AK8975Full {
	t.Helper()
	d, err := NewAK8975Full(c)
	if err != nil {
		t.Fatal(err)
	}
	d.sleep = func(time.Duration) {}
	if err := d.Init(); err != nil {
		t.Fatalf("Init: %v", err)
	}
	return d
}

func cntlWrites(c *connection.MockConnection, regs ...byte) [][]byte {
	var out [][]byte
	for _, w := range c.Writes {
		if len(w) == 2 {
			for _, r := range regs {
				if w[0] == r {
					out = append(out, w)
				}
			}
		}
	}
	return out
}

func TestAK8975Init(t *testing.T) {
	c := akMock([3]byte{128, 160, 96}, 0x48)
	d, _ := NewAK8975Minimal(c)
	d.sleep = func(time.Duration) {}
	if len(c.Writes) != 0 {
		t.Fatal("constructor accessed the bus")
	}
	if err := d.Init(); err != nil {
		t.Fatalf("Init: %v", err)
	}
	got := cntlWrites(c, 0x0A)
	want := [][]byte{{0x0A, 0x00}, {0x0A, 0x0F}, {0x0A, 0x00}}
	if len(got) != 3 || !bytes.Equal(got[0], want[0]) || !bytes.Equal(got[1], want[1]) || !bytes.Equal(got[2], want[2]) {
		t.Errorf("CNTL writes = %v", got)
	}
	bad := akMock([3]byte{128, 128, 128}, 0x49)
	d2, _ := NewAK8975Minimal(bad)
	d2.sleep = func(time.Duration) {}
	if err := d2.Init(); !errors.Is(err, ErrAK8975ID) {
		t.Errorf("wrong WIA: %v", err)
	}
}

func TestAK8975ReadField(t *testing.T) {
	c := akMock([3]byte{128, 160, 96}, 0x48)
	d, _ := NewAK8975Minimal(c)
	d.sleep = func(time.Duration) {}
	d.Init()
	akPut(c, 100, -200, 1000, 1, 0)
	c.Writes = nil
	x, y, z, err := d.ReadField()
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(c.Writes[0], []byte{0x0A, 0x01}) {
		t.Errorf("first write = %v", c.Writes[0])
	}
	if !akNear(x, 30, 1e-9) || !akNear(y, -200*1.125*0.3, 1e-9) || !akNear(z, 1000*0.875*0.3, 1e-9) {
		t.Errorf("field = %v %v %v", x, y, z)
	}
	akPut(c, 0x0FFF, 1, -1, 1, 0)
	x, _, _, _ = d.ReadField()
	if !akNear(x, 4095*0.3, 1e-9) {
		t.Errorf("max = %v", x)
	}
	akPut(c, 0, 0, 0, 1, 0x08)
	if _, _, _, err := d.ReadField(); !errors.Is(err, ErrAK8975Overflow) {
		t.Errorf("HOFL: %v", err)
	}
	akPut(c, 0, 0, 0, 1, 0x04)
	if _, _, _, err := d.ReadField(); !errors.Is(err, ErrAK8975Read) {
		t.Errorf("DERR: %v", err)
	}
	akPut(c, 0, 0, 0, 0, 0)
	if _, _, _, err := d.ReadField(); !errors.Is(err, ErrAK8975Timeout) {
		t.Errorf("timeout: %v", err)
	}
	akPut(c, 0, 0, 0, 1, 0)
	c.FailNextWrites(1, 0)
	if _, _, _, err := d.ReadField(); err == nil {
		t.Error("bus error not reported")
	}
}

func TestAK8975FullBasics(t *testing.T) {
	c := akMock([3]byte{130, 128, 126}, 0x48)
	d := akFull(t, c)
	if a, b, e := d.ReadSensitivity(); a != 130 || b != 128 || e != 126 {
		t.Errorf("sensitivity %d %d %d", a, b, e)
	}
	c.SetRegister(0x01, 0x5A)
	if id, _ := d.WhoAmI(); id != 0x48 {
		t.Errorf("WhoAmI %#x", id)
	}
	if inf, _ := d.Info(); inf != 0x5A {
		t.Errorf("Info %#x", inf)
	}
	akPut(c, 10, 20, 30, 1, 0)
	if x, y, z, err := d.ReadRaw(); err != nil || x != 10 || y != 20 || z != 30 {
		t.Errorf("ReadRaw %d %d %d %v", x, y, z, err)
	}
	d.SetOffset(1, 2, -3)
	if x, y, z := d.GetOffset(); x != 1 || y != 2 || z != -3 {
		t.Errorf("offset %v %v %v", x, y, z)
	}
	akPut(c, 100, 100, 100, 1, 0)
	x, y, z, _ := d.ReadField()
	if !akNear(x, 100*(1+2*0.5/128)*0.3-1, 1e-9) || !akNear(y, 100*0.3-2, 1e-9) || !akNear(z, 100*(1-2*0.5/128)*0.3+3, 1e-9) {
		t.Errorf("offset field %v %v %v", x, y, z)
	}
	d.SetOffset(0, 0, 0)

	akPut(c, 0, 0, 0, 1, 0x0C)
	if dr, ho, de, _ := d.ReadStatus(); !dr || !ho || !de {
		t.Errorf("status %v %v %v", dr, ho, de)
	}
	akPut(c, 0, 0, 0, 0, 0)
	if ready, _ := d.PollInterrupt(); ready {
		t.Error("poll true while idle")
	}
	akPut(c, 0, 0, 0, 1, 0)
	if ready, _ := d.PollInterrupt(); !ready {
		t.Error("poll false with DRDY")
	}
}

func TestAK8975Heading(t *testing.T) {
	d := akFull(t, akMock([3]byte{128, 128, 128}, 0x48))
	c := d.conn.(*connection.MockConnection)
	for _, tc := range []struct {
		x, y int16
		decl float64
		want float64
	}{{100, 0, 0, 0}, {0, 100, 0, 90}, {-100, 0, 0, 180}, {0, -100, 0, 270}, {0, -100, 10, 280}, {100, 0, -10, 350}} {
		akPut(c, tc.x, tc.y, 0, 1, 0)
		h, err := d.Heading(tc.decl)
		if err != nil || !akNear(h, tc.want, 1e-9) {
			t.Errorf("heading(%d,%d,%v) = %v, %v; want %v", tc.x, tc.y, tc.decl, h, err, tc.want)
		}
	}
}

func TestAK8975SelfTest(t *testing.T) {
	c := akMock([3]byte{128, 128, 128}, 0x48)
	d := akFull(t, c)
	akPut(c, 10, -20, -500, 1, 0)
	c.Writes = nil
	ok, x, _, z, err := d.SelfTest()
	if err != nil || !ok || x != 10 || z != -500 {
		t.Errorf("SelfTest = %v %v %v %v", ok, x, z, err)
	}
	seq := cntlWrites(c, 0x0A, 0x0C)
	want := [][]byte{{0x0A, 0x00}, {0x0C, 0x40}, {0x0A, 0x08}, {0x0C, 0x00}}
	if len(seq) != 4 {
		t.Fatalf("sequence %v", seq)
	}
	for i := range want {
		if !bytes.Equal(seq[i], want[i]) {
			t.Errorf("seq[%d] = %v, want %v", i, seq[i], want[i])
		}
	}
	akPut(c, 10, -20, -200, 1, 0)
	if ok, _, _, _, _ := d.SelfTest(); ok {
		t.Error("z -200 passed")
	}
	akPut(c, 101, 0, -500, 1, 0)
	if ok, _, _, _, _ := d.SelfTest(); ok {
		t.Error("x 101 passed")
	}
	akPut(c, 0, 0, -500, 1, 0x08)
	if _, _, _, _, err := d.SelfTest(); !errors.Is(err, ErrAK8975Overflow) {
		t.Errorf("overflow: %v", err)
	}
	if w := c.Writes[len(c.Writes)-1]; !bytes.Equal(w, []byte{0x0C, 0x00}) {
		t.Errorf("ASTC not cleared after failure: %v", w)
	}
}

func TestAK8975PowerDownAndDisable(t *testing.T) {
	c := akMock([3]byte{128, 128, 128}, 0x48)
	d := akFull(t, c)
	c.Writes = nil
	d.PowerDown()
	if !bytes.Equal(c.Writes[0], []byte{0x0A, 0x00}) {
		t.Errorf("PowerDown %v", c.Writes)
	}
	if err := d.DisableI2C(false); !errors.Is(err, ErrAK8975Arg) {
		t.Errorf("DisableI2C(false): %v", err)
	}
	c.Writes = nil
	if err := d.DisableI2C(true); err != nil || !bytes.Equal(c.Writes[0], []byte{0x0F, 0x1B}) {
		t.Errorf("DisableI2C(true): %v %v", err, c.Writes)
	}
}

func TestAK8975Calibrate(t *testing.T) {
	c := akMock([3]byte{128, 128, 128}, 0x48)
	d := akFull(t, c)
	akPut(c, 100, 50, 20, 1, 0)
	x, y, z, err := d.Calibrate(0.05)
	if err != nil || !akNear(x, 30, 1e-9) || !akNear(y, 15, 1e-9) || !akNear(z, 6, 1e-9) {
		t.Errorf("Calibrate = %v %v %v %v", x, y, z, err)
	}
	ox, _, _ := d.GetOffset()
	if ox != x {
		t.Error("offset not stored")
	}
	akPut(c, 0, 0, 0, 0, 0)
	if _, _, _, err := d.Calibrate(0.05); !errors.Is(err, ErrAK8975Timeout) {
		t.Errorf("Calibrate without data: %v", err)
	}
}

func TestAK8975InterruptHandler(t *testing.T) {
	c := akMock([3]byte{128, 128, 128}, 0x48)
	d := akFull(t, c)
	var got [][3]float64
	d.callback = func(x, y, z float64) { got = append(got, [3]float64{x, y, z}) }
	akPut(c, 100, 0, 0, 1, 0)
	c.Writes = nil
	d.handleEdge()
	if len(got) != 1 || !akNear(got[0][0], 30, 1e-9) {
		t.Fatalf("delivered %v", got)
	}
	if w := c.Writes[len(c.Writes)-1]; !bytes.Equal(w, []byte{0x0A, 0x01}) {
		t.Errorf("next measurement not started: %v", w)
	}
	akPut(c, 100, 0, 0, 0, 0)
	d.handleEdge()
	if len(got) != 1 {
		t.Error("delivered without DRDY")
	}
}
