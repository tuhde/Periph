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

// ssdTrace renders the commands recorded since event n as "CC:bytes CC:bytes".
func ssdTrace(m *connection.DisplayConnectionMock, n int) string {
	var out []string
	for _, e := range m.Events[n:] {
		if e.Kind == "command" {
			out = append(out, fmt.Sprintf("%02X:%X", e.Cmd, e.Data))
		}
	}
	return strings.Join(out, " ")
}

func newSSD1680(t *testing.T, w, h int) (*SSD1680Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewSSD1680Full(m, w, h, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

// ssdExpect runs fn and compares the commands it sent.
func ssdExpect(t *testing.T, m *connection.DisplayConnectionMock, want string, fn func() error) {
	t.Helper()
	n := len(m.Events)
	if err := fn(); err != nil {
		t.Fatal(err)
	}
	if got := ssdTrace(m, n); got != want {
		t.Errorf("commands = %q, want %q", got, want)
	}
}

func TestSSD1680Init(t *testing.T) {
	_, m := newSSD1680(t, 176, 296)
	ev := m.Events
	if ev[0].Kind != "delay" || ev[0].Timeout != 10*time.Millisecond || ev[1].Kind != "reset" ||
		ev[2].Kind != "waitBusy" || !ev[2].BusyActiveHigh || ev[2].Timeout != 30*time.Second {
		t.Fatalf("events = %+v", ev[:3])
	}
	want := "12: 01:270100 11:03 44:0015 45:00002701 3C:05 18:80 0C:8B9C960F 4E:00 4F:0000"
	if got := ssdTrace(m, 0); got != want {
		t.Fatalf("init = %q", got)
	}
	for _, c := range m.Commands() {
		if !c.HoldCS {
			t.Fatalf("command %02X without CS hold", c.Cmd)
		}
	}
}

func TestSSD1680InvalidArgsAndTimeout(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, wh := range [][2]int{{122, 296}, {184, 296}, {176, 297}, {176, 0}} {
		if _, err := NewSSD1680Minimal(m, wh[0], wh[1], 0); err == nil {
			t.Errorf("size %v accepted", wh)
		}
	}
	m.Ready = false
	if _, err := NewSSD1680Minimal(m, 16, 2, time.Second); !errors.Is(err, ErrSSD1680BusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestSSD1680ShowAndRefresh(t *testing.T) {
	d, m := newSSD1680(t, 16, 2)
	d.SetPixel(0, 0, SSD1680Black)
	d.SetPixel(9, 1, SSD1680Red)
	d.SetPixel(16, 0, SSD1680Black)
	if d.GetPixel(0, 0) != SSD1680Black || d.GetPixel(9, 1) != SSD1680Red {
		t.Fatal("pixel colours")
	}
	ssdExpect(t, m, "4E:00 4F:0000 24:7FFFFFBF 4E:00 4F:0000 26:00000040 22:F7 20:", d.Show)
	d.SetUpdateMode(SSD1680ModeBW)
	ssdExpect(t, m, "22:FF 20:", d.Refresh)
}

func TestSSD1680RegionAndFlip(t *testing.T) {
	d, m := newSSD1680(t, 32, 4)
	d.SetPixel(8, 1, SSD1680Black)
	ssdExpect(t, m, "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000300 22:F7 20:",
		func() error { return d.ShowRegion(9, 1, 3, 2) })
	for _, r := range [][4]int{{0, 0, 0, 1}, {32, 0, 8, 1}} {
		if err := d.ShowRegion(r[0], r[1], r[2], r[3]); !errors.Is(err, ErrSSD1680InvalidWindow) {
			t.Errorf("region %v: %v", r, err)
		}
	}

	d, m = newSSD1680(t, 16, 2)
	ssdExpect(t, m, "11:00 44:0100 45:01000000 4E:01 4F:0100", func() error { return d.SetFlip(true, true) })
	d.SetPixel(0, 0, SSD1680Black)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(ssdTrace(m, n), "24:FEFFFFFF") || d.GetPixel(0, 0) != SSD1680Black {
		t.Fatalf("flip = %s", ssdTrace(m, n))
	}
}

func TestSSD1680SleepWake(t *testing.T) {
	d, m := newSSD1680(t, 16, 2)
	ssdExpect(t, m, "10:01", func() error { return d.Sleep(true) })
	ssdExpect(t, m, "10:03", func() error { return d.Sleep(false) })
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

func TestSSD1680Settings(t *testing.T) {
	d, m := newSSD1680(t, 16, 2)
	ssdExpect(t, m, "01:010005", func() error { return d.SetGateScan(true, false, true) })
	ssdExpect(t, m, "03:17", func() error { return d.SetGateVoltage(20) })
	ssdExpect(t, m, "03:03", func() error { return d.SetGateVoltage(10) })
	ssdExpect(t, m, "04:41A832", func() error { return d.SetSourceVoltage(15, 5, -15) })
	ssdExpect(t, m, "04:4B8E3A", func() error { return d.SetSourceVoltage(17, 2.4, -17) })
	ssdExpect(t, m, "04:23CE0A", func() error { return d.SetSourceVoltage(9, 8.8, -5) })
	ssdExpect(t, m, "04:23CE0A", func() error { return d.SetSourceVoltage(8.95, 8.85, -5) })
	if err := d.SetSourceVoltage(5, 6, -15); !errors.Is(err, ErrSSD1680InvalidVoltage) {
		t.Errorf("vsh1 < vsh2: %v", err)
	}
	ssdExpect(t, m, "2C:08", func() error { return d.SetVcom(-0.2) })
	ssdExpect(t, m, "2C:78", func() error { return d.SetVcom(-3) })
	ssdExpect(t, m, "3C:C0", func() error { return d.SetBorder(0xC0) })
	ssdExpect(t, m, "0C:01020304", func() error { return d.SetSoftStart(1, 2, 3, 4) })
	ssdExpect(t, m, "18:48", func() error { return d.SetTemperatureSensor(false) })
	ssdExpect(t, m, "1A:1900", func() error { return d.WriteTemperature(25) })
	ssdExpect(t, m, "1A:E700", func() error { return d.WriteTemperature(-25) })
	ssdExpect(t, m, "1A:0080", func() error { return d.WriteTemperature(0.5) })
	ssdExpect(t, m, "21:0080", func() error { return d.SetSourceOutputMode(true) })
	ssdExpect(t, m, "7F:", func() error { return d.SendCommand(0x7F, nil) })
}

func TestSSD1680UserLUT(t *testing.T) {
	d, m := newSSD1680(t, 16, 2)
	lut := make([]byte, 159)
	copy(lut[153:], []byte{0x22, 0x17, 0x41, 0xA8, 0x32, 0x36})
	if err := d.WriteLUT(lut[:100]); !errors.Is(err, ErrSSD1680InvalidLUT) {
		t.Fatalf("short lut: %v", err)
	}
	ssdExpect(t, m, "32:"+strings.Repeat("00", 153), func() error { return d.WriteLUT(lut[:153]) })
	ssdExpect(t, m, "22:C7 20:", d.Refresh)
	n := len(m.Events)
	if err := d.WriteLUT(lut); err != nil {
		t.Fatal(err)
	}
	if !strings.HasSuffix(ssdTrace(m, n), " 3F:22 03:17 04:41A832 2C:36") {
		t.Fatalf("lut 159 = %s", ssdTrace(m, n))
	}
	d.SetUpdateMode(SSD1680ModeBW)
	ssdExpect(t, m, "22:CF 20:", d.Refresh)
	if err := d.Wake(); err != nil {
		t.Fatal(err)
	}
	ssdExpect(t, m, "22:FF 20:", d.Refresh)
}

func TestSSD1680DrawingAndBusy(t *testing.T) {
	d, m := newSSD1680(t, 16, 8)
	d.Clear(SSD1680Red)
	if d.GetPixel(5, 5) != SSD1680Red {
		t.Error("clear red")
	}
	d.Clear(SSD1680White)
	d.DrawLine(0, 0, 7, 7, SSD1680Black)
	if d.GetPixel(3, 3) != SSD1680Black || d.GetPixel(3, 4) != SSD1680White {
		t.Error("line")
	}
	d.Clear(SSD1680White)
	d.DrawRect(1, 1, 4, 4, SSD1680Black, false)
	if d.GetPixel(1, 1) != SSD1680Black || d.GetPixel(2, 2) != SSD1680White {
		t.Error("outline rect")
	}
	d.DrawRect(1, 1, 4, 4, SSD1680Red, true)
	if d.GetPixel(2, 2) != SSD1680Red {
		t.Error("filled rect")
	}
	d.Clear(SSD1680White)
	d.Blit(8, 0, []byte{0xA0}, 4, 1, SSD1680Black)
	got := []byte{d.GetPixel(8, 0), d.GetPixel(9, 0), d.GetPixel(10, 0)}
	if !bytes.Equal(got, []byte{SSD1680Black, SSD1680White, SSD1680Black}) {
		t.Errorf("blit = %v", got)
	}
	m.Ready = false
	if err := d.WaitBusy(time.Millisecond); !errors.Is(err, ErrSSD1680BusyTimeout) {
		t.Errorf("wait: %v", err)
	}
	if err := d.Show(); !errors.Is(err, ErrSSD1680BusyTimeout) {
		t.Errorf("show: %v", err)
	}
	m.Ready = true
	if err := d.Show(); err != nil {
		t.Errorf("show after timeout: %v", err)
	}
}
