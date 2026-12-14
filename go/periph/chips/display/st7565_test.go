package display_test

import (
	"bytes"
	"errors"
	"testing"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

// st7565I2C logs every I2C write.
type st7565I2C struct{ writes [][]byte }

func (m *st7565I2C) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *st7565I2C) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *st7565I2C) WriteRead(d []byte, n int) ([]byte, error) { return m.Read(n) }
func (m *st7565I2C) Close() error                              { return nil }
func (m *st7565I2C) Enable()                                   {}
func (m *st7565I2C) Disable()                                  {}
func (m *st7565I2C) IsEnabled() bool                           { return true }
func (m *st7565I2C) IntPin() connection.InputPin               { return nil }
func (m *st7565I2C) EnPin() connection.OutputPin               { return nil }

func st7565Commands(m *connection.DisplayConnectionMock) []byte {
	var out []byte
	for _, e := range m.Events {
		if e.Kind == "command" {
			out = append(out, e.Cmd)
		}
	}
	return out
}

func st7565Data(m *connection.DisplayConnectionMock) [][]byte {
	var out [][]byte
	for _, e := range m.Events {
		if e.Kind == "data" {
			out = append(out, e.Data)
		}
	}
	return out
}

func st7565Sent(t *testing.T, m *connection.DisplayConnectionMock, label string, err error, want ...byte) {
	t.Helper()
	if err != nil {
		t.Errorf("%s: %v", label, err)
	}
	got := st7565Commands(m)
	if len(got) < len(want) || !bytes.Equal(got[:len(want)], want) {
		t.Errorf("%s: got % X, want % X", label, got, want)
	}
	m.Events = nil
}

func newST7565(t *testing.T) (*connection.DisplayConnectionMock, *display.ST7565Full) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7565Full(m, display.DefaultST7565Config())
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return m, d
}

func TestST7565Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7565Minimal(m, display.DefaultST7565Config())
	if err != nil {
		t.Fatal(err)
	}
	if d.Width() != 128 || d.Height() != 64 {
		t.Errorf("geometry %dx%d", d.Width(), d.Height())
	}
	if m.Events[0].Kind != "reset" {
		t.Errorf("first event %q", m.Events[0].Kind)
	}
	c := st7565Commands(m)
	want := []byte{0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x27, 0x81, 22, 0x2C, 0x2E, 0x2F, 0xB0, 0x10, 0x00}
	if !bytes.Equal(c[:len(want)], want) {
		t.Errorf("setup: % X", c[:len(want)])
	}
	if tail := c[len(c)-4:]; !bytes.Equal(tail, []byte{0xB8, 0x10, 0x00, 0xAF}) {
		t.Errorf("tail: % X", tail)
	}
	blocks := st7565Data(m)
	if len(blocks) != 9 {
		t.Fatalf("%d data blocks", len(blocks))
	}
	for _, b := range blocks {
		if !bytes.Equal(b, make([]byte, 132)) {
			t.Errorf("RAM clear block: % X", b)
		}
	}
}

func TestST7565Show(t *testing.T) {
	m, d := newST7565(t)
	d.SetPixel(3, 10, true)
	d.SetPixel(127, 63, true)
	d.SetPixel(128, 0, true)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	if got := st7565Commands(m)[:3]; !bytes.Equal(got, []byte{0xB0, 0x10, 0x04}) {
		t.Errorf("address: % X", got)
	}
	blocks := st7565Data(m)
	if len(blocks) != 8 || blocks[1][3] != 0x04 || blocks[7][127] != 0x80 {
		t.Errorf("picture data wrong")
	}
}

