package display_test

import (
	"bytes"
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func TestUC1701Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewUC1701Minimal(m, display.DefaultUC1701Config())
	if err != nil {
		t.Fatal(err)
	}
	if d.Width() != 102 || d.Height() != 64 {
		t.Errorf("geometry %dx%d", d.Width(), d.Height())
	}
	want := []byte{0xAE, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x27, 0x81, 16, 0xFA, 0x90, 0x2C, 0x2E, 0x2F}
	if m.Events[0].Kind != "reset" || !bytes.Equal(st7565Commands(m)[:len(want)], want) {
		t.Errorf("setup stream % X", st7565Commands(m))
	}
	if len(st7565Data(m)) != 9 {
		t.Errorf("cleared %d pages", len(st7565Data(m)))
	}
	m.Events = nil
	d.SetPixel(101, 63, true)
	st7565Sent(t, m, "show column 0", d.Show(), 0xB0, 0x10, 0x00)
}

func TestUC1701Validation(t *testing.T) {
	for _, change := range []func(c *display.UC1701Config){
		func(c *display.UC1701Config) { c.ResistorRatio = 8 },
		func(c *display.UC1701Config) { c.ColumnOffset = 31 },
		func(c *display.UC1701Config) { c.Contrast = 38 },
		func(c *display.UC1701Config) { c.ResistorRatio, c.Contrast = 6, 49 },
		func(c *display.UC1701Config) { c.ResistorRatio, c.Contrast = 5, 63 },
	} {
		cfg := display.DefaultUC1701Config()
		change(&cfg)
		_, err := display.NewUC1701Minimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), cfg)
		if !errors.Is(err, display.ErrUC1701Argument) {
			t.Errorf("%+v accepted", cfg)
		}
	}
}

func TestUC1701Full(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewUC1701Full(m, display.DefaultUC1701Config())
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	st7565Sent(t, m, "contrast", d.SetContrast(37), 0x81, 37)
	if d.SetContrast(38) == nil {
		t.Error("contrast above the VLCD limit accepted")
	}
	st7565Sent(t, m, "ratio", d.SetResistorRatio(6), 0x26)
	st7565Sent(t, m, "contrast 48", d.SetContrast(48), 0x81, 48)
	if d.SetResistorRatio(7) == nil {
		t.Error("ratio 7 accepted at contrast 48")
	}
	st7565Sent(t, m, "temp", d.SetTempCompensation(-0.05), 0xFA, 0x10)
	if d.SetTempCompensation(-0.1) == nil {
		t.Error("temperature compensation -0.1 accepted")
	}
	st7565Sent(t, m, "sleep", d.Sleep(), 0xAE, 0xA5)
	st7565Sent(t, m, "wake", d.Wake(), 0xA4, 0xAF)
	st7565Sent(t, m, "refresh", d.Refresh(), 0xE2, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x26, 0x81, 48, 0xFA, 0x10, 0x2F)
}

func TestNT7534(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewNT7534Full(m, display.DefaultNT7534Config())
	if err != nil {
		t.Fatal(err)
	}
	want := []byte{0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x24, 0x81, 32, 0x2C, 0x2E, 0x2F}
	if !bytes.Equal(st7565Commands(m)[:len(want)], want) {
		t.Errorf("setup stream % X", st7565Commands(m))
	}
	m.Events = nil
	st7565Sent(t, m, "n line", d.SetNLine(13), 0x85, 12)
	st7565Sent(t, m, "ratio", d.SetResistorRatio(5), 0x25)
	st7565Sent(t, m, "refresh", d.Refresh(), 0xE2, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x25, 0x81, 32, 0x85, 12, 0x2F)
	st7565Sent(t, m, "n line off", d.SetNLine(0), 0x84)
	if d.SetNLine(33) == nil {
		t.Error("n line 33 accepted")
	}
}
