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

// ssd75Trace renders the commands recorded since event n as "CC:bytes CC:bytes".
func ssd75Trace(m *connection.DisplayConnectionMock, n int) string {
	var out []string
	for _, e := range m.Events[n:] {
		if e.Kind == "command" {
			out = append(out, fmt.Sprintf("%02X:%X", e.Cmd, e.Data))
		}
	}
	return strings.Join(out, " ")
}

func newSSD1675A(t *testing.T, w, h int) (*SSD1675AFull, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewSSD1675AFull(m, w, h, 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

// ssd75Expect runs fn and compares the commands it sent.
func ssd75Expect(t *testing.T, m *connection.DisplayConnectionMock, want string, fn func() error) {
	t.Helper()
	n := len(m.Events)
	if err := fn(); err != nil {
		t.Fatal(err)
	}
	if got := ssd75Trace(m, n); got != want {
		t.Errorf("commands = %q, want %q", got, want)
	}
}

const ssd1675aOTP = "1A:1900 22:90 20: 22:C7 20:"

func TestSSD1675AInit(t *testing.T) {
	_, m := newSSD1675A(t, 160, 296)
	ev := m.Events
	if ev[0].Kind != "delay" || ev[0].Timeout != 10*time.Millisecond || ev[1].Kind != "reset" ||
		ev[2].Kind != "waitBusy" || !ev[2].BusyActiveHigh || ev[2].Timeout != 30*time.Second {
		t.Fatalf("events = %+v", ev[:3])
	}
	want := "12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 4E:00 4F:0000"
	if got := ssd75Trace(m, 0); got != want {
		t.Fatalf("init = %q", got)
	}
	for _, c := range m.Commands() {
		if !c.HoldCS {
			t.Fatalf("command %02X without CS hold", c.Cmd)
		}
	}
	_, m = newSSD1675A(t, 122, 250)
	if !strings.Contains(ssd75Trace(m, 0), "44:000F 45:0000F900") {
		t.Errorf("122 x 250 stride: %s", ssd75Trace(m, 0))
	}
}

func TestSSD1675AInvalidArgsAndTimeout(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, wh := range [][2]int{{0, 296}, {161, 296}, {160, 15}, {160, 297}} {
		if _, err := NewSSD1675AMinimal(m, wh[0], wh[1], 0); err == nil {
			t.Errorf("size %v accepted", wh)
		}
	}
	m.Ready = false
	if _, err := NewSSD1675AMinimal(m, 16, 16, time.Second); !errors.Is(err, ErrSSD1675ABusyTimeout) {
		t.Fatalf("err = %v", err)
	}
}

func TestSSD1675AShowAndRefresh(t *testing.T) {
	d, m := newSSD1675A(t, 16, 16)
	d.SetPixel(0, 0, SSD1675ABlack)
	d.SetPixel(9, 1, SSD1675ARed)
	d.SetPixel(16, 0, SSD1675ABlack)
	if d.GetPixel(0, 0) != SSD1675ABlack || d.GetPixel(9, 1) != SSD1675ARed {
		t.Fatal("pixel colours")
	}
	ssd75Expect(t, m, "4E:00 4F:0000 24:7FFFFFBF"+strings.Repeat("FF", 28)+" 4E:00 4F:0000 26:00000040"+
		strings.Repeat("00", 28)+" "+ssd1675aOTP, d.Show)
	ssd75Expect(t, m, ssd1675aOTP, d.Refresh)
}

func TestSSD1675ARegionAndFlip(t *testing.T) {
	d, m := newSSD1675A(t, 32, 16)
	d.SetPixel(8, 1, SSD1675ABlack)
	ssd75Expect(t, m, "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000F00 "+ssd1675aOTP,
		func() error { return d.ShowRegion(9, 1, 3, 2) })
	for _, r := range [][4]int{{0, 0, 0, 1}, {32, 0, 8, 1}} {
		if err := d.ShowRegion(r[0], r[1], r[2], r[3]); !errors.Is(err, ErrSSD1675AInvalidWindow) {
			t.Errorf("region %v: %v", r, err)
		}
	}

	d, m = newSSD1675A(t, 16, 16)
	ssd75Expect(t, m, "11:00 44:0100 45:0F000000 4E:01 4F:0F00", func() error { return d.SetFlip(true, true) })
	d.SetPixel(0, 0, SSD1675ABlack)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(ssd75Trace(m, n), "24:FE"+strings.Repeat("FF", 31)) || d.GetPixel(0, 0) != SSD1675ABlack {
		t.Fatalf("flip = %s", ssd75Trace(m, n))
	}
}

func TestSSD1675ASleepWake(t *testing.T) {
	d, m := newSSD1675A(t, 16, 16)
	ssd75Expect(t, m, "10:01", func() error { return d.Sleep(true) })
	ssd75Expect(t, m, "10:03", func() error { return d.Sleep(false) })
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

func TestSSD1675ASettings(t *testing.T) {
	d, m := newSSD1675A(t, 16, 16)
	ssd75Expect(t, m, "01:0F0005 0F:0000", func() error { return d.SetGateScan(true, false, true, 0) })
	ssd75Expect(t, m, "01:0F0000 0F:0500", func() error { return d.SetGateScan(false, false, false, 5) })
	ssd75Expect(t, m, "03:19", func() error { return d.SetGateVoltage(21) })
	ssd75Expect(t, m, "03:03", func() error { return d.SetGateVoltage(10) })
	ssd75Expect(t, m, "03:19", func() error { return d.SetGateVoltage(30) })
	ssd75Expect(t, m, "04:41A832", func() error { return d.SetSourceVoltage(15, 5, -15) })
	ssd75Expect(t, m, "04:508E3E", func() error { return d.SetSourceVoltage(18, 2.4, -18) })
	ssd75Expect(t, m, "04:23CE1A", func() error { return d.SetSourceVoltage(9, 8.8, -9) })
	ssd75Expect(t, m, "04:23CE1A", func() error { return d.SetSourceVoltage(8.95, 8.85, -9) })
	ssd75Expect(t, m, "2C:08", func() error { return d.SetVcom(-0.2) })
	ssd75Expect(t, m, "2C:28", func() error { return d.SetVcom(-1) })
	ssd75Expect(t, m, "2C:78", func() error { return d.SetVcom(-3) })
	ssd75Expect(t, m, "3C:C0", func() error { return d.SetBorder(0xC0) })
	ssd75Expect(t, m, "0C:01020304", func() error { return d.SetSoftStart(1, 2, 3, 4) })
	ssd75Expect(t, m, "3A:30 3B:0A", func() error { return d.SetFrameTiming(48, 10) })
	ssd75Expect(t, m, "7F:", func() error { return d.SendCommand(0x7F, nil) })
}

func TestSSD1675ATemperatureAndWaveform(t *testing.T) {
	d, m := newSSD1675A(t, 16, 16)
	ssd75Expect(t, m, "", func() error { d.SetTemperature(-25); return nil })
	ssd75Expect(t, m, "1A:E700 22:90 20: 22:C7 20:", d.Refresh)
	d.SetTemperature(0.5)
	ssd75Expect(t, m, "1A:0080 22:90 20: 22:C7 20:", d.Refresh)
	d.SetTemperature(25)
	d.UseExternalSensor(true)
	ssd75Expect(t, m, "22:B0 20: 22:C7 20:", d.Refresh)
	d.UseExternalSensor(false)

	lut := make([]byte, 76)
	copy(lut[70:], []byte{0x17, 0x41, 0xAC, 0x32, 0x1B, 0x07})
	if err := d.WriteLUT(lut[:71]); !errors.Is(err, ErrSSD1675AInvalidLUT) {
		t.Fatalf("bad lut: %v", err)
	}
	ssd75Expect(t, m, "32:"+strings.Repeat("00", 70), func() error { return d.WriteLUT(lut[:70]) })
	ssd75Expect(t, m, "22:C7 20:", d.Refresh)
	ssd75Expect(t, m, "32:"+strings.Repeat("00", 70)+" 03:17 04:41AC32 3A:1B 3B:07", func() error { return d.WriteLUT(lut) })
	n := len(m.Events)
	if err := d.Wake(); err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(ssd75Trace(m, n), "32:"+strings.Repeat("00", 70)) {
		t.Errorf("wake does not send the user waveform: %s", ssd75Trace(m, n))
	}
	d.UseOTPWaveform()
	ssd75Expect(t, m, ssd1675aOTP, d.Refresh)
}

func TestSSD1675ADrawingAndBusy(t *testing.T) {
	d, m := newSSD1675A(t, 16, 16)
	d.Clear(SSD1675ARed)
	if d.GetPixel(5, 5) != SSD1675ARed {
		t.Error("clear red")
	}
	d.Clear(SSD1675AWhite)
	d.DrawLine(0, 0, 7, 7, SSD1675ABlack)
	if d.GetPixel(3, 3) != SSD1675ABlack || d.GetPixel(3, 4) != SSD1675AWhite {
		t.Error("line")
	}
	d.Clear(SSD1675AWhite)
	d.DrawRect(1, 1, 4, 4, SSD1675ABlack, false)
	if d.GetPixel(1, 1) != SSD1675ABlack || d.GetPixel(2, 2) != SSD1675AWhite {
		t.Error("outline rect")
	}
	d.DrawRect(1, 1, 4, 4, SSD1675ARed, true)
	if d.GetPixel(2, 2) != SSD1675ARed {
		t.Error("filled rect")
	}
	d.Clear(SSD1675AWhite)
	d.Blit(8, 0, []byte{0xA0}, 4, 1, SSD1675ABlack)
	got := []byte{d.GetPixel(8, 0), d.GetPixel(9, 0), d.GetPixel(10, 0)}
	if !bytes.Equal(got, []byte{SSD1675ABlack, SSD1675AWhite, SSD1675ABlack}) {
		t.Errorf("blit = %v", got)
	}
	m.Ready = false
	if err := d.WaitBusy(time.Millisecond); !errors.Is(err, ErrSSD1675ABusyTimeout) {
		t.Errorf("wait: %v", err)
	}
	if err := d.Show(); !errors.Is(err, ErrSSD1675ABusyTimeout) {
		t.Errorf("show: %v", err)
	}
	m.Ready = true
	if err := d.Show(); err != nil {
		t.Errorf("show after timeout: %v", err)
	}
}