func TestST7565Validation(t *testing.T) {
	for i, change := range []func(*display.ST7565Config){
		func(c *display.ST7565Config) { c.Width = 133 },
		func(c *display.ST7565Config) { c.Height = 60 },
		func(c *display.ST7565Config) { c.ColumnOffset = 5 },
		func(c *display.ST7565Config) { c.Bias = 8 },
		func(c *display.ST7565Config) { c.RegulationRatio = 4.2 },
		func(c *display.ST7565Config) { c.Contrast = 64 },
		func(c *display.ST7565Config) { c.Booster = 3 },
	} {
		c := display.DefaultST7565Config()
		change(&c)
		_, err := display.NewST7565Minimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), c)
		if !errors.Is(err, display.ErrST7565Argument) {
			t.Errorf("case %d: %v", i, err)
		}
	}
	c := display.DefaultST7567Config()
	c.Booster = 6
	if _, err := display.NewST7567Minimal(&st7565I2C{}, c); !errors.Is(err, display.ErrST7565Argument) {
		t.Errorf("ST7567 booster 6: %v", err)
	}

	c = display.DefaultST7565Config()
	c.Bias, c.RegulationRatio, c.Contrast, c.Booster, c.SegReverse, c.ComReverse = 7, 3.0, 0, 6, true, false
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7565Full(m, c)
	if err != nil {
		t.Fatal(err)
	}
	st7565Sent(t, m, "options", nil, 0xAE, 0xA3, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0xF8, 0x03, 0x20, 0x81, 0x00)
	st7565Sent(t, m, "reversed SEG column", d.Show(), 0xB0, 0x10, 0x00)
}

func TestST7567I2CInit(t *testing.T) {
	m := &st7565I2C{}
	if _, err := display.NewST7567Minimal(m, display.DefaultST7567Config()); err != nil {
		t.Fatal(err)
	}
	want := [][]byte{
		{0x00, 0xE2},
		{0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32},
		{0x00, 0x2C, 0x2E, 0x2F},
		{0x00, 0xB0, 0x10, 0x00},
	}
	for i, w := range want {
		if !bytes.Equal(m.writes[i], w) {
			t.Errorf("write %d: % X, want % X", i, m.writes[i], w)
		}
	}
	for i, n := range []int{31, 31, 31, 31, 8} {
		if w := m.writes[4+i]; w[0] != 0x40 || len(w) != n+1 {
			t.Errorf("chunk %d: %d bytes", i, len(w))
		}
	}
	if len(m.writes) != 3+9*6+1 || !bytes.Equal(m.writes[len(m.writes)-1], []byte{0x00, 0xAF}) {
		t.Errorf("%d writes", len(m.writes))
	}
}

func TestST7565Commands(t *testing.T) {
	m, d := newST7565(t)
	st7565Sent(t, m, "contrast", d.SetContrast(63), 0x81, 63)
	st7565Sent(t, m, "ratio", d.SetRegulationRatio(5.5), 0x25)
	st7565Sent(t, m, "bias 7", d.SetBias(7), 0xA3)
	st7565Sent(t, m, "bias 9", d.SetBias(9), 0xA2)
	st7565Sent(t, m, "booster", d.SetBooster(6), 0xF8, 0x03)
	st7565Sent(t, m, "power", d.SetPower(true, false, true), 0x2D)
	st7565Sent(t, m, "display off", d.SetDisplay(false), 0xAE)
	st7565Sent(t, m, "display on", d.SetDisplay(true), 0xAF)
	st7565Sent(t, m, "sleep", d.Sleep(), 0xAE, 0xA5)
	st7565Sent(t, m, "wake", d.Wake(), 0xA4, 0xAF)
	st7565Sent(t, m, "all on", d.SetAllOn(true), 0xA5)
	st7565Sent(t, m, "sleep", d.Sleep(), 0xAE, 0xA5)
	st7565Sent(t, m, "wake keeps all on", d.Wake(), 0xA5, 0xAF)
	st7565Sent(t, m, "all off", d.SetAllOn(false), 0xA4)
	st7565Sent(t, m, "invert", d.SetInvert(true), 0xA7)
	st7565Sent(t, m, "normal", d.SetInvert(false), 0xA6)
	st7565Sent(t, m, "start line", d.SetStartLine(40), 0x68)
	st7565Sent(t, m, "flip", d.SetFlip(true, true), 0xA1, 0xC0, 0xB0, 0x10, 0x00)
	st7565Sent(t, m, "unflip", d.SetFlip(false, false), 0xA0, 0xC8, 0xB0, 0x10, 0x04)
	st7565Sent(t, m, "raw", d.SendCommand(0xE3, 0xE3), 0xE3, 0xE3)
	st7565Sent(t, m, "show page", d.ShowPage(2), 0xB2, 0x10, 0x04)
	if err := d.ShowPage(8); err != nil || len(m.Events) != 0 {
		t.Errorf("page 8 must be ignored")
	}
	icons := bytes.Repeat([]byte{0xFF, 0x02}, 64)
	if err := d.WriteIcons(icons); err != nil {
		t.Fatal(err)
	}
	if got := st7565Data(m)[0][:2]; !bytes.Equal(got, []byte{1, 0}) {
		t.Errorf("icons: % X", got)
	}
	st7565Sent(t, m, "icons", nil, 0xB8, 0x10, 0x04)
	for label, err := range map[string]error{
		"contrast": d.SetContrast(64), "ratio": d.SetRegulationRatio(5.25), "bias": d.SetBias(8),
		"booster": d.SetBooster(7), "icons": d.WriteIcons(icons[:10]), "blit": d.Blit(0, 3, []byte{1}, 1),
	} {
		if !errors.Is(err, display.ErrST7565Argument) {
			t.Errorf("%s: %v", label, err)
		}
	}
}

