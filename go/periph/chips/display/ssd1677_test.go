package display

import (
	"bytes"
	"errors"
	"fmt"
	"strings"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ssd77Trace renders the commands recorded since event n as "CC:bytes CC:bytes".
func ssd77Trace(m *connection.DisplayConnectionMock, n int) string {
	var out []string
	for _, e := range m.Events[n:] {
		if e.Kind == "command" {
			out = append(out, fmt.Sprintf("%02X:%X", e.Cmd, e.Data))
		}
	}
	return strings.Join(out, " ")
}

func newSSD1677(t *testing.T, w, h int) (*SSD1677Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewSSD1677Full(m, w, h, 60*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

// ssd77Expect runs fn and compares the commands it sent.
func ssd77Expect(t *testing.T, m *connection.DisplayConnectionMock, want string, fn func() error) {
	t.Helper()
	n := len(m.Events)
	if err := fn(); err != nil {
		t.Fatal(err)
	}
	if got := ssd77Trace(m, n); got != want {
		t.Errorf("commands = %q, want %q", got, want)
	}
}

func TestSSD1677Init(t *testing.T) {
	_, m := newSSD1677(t, 800, 480)
	ev := m.Events
	if ev[0].Kind != "delay" || ev[0].Timeout != 10*time.Millisecond || ev[1].Kind != "reset" ||
		ev[2].Kind != "waitBusy" || !ev[2].BusyActiveHigh || ev[2].Timeout != 60*time.Second {
		t.Fatalf("events = %+v", ev[:3])
	}
	want := "12: 01:DF0100 11:03 44:00001F03 45:0000DF01 3C:05 18:80 0C:AEC7C3C040 4E:0000 4F:0000"
	if got := ssd77Trace(m, 0); got != want {
		t.Fatalf("init = %q", got)
	}
	for _, c := range m.Commands() {
		if !c.HoldCS {
			t.Fatalf("command %02X without CS hold", c.Cmd)
		}
	}
}

func TestSSD1677InvalidArgsAndTimeout(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, wh := range [][2]int{{122, 480}, {968, 480}, {800, 681}, {800, 0}} {
		if _, err := NewSSD1677Minimal(m, wh[0], wh[1], 0); err == nil {
			t.Errorf("size %v accepted", wh)
		}
	}
	m.Ready = false
	if _, err := NewSSD1677Minimal(m, 16, 2, time.Second); !errors.Is(err, ErrSSD1677BusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestSSD1677ShowAndRefresh(t *testing.T) {
	d, m := newSSD1677(t, 16, 2)
	d.SetPixel(0, 0, SSD1677Black)
	d.SetPixel(9, 1, SSD1677Red)
	d.SetPixel(16, 0, SSD1677Black)
	if d.GetPixel(0, 0) != SSD1677Black || d.GetPixel(9, 1) != SSD1677Red {
		t.Fatal("pixel colours")
	}
	ssd77Expect(t, m, "4E:0000 4F:0000 24:7FFFFFBF 4E:0000 4F:0000 26:00000040 22:F7 20:", d.Show)
	d.SetUpdateMode(SSD1677ModeBW)
	ssd77Expect(t, m, "22:FF 20:", d.Refresh)
}

func TestSSD1677RegionAndFlip(t *testing.T) {
	d, m := newSSD1677(t, 32, 4)
	d.SetPixel(8, 1, SSD1677Black)
	ssd77Expect(t, m, "44:08000F00 45:01000200 4E:0800 4F:0100 24:7FFF 4E:0800 4F:0100 26:0000 44:00001F00 45:00000300 22:F7 20:",
		func() error { return d.ShowRegion(9, 1, 3, 2) })
	for _, r := range [][4]int{{0, 0, 0, 1}, {32, 0, 8, 1}} {
		if err := d.ShowRegion(r[0], r[1], r[2], r[3]); !errors.Is(err, ErrSSD1677InvalidWindow) {
			t.Errorf("region %v: %v", r, err)
		}
	}

	d, m = newSSD1677(t, 16, 2)
	ssd77Expect(t, m, "11:00 44:0F000000 45:01000000 4E:0F00 4F:0100", func() error { return d.SetFlip(true, true) })
	d.SetPixel(0, 0, SSD1677Black)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(ssd77Trace(m, n), "24:FEFFFFFF") || d.GetPixel(0, 0) != SSD1677Black {
		t.Fatalf("flip = %s", ssd77Trace(m, n))
	}
}

func TestSSD1677SleepWake(t *testing.T) {
	d, m := newSSD1677(t, 16, 2)
	ssd77Expect(t, m, "10:03", d.Sleep)
	resets := func() (n int) {
		for _, e := range m.Events {
			if e.Kind == "reset" {
				n++
			}
		}
		return n
	}
	if err := d.Show(); err != nil || resets() != 2 {
		t.Fatalf("show after sleep: %v, %d resets", err, resets())
	}
	if err := d.Wake(); err != nil || resets() != 3 {
		t.Fatalf("wake: %v, %d resets", err, resets())
	}
}

func TestSSD1677Settings(t *testing.T) {
	d, m := newSSD1677(t, 16, 2)
	ssd77Expect(t, m, "01:010004", func() error { return d.SetGateScan(true, false) })
	ssd77Expect(t, m, "03:17", func() error { return d.SetGateVoltage(20) })
	ssd77Expect(t, m, "03:07", func() error { return d.SetGateVoltage(12) })
	ssd77Expect(t, m, "03:0F", func() error { return d.SetGateVoltage(16) })
	ssd77Expect(t, m, "04:41A832", func() error { return d.SetSourceVoltage(15, 5, -15) })
	ssd77Expect(t, m, "04:4B8E3A", func() error { return d.SetSourceVoltage(17, 2.4, -17) })
	ssd77Expect(t, m, "04:23CE1A", func() error { return d.SetSourceVoltage(9, 8.8, -9) })
	ssd77Expect(t, m, "04:41231A", func() error { return d.SetSourceVoltage(15, 9, -9) })
	ssd77Expect(t, m, "04:28231A", func() error { return d.SetSourceVoltage(10, 8.95, -9) })
	ssd77Expect(t, m, "04:4BA81A", func() error { return d.SetSourceVoltage(20, 5, -5) })
	if err := d.SetSourceVoltage(5, 6, -15); !errors.Is(err, ErrSSD1677InvalidVoltage) {
		t.Errorf("vsh1 < vsh2: %v", err)
	}
	ssd77Expect(t, m, "2C:08", func() error { return d.SetVcom(-0.2) })
	ssd77Expect(t, m, "2C:78", func() error { return d.SetVcom(-3) })
	ssd77Expect(t, m, "2C:A0", func() error { return d.SetVcom(-4) })
	ssd77Expect(t, m, "2C:A0", func() error { return d.SetVcom(-9) })
	ssd77Expect(t, m, "3C:C0", func() error { return d.SetBorder(0xC0) })
	ssd77Expect(t, m, "0C:0102030405", func() error { return d.SetSoftStart(1, 2, 3, 4, 5) })
	ssd77Expect(t, m, "18:48", func() error { return d.SetTemperatureSensor(false) })
	ssd77Expect(t, m, "1A:1900", func() error { return d.WriteTemperature(25) })
	ssd77Expect(t, m, "1A:E700", func() error { return d.WriteTemperature(-25) })
	ssd77Expect(t, m, "1A:0080", func() error { return d.WriteTemperature(0.5) })
	ssd77Expect(t, m, "7F:", func() error { return d.SendCommand(0x7F, nil) })
}

func TestSSD1677UserLUT(t *testing.T) {
	d, m := newSSD1677(t, 16, 2)
	lut := make([]byte, 110)
	copy(lut[105:], []byte{0x17, 0x41, 0xA8, 0x32, 0x36})
	if err := d.WriteLUT(lut[:100]); !errors.Is(err, ErrSSD1677InvalidLUT) {
		t.Fatalf("short lut: %v", err)
	}
	ssd77Expect(t, m, "32:"+strings.Repeat("00", 105), func() error { return d.WriteLUT(lut[:105]) })
	ssd77Expect(t, m, "22:C7 20:", d.Refresh)
	n := len(m.Events)
	if err := d.WriteLUT(lut); err != nil {
		t.Fatal(err)
	}
	if !strings.HasSuffix(ssd77Trace(m, n), " 03:17 04:41A832 2C:36") {
		t.Fatalf("lut 110 = %s", ssd77Trace(m, n))
	}
	d.SetUpdateMode(SSD1677ModeBW)
	ssd77Expect(t, m, "22:CF 20:", d.Refresh)
	if err := d.Wake(); err != nil {
		t.Fatal(err)
	}
	ssd77Expect(t, m, "22:FF 20:", d.Refresh)
}

func TestSSD1677DrawingAndBusy(t *testing.T) {
	d, m := newSSD1677(t, 16, 8)
	d.Clear(SSD1677Red)
	if d.GetPixel(5, 5) != SSD1677Red {
		t.Error("clear red")
	}
	d.Clear(SSD1677White)
	d.DrawLine(0, 0, 7, 7, SSD1677Black)
	if d.GetPixel(3, 3) != SSD1677Black || d.GetPixel(3, 4) != SSD1677White {
		t.Error("line")
	}
	d.Clear(SSD1677White)
	d.DrawRect(1, 1, 4, 4, SSD1677Black, false)
	if d.GetPixel(1, 1) != SSD1677Black || d.GetPixel(2, 2) != SSD1677White {
		t.Error("outline rect")
	}
	d.DrawRect(1, 1, 4, 4, SSD1677Red, true)
	if d.GetPixel(2, 2) != SSD1677Red {
		t.Error("filled rect")
	}
	d.Clear(SSD1677White)
	d.Blit(8, 0, []byte{0xA0}, 4, 1, SSD1677Black)
	got := []byte{d.GetPixel(8, 0), d.GetPixel(9, 0), d.GetPixel(10, 0)}
	if !bytes.Equal(got, []byte{SSD1677Black, SSD1677White, SSD1677Black}) {
		t.Errorf("blit = %v", got)
	}
	m.Ready = false
	if err := d.WaitBusy(time.Millisecond); !errors.Is(err, ErrSSD1677BusyTimeout) {
		t.Errorf("wait: %v", err)
	}
	if err := d.Show(); !errors.Is(err, ErrSSD1677BusyTimeout) {
		t.Errorf("show: %v", err)
	}
	m.Ready = true
	if err := d.Show(); err != nil {
		t.Errorf("show after timeout: %v", err)
	}
}
