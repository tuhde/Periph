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

// il3820Trace renders the commands recorded since event n as "CC:bytes CC:bytes".
func il3820Trace(m *connection.DisplayConnectionMock, n int) string {
	var out []string
	for _, e := range m.Events[n:] {
		if e.Kind == "command" {
			out = append(out, fmt.Sprintf("%02X:%X", e.Cmd, e.Data))
		}
	}
	return strings.Join(out, " ")
}

func newIL3820(t *testing.T, w, h int) (*IL3820Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewIL3820Full(m, w, h, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

// il3820Expect runs fn and compares the commands it sent.
func il3820Expect(t *testing.T, m *connection.DisplayConnectionMock, want string, fn func() error) {
	t.Helper()
	n := len(m.Events)
	if err := fn(); err != nil {
		t.Fatal(err)
	}
	if got := il3820Trace(m, n); got != want {
		t.Errorf("commands = %q, want %q", got, want)
	}
}

const il3820OTP = "1A:1900 22:FF 20:"

func il3820Sync(frame string) string { return "4E:00 4F:0000 24:" + frame }

func TestIL3820Init(t *testing.T) {
	_, m := newIL3820(t, 240, 320)
	ev := m.Events
	if ev[0].Kind != "delay" || ev[0].Timeout != 10*time.Millisecond || ev[1].Kind != "reset" ||
		ev[2].Kind != "waitBusy" || !ev[2].BusyActiveHigh || ev[2].Timeout != 30*time.Second {
		t.Fatalf("events = %+v", ev[:3])
	}
	want := "01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 4E:00 4F:0000"
	if got := il3820Trace(m, 0); got != want {
		t.Fatalf("init = %q", got)
	}
	for _, c := range m.Commands() {
		if !c.HoldCS {
			t.Fatalf("command %02X without CS hold", c.Cmd)
		}
	}
	_, m = newIL3820(t, 128, 296)
	if !strings.Contains(il3820Trace(m, 0), "44:000F 45:00002701") {
		t.Errorf("128 x 296 stride: %s", il3820Trace(m, 0))
	}
}

func TestIL3820InvalidArgsAndTimeout(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, wh := range [][2]int{{0, 320}, {241, 320}, {240, 15}, {240, 321}} {
		if _, err := NewIL3820Minimal(m, wh[0], wh[1], 0); err == nil {
			t.Errorf("size %v accepted", wh)
		}
	}
	m.Ready = false
	if _, err := NewIL3820Minimal(m, 16, 16, time.Second); !errors.Is(err, ErrIL3820BusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestIL3820ShowAndRefresh(t *testing.T) {
	d, m := newIL3820(t, 16, 16)
	d.SetPixel(0, 0, IL3820Black)
	d.SetPixel(9, 1, IL3820Black)
	d.SetPixel(16, 0, IL3820Black)
	if d.GetPixel(0, 0) != IL3820Black || d.GetPixel(9, 1) != IL3820Black {
		t.Fatal("pixel colours")
	}
	frame := "7FFFFFBF" + strings.Repeat("FF", 28)
	il3820Expect(t, m, il3820Sync(frame)+" "+il3820OTP+" "+il3820Sync(frame), d.Show)
	il3820Expect(t, m, il3820OTP+" "+il3820Sync(frame), d.Refresh)
}

func TestIL3820RegionAndFlip(t *testing.T) {
	d, m := newIL3820(t, 32, 16)
	d.SetPixel(8, 1, IL3820Black)
	frame := strings.Repeat("FF", 5) + "7F" + strings.Repeat("FF", 58)
	il3820Expect(t, m, "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 "+il3820OTP+" "+il3820Sync(frame),
		func() error { return d.ShowRegion(9, 1, 3, 2) })
	for _, r := range [][4]int{{0, 0, 0, 1}, {32, 0, 8, 1}} {
		if err := d.ShowRegion(r[0], r[1], r[2], r[3]); !errors.Is(err, ErrIL3820InvalidWindow) {
			t.Errorf("region %v: %v", r, err)
		}
	}

	d, m = newIL3820(t, 16, 16)
	il3820Expect(t, m, "11:00 44:0100 45:0F000000 4E:01 4F:0F00", func() error { return d.SetFlip(true, true) })
	d.SetPixel(0, 0, IL3820Black)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(il3820Trace(m, n), "24:FE"+strings.Repeat("FF", 31)) || d.GetPixel(0, 0) != IL3820Black {
		t.Fatalf("flip = %s", il3820Trace(m, n))
	}
}

func TestIL3820SleepWake(t *testing.T) {
	d, m := newIL3820(t, 16, 16)
	il3820Expect(t, m, "10:01", d.Sleep)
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
	if err := d.Sleep(); err != nil {
		t.Fatal(err)
	}
	if err := d.Wake(); err != nil || resets() != 3 {
		t.Fatalf("wake: %v, %d resets", err, resets())
	}
}

func TestIL3820Settings(t *testing.T) {
	d, m := newIL3820(t, 16, 16)
	il3820Expect(t, m, "01:0F0005 0F:0000", func() error { return d.SetGateScan(true, false, true, 0) })
	il3820Expect(t, m, "01:0F0000 0F:0500", func() error { return d.SetGateScan(false, false, false, 5) })
	il3820Expect(t, m, "03:EA", func() error { return d.SetGateVoltage(22, -20) })
	il3820Expect(t, m, "03:00", func() error { return d.SetGateVoltage(15, -15) })
	il3820Expect(t, m, "03:C6", func() error { return d.SetGateVoltage(21, -18) })
	il3820Expect(t, m, "03:EA", func() error { return d.SetGateVoltage(30, -30) })
	il3820Expect(t, m, "04:0A", func() error { return d.SetSourceVoltage(15) })
	il3820Expect(t, m, "04:00", func() error { return d.SetSourceVoltage(10) })
	il3820Expect(t, m, "04:0E", func() error { return d.SetSourceVoltage(17) })
	il3820Expect(t, m, "04:0E", func() error { return d.SetSourceVoltage(20) })
	il3820Expect(t, m, "2C:55", func() error { return d.SetVcom(0x55) })
	il3820Expect(t, m, "3C:C0", func() error { return d.SetBorder(0xC0) })
	il3820Expect(t, m, "0C:CFCE8D", func() error { return d.SetSoftStart(0xCF, 0xCE, 0x8D) })
	il3820Expect(t, m, "0B:05", func() error { return d.SetNonOverlap(10) })
	il3820Expect(t, m, "0B:02", func() error { return d.SetNonOverlap(4) })
	il3820Expect(t, m, "0B:0E", func() error { return d.SetNonOverlap(40) })
	il3820Expect(t, m, "3A:16 3B:08", func() error { return d.SetFrameTiming(22, 8) })
	il3820Expect(t, m, "21:92", func() error { return d.SetInitialUpdate(2, true, 1) })
	il3820Expect(t, m, "21:01", func() error { return d.SetInitialUpdate(1, false, 0) })
	il3820Expect(t, m, "FF:", func() error { return d.SendCommand(0xFF, nil) })
}

func TestIL3820TemperatureAndWaveform(t *testing.T) {
	d, m := newIL3820(t, 16, 16)
	white := il3820Sync(strings.Repeat("FF", 32))
	il3820Expect(t, m, "", func() error { d.SetTemperature(-25); return nil })
	il3820Expect(t, m, "1A:E700 22:FF 20: "+white, d.Refresh)
	d.SetTemperature(0.5)
	il3820Expect(t, m, "1A:0080 22:FF 20: "+white, d.Refresh)
	d.SetTemperature(25)
	d.UseExternalSensor(true)
	il3820Expect(t, m, "1D: 22:FF 20: "+white, d.Refresh)
	d.UseExternalSensor(false)
	d.SetInitialDisplay(false)
	il3820Expect(t, m, "1A:1900 22:F7 20: "+white, d.Refresh)
	d.SetInitialDisplay(true)

	if err := d.WriteLUT(make([]byte, 70)); !errors.Is(err, ErrIL3820InvalidLUT) {
		t.Fatalf("bad lut: %v", err)
	}
	il3820Expect(t, m, "32:"+strings.Repeat("00", 30), func() error { return d.WriteLUT(make([]byte, 30)) })
	il3820Expect(t, m, "22:C0 20: 22:0C 20: 22:03 20: "+white, d.Refresh)
	d.SetInitialDisplay(false)
	n := len(m.Events)
	if err := d.Refresh(); err != nil || !strings.Contains(il3820Trace(m, n), "22:04") {
		t.Errorf("user lut without initial display: %s", il3820Trace(m, n))
	}
	d.SetInitialDisplay(true)
	if err := d.SetInitialUpdate(1, false, 0); err != nil {
		t.Fatal(err)
	}
	n = len(m.Events)
	if err := d.Wake(); err != nil {
		t.Fatal(err)
	}
	got := il3820Trace(m, n)
	if !strings.Contains(got, "32:"+strings.Repeat("00", 30)) || !strings.Contains(got, "21:01") {
		t.Errorf("wake does not send the user waveform and update control: %s", got)
	}
	d.UseOTPWaveform()
	il3820Expect(t, m, il3820OTP+" "+white, d.Refresh)
}

func TestIL3820DrawingAndBusy(t *testing.T) {
	d, m := newIL3820(t, 16, 16)
	d.Clear(IL3820Black)
	if d.GetPixel(5, 5) != IL3820Black {
		t.Error("clear black")
	}
	d.Clear(IL3820White)
	d.DrawLine(0, 0, 7, 7, IL3820Black)
	if d.GetPixel(3, 3) != IL3820Black || d.GetPixel(3, 4) != IL3820White {
		t.Error("line")
	}
	d.Clear(IL3820White)
	d.DrawRect(1, 1, 4, 4, IL3820Black, false)
	if d.GetPixel(1, 1) != IL3820Black || d.GetPixel(2, 2) != IL3820White {
		t.Error("outline rect")
	}
	d.DrawRect(1, 1, 4, 4, IL3820Black, true)
	if d.GetPixel(2, 2) != IL3820Black {
		t.Error("filled rect")
	}
	d.Clear(IL3820White)
	d.Blit(8, 0, []byte{0xA0}, 4, 1, IL3820Black)
	got := []byte{d.GetPixel(8, 0), d.GetPixel(9, 0), d.GetPixel(10, 0)}
	if !bytes.Equal(got, []byte{IL3820Black, IL3820White, IL3820Black}) {
		t.Errorf("blit = %v", got)
	}
	m.Ready = false
	if err := d.WaitBusy(time.Millisecond); !errors.Is(err, ErrIL3820BusyTimeout) {
		t.Errorf("wait: %v", err)
	}
	if err := d.Show(); !errors.Is(err, ErrIL3820BusyTimeout) {
		t.Errorf("show: %v", err)
	}
	m.Ready = true
	if err := d.Show(); err != nil {
		t.Errorf("show after timeout: %v", err)
	}
}