func TestST7565Refresh(t *testing.T) {
	m, d := newST7565(t)
	for _, err := range []error{
		d.SetBooster(6), d.SetRegulationRatio(5.5), d.SetContrast(10), d.SetInvert(true), d.SetStartLine(3),
		d.SetDisplay(false),
	} {
		if err != nil {
			t.Fatal(err)
		}
	}
	m.Events = nil
	if err := d.Refresh(); err != nil {
		t.Fatal(err)
	}
	c := st7565Commands(m)
	want := []byte{0xE2, 0xA2, 0xA0, 0xC8, 0x43, 0xA7, 0xA4, 0xF8, 0x03, 0x25, 0x81, 10, 0x2F}
	if !bytes.Equal(c[:len(want)], want) || c[len(c)-1] != 0xAE {
		t.Errorf("refresh: % X", c)
	}
}

func TestST7565Drawing(t *testing.T) {
	_, d := newST7565(t)
	d.Fill(true)
	if !d.GetPixel(0, 0) || !d.GetPixel(127, 63) {
		t.Error("fill")
	}
	d.Fill(false)
	d.DrawLine(0, 0, 9, 9, true)
	d.DrawRect(10, 20, 3, 3, true, true)
	if !d.GetPixel(5, 5) || d.GetPixel(5, 6) || !d.GetPixel(12, 22) || d.GetPixel(13, 22) {
		t.Error("line / rectangle")
	}
	d.Fill(false)
	if err := d.Blit(4, 8, []byte{0xFF, 0x01}, 1); err != nil || !d.GetPixel(4, 15) || !d.GetPixel(5, 8) || d.GetPixel(5, 9) {
		t.Errorf("blit: %v", err)
	}
}

func TestST7567ALines(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7567SpiFull(m, display.DefaultST7567Config())
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	st7565Sent(t, m, "n-line", d.SetNLine(13), 0x85, 12)
	st7565Sent(t, m, "high power", d.SetHighPower(true), 0xFF, 0x6B, 0xFE)
	st7565Sent(t, m, "normal power", d.SetHighPower(false), 0xFF, 0x64, 0xFE)
	st7565Sent(t, m, "frame inversion", d.SetNLine(0), 0x84)
	if !errors.Is(d.SetNLine(33), display.ErrST7565Argument) || !errors.Is(d.SetBooster(6), display.ErrST7565Argument) {
		t.Error("range")
	}
}
