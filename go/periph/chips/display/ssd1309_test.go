package display

import (
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

var ssd1309Setup = []byte{0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6}

func ssd1309NewFull(t *testing.T) (*ssd1306Mock, *SSD1309Full) {
	m := &ssd1306Mock{}
	chip, err := NewSSD1309Full(m, 0, 0, true)
	if err != nil {
		t.Fatalf("NewSSD1309Full: %v", err)
	}
	return m, chip
}

// ssd1309Cmd runs call and checks the single command stream it writes.
func ssd1309Cmd(t *testing.T, m *ssd1306Mock, label string, call func() error, want ...byte) {
	t.Helper()
	before := len(m.writes)
	if err := call(); err != nil {
		t.Fatalf("%s: %v", label, err)
	}
	if len(m.writes) != before+1 {
		t.Fatalf("%s: %d writes, want 1", label, len(m.writes)-before)
	}
	eq(t, label, m.last(), append([]byte{0x00}, want...)...)
}

func TestSSD1309Init(t *testing.T) {
	m := &ssd1306Mock{}
	lcd, err := NewSSD1309Minimal(m, 0, 0, true)
	if err != nil {
		t.Fatal(err)
	}
	if lcd.Width() != 128 || lcd.Height() != 64 {
		t.Errorf("geometry %dx%d", lcd.Width(), lcd.Height())
	}
	eq(t, "setup stream without charge pump", m.writes[0], ssd1309Setup...)
	if len(m.writes) != 1+8*6+1 {
		t.Errorf("init writes = %d", len(m.writes))
	}
	eq(t, "display on last", m.last(), 0x00, 0xAF)
	if _, err := NewSSD1309Minimal(&ssd1306Mock{}, 0, 0, false); err != ErrSSD1306Argument {
		t.Error("externalVCC false must be rejected")
	}
	if _, err := NewSSD1309Full(&ssd1306Mock{}, 0, 0, false); err != ErrSSD1306Argument {
		t.Error("externalVCC false must be rejected (full)")
	}
}

func TestSSD1309Overrides(t *testing.T) {
	m, f := ssd1309NewFull(t)
	ssd1309Cmd(t, m, "contrast inherited", func() error { return f.SetContrast(0) }, 0x81, 0x00)
	ssd1309Cmd(t, m, "precharge inherited", func() error { return f.SetPrecharge(2, 5) }, 0xD9, 0x52)
	ssd1309Cmd(t, m, "vcomh masked", func() error { return f.SetVcomh(0xFF) }, 0xDB, 0x3C)
	ssd1309Cmd(t, m, "vcomh reset", func() error { return f.SetVcomh(0x34) }, 0xDB, 0x34)
	n := len(m.writes)
	if err := f.SetChargePump(false); err != nil || len(m.writes) != n {
		t.Error("SetChargePump(false) must be a no-op")
	}
	if f.SetChargePump(true) != ErrSSD1309NoChargePump || len(m.writes) != n {
		t.Error("SetChargePump(true) must fail without sending")
	}
	ssd1309Cmd(t, m, "scroll h right", func() error { return f.SetScrollHorizontal(true, 0, 7, 7, 0, 127) }, 0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F)
	ssd1309Cmd(t, m, "scroll h left window", func() error { return f.SetScrollHorizontal(false, 1, 3, 4, 8, 120) }, 0x27, 0x00, 1, 4, 3, 0x00, 8, 120)
	ssd1309Cmd(t, m, "scroll diagonal", func() error { return f.SetScrollVertical(true, 0, 7, 6, 5, 1, 0, 127) }, 0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F)
	ssd1309Cmd(t, m, "scroll diagonal left window", func() error { return f.SetScrollVertical(false, 2, 4, 0, 1, 0, 4, 100) }, 0x2A, 0x00, 2, 0, 4, 1, 4, 100)
}

func TestSSD1309NewCommands(t *testing.T) {
	m, f := ssd1309NewFull(t)
	ssd1309Cmd(t, m, "content scroll left", func() error { return f.ScrollContent(false, 2, 5, 8, 120) }, 0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120)
	ssd1309Cmd(t, m, "content scroll right", func() error { return f.ScrollContent(true, 0, 7, 0, 127) }, 0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127)
	ssd1309Cmd(t, m, "gpio high", func() error { return f.SetGPIO(3) }, 0xDC, 0x03)
	ssd1309Cmd(t, m, "gpio hiz", func() error { return f.SetGPIO(0) }, 0xDC, 0x00)
	ssd1309Cmd(t, m, "lock", func() error { return f.SetCommandLock(true) }, 0xFD, 0x16)
	ssd1309Cmd(t, m, "unlock", func() error { return f.SetCommandLock(false) }, 0xFD, 0x12)
	ssd1309Cmd(t, m, "display on", func() error { return f.SetDisplay(true) }, 0xAF)
	f.SetPixel(3, 10, true)
	if !f.GetPixel(3, 10) {
		t.Error("framebuffer pixel")
	}
}

func TestSSD1309SPI(t *testing.T) {
	dc := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	lcd, err := NewSSD1309SpiMinimal(dc, 0, 0, true)
	if err != nil {
		t.Fatal(err)
	}
	if dc.Events[0].Kind != "reset" {
		t.Error("reset must come first")
	}
	var cmds []byte
	for _, e := range dc.Events {
		if e.Kind == "command" {
			cmds = append(cmds, e.Cmd)
		}
	}
	eq(t, "setup stream", cmds[:22], ssd1309Setup[1:]...)
	if cmds[len(cmds)-1] != 0xAF {
		t.Errorf("last cmd %#x", cmds[len(cmds)-1])
	}
	lcd.SetPixel(5, 0, true)
	if err := lcd.Show(); err != nil {
		t.Error(err)
	}
	if _, err := NewSSD1309SpiFull(connection.NewDisplayConnectionMock(connection.WireModeSimplex), 0, 0, false); err != ErrSSD1306Argument {
		t.Error("SPI externalVCC false must be rejected")
	}
	dc2 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	f, err := NewSSD1309SpiFull(dc2, 0, 0, true)
	if err != nil {
		t.Fatal(err)
	}
	m := len(dc2.Events)
	f.SetGPIO(2)
	if e := dc2.Events[m:]; len(e) != 2 || e[0].Cmd != 0xDC || e[1].Cmd != 0x02 {
		t.Error("SPI gpio should be two commands")
	}
}
