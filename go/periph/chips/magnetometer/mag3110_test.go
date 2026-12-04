package magnetometer

import (
	"bytes"
	"errors"
	"math"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

func magMock(who byte) *connection.MockConnection {
	c := connection.NewMockConnection()
	c.SetRegister(0x07, who)
	return c
}

func magPut(c *connection.MockConnection, x, y, z int16, status byte) {
	c.SetRegister(0x00, status)
	c.SetRegister(0x01, byte(x>>8), byte(x), byte(y>>8), byte(y), byte(z>>8), byte(z))
}

func magNear(a, b float64) bool { return math.Abs(a-b) <= 1e-6 }

func magFull(t *testing.T, c *connection.MockConnection) *MAG3110Full {
	t.Helper()
	d, err := NewMAG3110Full(c)
	if err != nil {
		t.Fatal(err)
	}
	d.sleep = func(time.Duration) {}
	if err := d.Init(); err != nil {
		t.Fatalf("Init: %v", err)
	}
	return d
}

// magRegWrites returns the data bytes of every write to reg.
func magRegWrites(c *connection.MockConnection, reg byte) [][]byte {
	var out [][]byte
	for _, w := range c.Writes {
		if len(w) >= 2 && w[0] == reg {
			out = append(out, w[1:])
		}
	}
	return out
}

func TestMAG3110Init(t *testing.T) {
	c := magMock(0xC4)
	d, _ := NewMAG3110Minimal(c)
	d.sleep = func(time.Duration) {}
	if len(c.Writes) != 0 {
		t.Fatal("constructor accessed the bus")
	}
	if err := d.Init(); err != nil {
		t.Fatalf("Init: %v", err)
	}
	if w := magRegWrites(c, 0x11); len(w) != 1 || !bytes.Equal(w[0], []byte{0x80}) {
		t.Errorf("CTRL_REG2 writes = %v", w)
	}
	if c.Registers[0x10] != 0x01 {
		t.Errorf("CTRL_REG1 = %#x", c.Registers[0x10])
	}
	d2, _ := NewMAG3110Minimal(magMock(0x48))
	if err := d2.Init(); !errors.Is(err, ErrMAG3110ID) {
		t.Errorf("wrong WHO_AM_I: %v", err)
	}
	if _, err := NewMAG3110Minimal(nil); !errors.Is(err, ErrMAG3110Arg) {
		t.Errorf("nil connection: %v", err)
	}
}

func TestMAG3110ReadField(t *testing.T) {
	c := magMock(0xC4)
	d, _ := NewMAG3110Minimal(c)
	d.sleep = func(time.Duration) {}
	_ = d.Init()
	magPut(c, 4660, -1000, 10000, 0x0F)
	x, y, z, err := d.ReadField()
	if err != nil || !magNear(x, 466.0) || !magNear(y, -100.0) || !magNear(z, 1000.0) {
		t.Errorf("ReadField = %v %v %v %v", x, y, z, err)
	}
	magPut(c, 32767, -32768, -1, 0x08)
	rx, ry, rz, err := d.ReadRaw()
	if err != nil || rx != 32767 || ry != -32768 || rz != -1 {
		t.Errorf("ReadRaw = %v %v %v %v", rx, ry, rz, err)
	}
	magPut(c, 0, 0, 0, 0x07)
	if _, _, _, err := d.ReadField(); !errors.Is(err, ErrMAG3110Timeout) {
		t.Errorf("timeout: %v", err)
	}
}

func TestMAG3110Rate(t *testing.T) {
	c := magMock(0xC4)
	d := magFull(t, c)
	c.Writes = nil
	if err := d.SetRate(0.63, 32); err != nil {
		t.Fatal(err)
	}
	w := magRegWrites(c, 0x10)
	if len(w) != 2 || w[0][0] != 0x00 || w[1][0] != 0xC9 {
		t.Errorf("CTRL_REG1 writes = %v", w)
	}
	odr, osr, err := d.GetRate()
	if err != nil || !magNear(odr, 0.625) || osr != 32 {
		t.Errorf("GetRate = %v %v %v", odr, osr, err)
	}
	if d.timeout < 3200*time.Millisecond {
		t.Errorf("timeout = %v", d.timeout)
	}
	_ = d.SetRate(5, 128)
	if c.Registers[0x10] != (1<<5 | 3<<3 | 0x01) {
		t.Errorf("nearest rate = %#x", c.Registers[0x10])
	}
	if err := d.SetRate(10, 48); !errors.Is(err, ErrMAG3110Arg) {
		t.Errorf("bad osr: %v", err)
	}
	if err := d.SetRate(0, 16); !errors.Is(err, ErrMAG3110Arg) {
		t.Errorf("bad odr: %v", err)
	}
	_ = d.SetRate(80, 16)
	if c.Registers[0x10] != 0x01 {
		t.Errorf("80 Hz = %#x", c.Registers[0x10])
	}
}

func TestMAG3110Modes(t *testing.T) {
	c := magMock(0xC4)
	d := magFull(t, c)
	_ = d.Standby()
	if c.Registers[0x10]&0x01 != 0 {
		t.Error("standby")
	}
	_ = d.Active()
	if c.Registers[0x10]&0x01 != 1 {
		t.Error("active")
	}
	magPut(c, 100, 200, 300, 0x08)
	c.Writes = nil
	x, y, z, err := d.Trigger()
	w := magRegWrites(c, 0x10)
	if err != nil || w[len(w)-1][0] != 0x02 || !magNear(x, 10) || !magNear(y, 20) || !magNear(z, 30) {
		t.Errorf("Trigger = %v %v %v %v writes %v", x, y, z, err, w)
	}
	_ = d.Active()
	_ = d.SetFastRead(true)
	if c.Registers[0x10] != 0x05 {
		t.Errorf("FR = %#x", c.Registers[0x10])
	}
	c.SetRegister(0x00, 0x08)
	c.SetRegister(0x01, 0x12, 0xFE, 0x7F) // FR: the burst skips the LSB registers
	rx, ry, rz, err := d.ReadRaw()
	if err != nil || rx != 0x12*256 || ry != -2*256 || rz != 0x7F*256 {
		t.Errorf("fast ReadRaw = %v %v %v %v", rx, ry, rz, err)
	}
	_ = d.SetFastRead(false)
	if c.Registers[0x10] != 0x01 {
		t.Errorf("FR off = %#x", c.Registers[0x10])
	}
	_ = d.SetRawMode(true)
	if c.Registers[0x11] != 0xA0 {
		t.Errorf("raw on = %#x", c.Registers[0x11])
	}
	_ = d.SetRawMode(false)
	if c.Registers[0x11] != 0x80 {
		t.Errorf("raw off = %#x", c.Registers[0x11])
	}
}

func TestMAG3110Offsets(t *testing.T) {
	c := magMock(0xC4)
	d := magFull(t, c)
	if err := d.SetOffsets(1000, -1, -10000); err != nil {
		t.Fatal(err)
	}
	if last := c.Writes[len(c.Writes)-1]; !bytes.Equal(last, []byte{0x09, 0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0}) {
		t.Errorf("offset write = % x", last)
	}
	x, y, z, err := d.GetOffsets()
	if err != nil || x != 1000 || y != -1 || z != -10000 {
		t.Errorf("GetOffsets = %v %v %v %v", x, y, z, err)
	}
	if err := d.SetOffsets(10001, 0, 0); !errors.Is(err, ErrMAG3110Arg) {
		t.Errorf("range: %v", err)
	}
	magPut(c, 300, -50, 21, 0x08)
	ox, oy, oz, err := d.CalibrateOffsets(3)
	if err != nil || ox != 300 || oy != -50 || oz != 21 {
		t.Errorf("CalibrateOffsets = %v %v %v %v", ox, oy, oz, err)
	}
	if c.Registers[0x11] != 0x80 || magRegWrites(c, 0x11)[1][0] != 0xA0 {
		t.Errorf("raw mode during calibration: %v", magRegWrites(c, 0x11))
	}
	gx, _, _, _ := d.GetOffsets()
	if gx != 300 {
		t.Errorf("stored = %v", gx)
	}
	if _, _, _, err := d.CalibrateOffsets(0); !errors.Is(err, ErrMAG3110Arg) {
		t.Errorf("samples: %v", err)
	}
}

func TestMAG3110Misc(t *testing.T) {
	c := magMock(0xC4)
	d := magFull(t, c)
	if id, err := d.WhoAmI(); err != nil || id != 0xC4 {
		t.Errorf("WhoAmI = %#x %v", id, err)
	}
	c.SetRegister(0x0F, 0xF6)
	if tc, err := d.ReadTemperature(); err != nil || tc != -10 {
		t.Errorf("ReadTemperature = %v %v", tc, err)
	}
	c.SetRegister(0x00, 0x88)
	if s, err := d.ReadStatus(); err != nil || s != 0x88 {
		t.Errorf("ReadStatus = %#x %v", s, err)
	}
	if r, _ := d.PollInterrupt(); !r {
		t.Error("PollInterrupt true")
	}
	c.SetRegister(0x00, 0x07)
	if r, _ := d.PollInterrupt(); r {
		t.Error("PollInterrupt false")
	}
	c.Writes = nil
	if err := d.SensorReset(); !errors.Is(err, ErrMAG3110Timeout) {
		t.Errorf("SensorReset stuck: %v", err)
	}
	if w := magRegWrites(c, 0x11); w[0][0] != 0x90 {
		t.Errorf("Mag_RST write = %v", w)
	}
	for _, tc := range []struct {
		x, y int16
		want float64
	}{{100, 0, 0}, {0, 100, 90}, {-100, 0, 180}, {0, -100, 270}} {
		magPut(c, tc.x, tc.y, 0, 0x08)
		if h, err := d.Heading(); err != nil || !magNear(h, tc.want) {
			t.Errorf("Heading(%v,%v) = %v %v", tc.x, tc.y, h, err)
		}
	}
}

func TestMAG3110Interrupt(t *testing.T) {
	c := magMock(0xC4)
	d := magFull(t, c)
	got := make(chan [3]float64, 4)
	if err := d.OnInterrupt(func(x, y, z float64) { got <- [3]float64{x, y, z} }); err != nil {
		t.Fatal(err)
	}
	magPut(c, 10, 20, 30, 0x08)
	d.handleEdge()
	select {
	case v := <-got:
		if !magNear(v[0], 1) || !magNear(v[2], 3) {
			t.Errorf("callback = %v", v)
		}
	default:
		t.Error("no callback")
	}
	if err := d.OffInterrupt(); err != nil {
		t.Error(err)
	}
}
