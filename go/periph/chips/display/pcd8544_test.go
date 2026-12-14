package display_test

import (
	"bytes"
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func pcd8544Commands(m *connection.DisplayConnectionMock) []byte {
	var out []byte
	for _, e := range m.Events {
		if e.Kind == "command" {
			out = append(out, e.Cmd)
		}
	}
	return out
}

func pcd8544Data(m *connection.DisplayConnectionMock) []byte {
	var out []byte
	for _, e := range m.Events {
		if e.Kind == "data" {
			out = append(out, e.Data...)
		}
	}
	return out
}

func pcd8544Sent(t *testing.T, m *connection.DisplayConnectionMock, label string, err error, want ...byte) {
	t.Helper()
	if err != nil {
		t.Errorf("%s: %v", label, err)
	}
	if got := pcd8544Commands(m); !bytes.Equal(got, want) {
		t.Errorf("%s: got % X, want % X", label, got, want)
	}
	m.Events = nil
}

func newPCD8544(t *testing.T) (*connection.DisplayConnectionMock, *display.PCD8544Full) {
	t.Helper()
	m := &connection.DisplayConnectionMock{}
	d, err := display.NewPCD8544Full(m, display.DefaultPCD8544Config())
	if err != nil {
		t.Fatal(err)
	}
	return m, d
}

func TestPCD8544Initialisation(t *testing.T) {
	m, _ := newPCD8544(t)
	if m.Events[0].Kind != "reset" {
		t.Error("reset must come first")
	}
	if !bytes.Equal(pcd8544Data(m), make([]byte, 504)) {
		t.Error("RAM must be cleared with 504 zeros")
	}
	pcd8544Sent(t, m, "init", nil, 0x21, 0x04, 0x13, 0xBC, 0x20, 0x40, 0x80, 0x0C)
}

func TestPCD8544PixelsAndShow(t *testing.T) {
	m, d := newPCD8544(t)
	m.Events = nil
	d.SetPixel(3, 10, true)
	d.SetPixel(83, 47, true)
	d.SetPixel(84, 0, true)
	d.SetPixel(-1, 5, true)
	err := d.Show()
	frame := pcd8544Data(m)
	if len(frame) != 504 || frame[87] != 0x04 || frame[503] != 0x80 {
		t.Error("pixels not mapped to the RAM layout")
	}
	pcd8544Sent(t, m, "show", err, 0x40, 0x80)
}

func TestPCD8544Arguments(t *testing.T) {
	for _, cfg := range []display.PCD8544Config{{Contrast: 91, Bias: 3}, {Contrast: 60, Bias: 8},
		{Contrast: 60, Bias: 3, TempCoefficient: 4}} {
		m := &connection.DisplayConnectionMock{}
		if _, err := display.NewPCD8544Minimal(m, cfg); !errors.Is(err, display.ErrPCD8544Argument) || len(m.Events) != 0 {
			t.Errorf("%+v: expected an argument error without transfers", cfg)
		}
	}
	_, d := newPCD8544(t)
	if d.SetContrast(91) == nil || d.SetBias(8) == nil || d.SetTempCoefficient(4) == nil || d.Blit(0, 3, []byte{1}, 1) == nil {
		t.Error("out-of-range arguments must be rejected")
	}
}

func TestPCD8544DriveSettingsAndModes(t *testing.T) {
	m, d := newPCD8544(t)
	m.Events = nil
	pcd8544Sent(t, m, "contrast", d.SetContrast(90), 0x21, 0xDA, 0x20)
	pcd8544Sent(t, m, "bias", d.SetBias(4), 0x21, 0x14, 0x20)
	pcd8544Sent(t, m, "tc", d.SetTempCoefficient(2), 0x21, 0x06, 0x20)
	pcd8544Sent(t, m, "invert", d.SetInvert(true), 0x0D)
	pcd8544Sent(t, m, "all on", d.SetAllOn(true), 0x09)
	pcd8544Sent(t, m, "invert while all on", d.SetInvert(true))
	pcd8544Sent(t, m, "off", d.SetDisplay(false), 0x08)
	pcd8544Sent(t, m, "invert while off", d.SetInvert(false))
	pcd8544Sent(t, m, "all on while off", d.SetAllOn(true))
	pcd8544Sent(t, m, "on", d.SetDisplay(true), 0x09)
	pcd8544Sent(t, m, "invert again", d.SetInvert(true))
	pcd8544Sent(t, m, "all off", d.SetAllOn(false), 0x0D)
	pcd8544Sent(t, m, "normal", d.SetInvert(false), 0x0C)
	pcd8544Sent(t, m, "raw", d.SendCommand(0x00, 0x00), 0x00, 0x00)
}

func TestPCD8544SleepWakeRefresh(t *testing.T) {
	m, d := newPCD8544(t)
	d.Fill(true)
	m.Events = nil
	err := d.Sleep()
	if !bytes.Equal(pcd8544Data(m), make([]byte, 504)) || !d.GetPixel(0, 0) {
		t.Error("sleep must blank the RAM and keep the framebuffer")
	}
	pcd8544Sent(t, m, "sleep", err, 0x08, 0x40, 0x80, 0x24)
	full := bytes.Repeat([]byte{0xFF}, 504)
	err = d.Wake()
	if !bytes.Equal(pcd8544Data(m), full) {
		t.Error("wake must rewrite the RAM")
	}
	pcd8544Sent(t, m, "wake", err, 0x20, 0x40, 0x80, 0x0C)
	_ = d.SetContrast(10)
	_ = d.SetInvert(true)
	m.Events = nil
	err = d.Refresh()
	if m.Events[0].Kind != "reset" || !bytes.Equal(pcd8544Data(m), full) {
		t.Error("refresh must reset and rewrite the picture")
	}
	pcd8544Sent(t, m, "refresh", err, 0x21, 0x04, 0x13, 0x8A, 0x20, 0x40, 0x80, 0x0D)
}

func TestPCD8544PartialUpdateAndDrawing(t *testing.T) {
	m, d := newPCD8544(t)
	m.Events = nil
	err := d.ShowPage(2)
	if len(pcd8544Data(m)) != 84 {
		t.Error("show_page writes one bank")
	}
	pcd8544Sent(t, m, "show page", err, 0x42, 0x80)
	pcd8544Sent(t, m, "page out of range", d.ShowPage(6))
	d.DrawLine(0, 0, 9, 9, true)
	if !d.GetPixel(5, 5) || d.GetPixel(5, 6) {
		t.Error("line")
	}
	d.Fill(false)
	d.DrawRect(10, 20, 3, 3, true, true)
	if !d.GetPixel(12, 22) || d.GetPixel(13, 22) {
		t.Error("filled rectangle")
	}
	d.Fill(false)
	if err := d.Blit(4, 8, []byte{0xFF, 0x01}, 1); err != nil || !d.GetPixel(4, 15) || !d.GetPixel(5, 8) || d.GetPixel(5, 9) {
		t.Error("blit")
	}
}
