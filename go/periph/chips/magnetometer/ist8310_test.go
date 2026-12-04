package magnetometer

import (
	"bytes"
	"errors"
	"math"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

func istMock(wai byte) *connection.MockConnection {
	c := connection.NewMockConnection()
	c.SetRegister(0x00, wai)
	return c
}

func istPut(c *connection.MockConnection, x, y, z int16, stat1 byte) {
	c.SetRegister(0x02, stat1)
	c.SetRegister(0x03, byte(x), byte(x>>8), byte(y), byte(y>>8), byte(z), byte(z>>8))
}

func istNear(a, b float64) bool { return math.Abs(a-b) <= 1e-6 }

type istPin struct{ log []bool }

func (p *istPin) Set(high bool) error { p.log = append(p.log, high); return nil }

func istFull(t *testing.T, c *connection.MockConnection, pin connection.OutputPin) *IST8310Full {
	t.Helper()
	d, err := NewIST8310Full(c, pin)
	if err != nil {
		t.Fatal(err)
	}
	d.sleep = func(time.Duration) {}
	if err := d.Init(); err != nil {
		t.Fatalf("Init: %v", err)
	}
	return d
}

func istRegWrites(c *connection.MockConnection) [][]byte {
	var out [][]byte
	for _, w := range c.Writes {
		if len(w) == 2 {
			out = append(out, w)
		}
	}
	return out
}

func istSame(got, want [][]byte) bool {
	if len(got) != len(want) {
		return false
	}
	for i := range got {
		if !bytes.Equal(got[i], want[i]) {
			return false
		}
	}
	return true
}

func istLast(c *connection.MockConnection) []byte { return c.Writes[len(c.Writes)-1] }

func TestIST8310Init(t *testing.T) {
	c := istMock(0x10)
	d, _ := NewIST8310Minimal(c)
	d.sleep = func(time.Duration) {}
	if len(c.Writes) != 0 {
		t.Fatal("constructor accessed the bus")
	}
	if err := d.Init(); err != nil {
		t.Fatalf("Init: %v", err)
	}
	if got := istRegWrites(c); !istSame(got, [][]byte{{0x41, 0x24}, {0x42, 0xC0}}) {
		t.Errorf("init writes = %v", got)
	}
	d2, _ := NewIST8310Minimal(istMock(0x48))
	if err := d2.Init(); !errors.Is(err, ErrIST8310ID) {
		t.Errorf("wrong WAI: %v", err)
	}
	if _, err := NewIST8310Minimal(nil); !errors.Is(err, ErrIST8310Arg) {
		t.Errorf("nil connection: %v", err)
	}
}

func TestIST8310ReadField(t *testing.T) {
	c := istMock(0x10)
	d, _ := NewIST8310Minimal(c)
	d.sleep = func(time.Duration) {}
	_ = d.Init()
	istPut(c, 330, -660, 3300, 0x01)
	c.Writes = nil
	x, y, z, err := d.ReadField()
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(c.Writes[0], []byte{0x0A, 0x01}) {
		t.Errorf("first write = %v, want single measurement", c.Writes[0])
	}
	if !istNear(x, 100) || !istNear(y, -200) || !istNear(z, 1000) {
		t.Errorf("field = %v %v %v", x, y, z)
	}
	istPut(c, 32767, -32768, -1, 0x01)
	x, y, z, _ = d.ReadField()
	if !istNear(x, 32767/3.3) || !istNear(y, -32768/3.3) || !istNear(z, -1/3.3) {
		t.Errorf("limits = %v %v %v", x, y, z)
	}
	istPut(c, 0, 0, 0, 0x00)
	if _, _, _, err := d.ReadField(); !errors.Is(err, ErrIST8310Timeout) {
		t.Errorf("timeout: %v", err)
	}
}

func TestIST8310FullBasics(t *testing.T) {
	c := istMock(0x10)
	d := istFull(t, c, nil)
	if id, err := d.WhoAmI(); err != nil || id != 0x10 {
		t.Errorf("WhoAmI = %#x %v", id, err)
	}
	istPut(c, 10, 20, -30, 0x01)
	if x, y, z, err := d.ReadRaw(); err != nil || x != 10 || y != 20 || z != -30 {
		t.Errorf("ReadRaw = %d %d %d %v", x, y, z, err)
	}
	d.SetOffset(1, 2, -3)
	if x, y, z := d.GetOffset(); x != 1 || y != 2 || z != -3 {
		t.Errorf("GetOffset = %v %v %v", x, y, z)
	}
	istPut(c, 330, 330, 330, 0x01)
	if x, y, z, _ := d.ReadField(); !istNear(x, 99) || !istNear(y, 98) || !istNear(z, 103) {
		t.Errorf("offset field = %v %v %v", x, y, z)
	}
}

func TestIST8310Status(t *testing.T) {
	c := istMock(0x10)
	d := istFull(t, c, nil)
	for _, tc := range []struct {
		stat1      byte
		ready, dor bool
	}{{0x00, false, false}, {0x01, true, false}, {0x02, false, true}, {0x03, true, true}} {
		c.SetRegister(0x02, tc.stat1)
		r, _ := d.DataReady()
		o, _ := d.DataOverrun()
		if r != tc.ready || o != tc.dor {
			t.Errorf("STAT1 %#x: ready %v dor %v", tc.stat1, r, o)
		}
	}
}

func TestIST8310Averaging(t *testing.T) {
	c := istMock(0x10)
	d := istFull(t, c, nil)
	for _, tc := range []struct {
		xz, y int
		want  byte
	}{{1, 1, 0x00}, {16, 2, 0x0C}, {4, 8, 0x1A}, {16, 16, 0x24}} {
		if err := d.SetAveraging(tc.xz, tc.y); err != nil {
			t.Fatal(err)
		}
		if w := istLast(c); !bytes.Equal(w, []byte{0x41, tc.want}) {
			t.Errorf("SetAveraging(%d, %d) wrote %v", tc.xz, tc.y, w)
		}
	}
	if err := d.SetAveraging(3, 1); !errors.Is(err, ErrIST8310Arg) {
		t.Errorf("invalid xz: %v", err)
	}
	if err := d.SetAveraging(1, 32); !errors.Is(err, ErrIST8310Arg) {
		t.Errorf("invalid y: %v", err)
	}
}

func TestIST8310Resets(t *testing.T) {
	c := istMock(0x10)
	d := istFull(t, c, nil)
	c.Writes = nil
	if err := d.SoftReset(); err != nil {
		t.Fatal(err)
	}
	if got := istRegWrites(c); !istSame(got, [][]byte{{0x0B, 0x01}, {0x41, 0x24}, {0x42, 0xC0}}) {
		t.Errorf("soft reset writes = %v", got)
	}
	if err := d.ResetPin(); !errors.Is(err, ErrIST8310NoPin) {
		t.Errorf("ResetPin without pin: %v", err)
	}
	pin := &istPin{}
	c2 := istMock(0x10)
	d2 := istFull(t, c2, pin)
	if len(pin.log) != 1 || !pin.log[0] {
		t.Errorf("constructor pin log = %v", pin.log)
	}
	c2.Writes = nil
	if err := d2.ResetPin(); err != nil {
		t.Fatal(err)
	}
	if len(pin.log) != 3 || pin.log[1] || !pin.log[2] {
		t.Errorf("pin log = %v", pin.log)
	}
	if got := istRegWrites(c2); !istSame(got, [][]byte{{0x41, 0x24}, {0x42, 0xC0}}) {
		t.Errorf("reset pin writes = %v", got)
	}
}

func TestIST8310Heading(t *testing.T) {
	c := istMock(0x10)
	d := istFull(t, c, nil)
	for _, tc := range []struct {
		x, y       int16
		decl, want float64
	}{{100, 0, 0, 0}, {0, 100, 0, 90}, {-100, 0, 0, 180}, {0, -100, 0, 270}, {0, -100, 10, 280}, {100, 0, -10, 350}} {
		istPut(c, tc.x, tc.y, 0, 0x01)
		h, err := d.Heading(tc.decl)
		if err != nil || !istNear(h, tc.want) {
			t.Errorf("Heading(%d, %d, %v) = %v %v", tc.x, tc.y, tc.decl, h, err)
		}
	}
}

func TestIST8310Calibrate(t *testing.T) {
	c := istMock(0x10)
	d := istFull(t, c, nil)
	istPut(c, 99, 33, 66, 0x01)
	x, y, z, err := d.Calibrate(0.05)
	if err != nil || !istNear(x, 30) || !istNear(y, 10) || !istNear(z, 20) {
		t.Errorf("Calibrate = %v %v %v %v", x, y, z, err)
	}
	if ox, oy, oz := d.GetOffset(); ox != x || oy != y || oz != z {
		t.Errorf("offset not stored")
	}
	istPut(c, 0, 0, 0, 0x00)
	if _, _, _, err := d.Calibrate(0); !errors.Is(err, ErrIST8310Timeout) {
		t.Errorf("Calibrate without samples: %v", err)
	}
}
