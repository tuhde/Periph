package display

import (
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ssd1315SetupBytes is the expected command stream without the 0x00 control byte.
func ssd1315SetupBytes(external bool, iref int) []byte {
	pump := byte(0x14)
	if external {
		pump = 0x10
	}
	b := []byte{0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, pump, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20}
	switch iref {
	case SSD1315Iref19uA:
		b = append(b, 0xAD, 0x10)
	case SSD1315Iref30uA:
		b = append(b, 0xAD, 0x30)
	}
	return append(b, 0xA4, 0xA6)
}

func ssd1315NewFull(t *testing.T) (*ssd1306Mock, *SSD1315Full) {
	m := &ssd1306Mock{}
	chip, err := NewSSD1315Full(m, 0, 0, false, SSD1315IrefExternal)
	if err != nil {
		t.Fatalf("NewSSD1315Full: %v", err)
	}
	return m, chip
}

// ssd1315Cmd runs call and checks the single command stream it writes.
func ssd1315Cmd(t *testing.T, m *ssd1306Mock, label string, call func() error, want ...byte) {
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

func TestSSD1315Init(t *testing.T) {
	m := &ssd1306Mock{}
	lcd, err := NewSSD1315Minimal(m, 0, 0, false, SSD1315IrefExternal)
	if err != nil {
		t.Fatal(err)
	}
	if lcd.Width() != 128 || lcd.Height() != 64 {
		t.Errorf("geometry %dx%d", lcd.Width(), lcd.Height())
	}
	eq(t, "setup stream", m.writes[0], append([]byte{0x00}, ssd1315SetupBytes(false, SSD1315IrefExternal)...)...)
	if len(m.writes) != 1+8*6+1 {
		t.Errorf("init writes = %d", len(m.writes))
	}
	eq(t, "display on last", m.last(), 0x00, 0xAF)
	for _, iref := range []int{SSD1315Iref19uA, SSD1315Iref30uA} {
		m2 := &ssd1306Mock{}
		if _, err := NewSSD1315Minimal(m2, 0, 0, false, iref); err != nil {
			t.Fatal(err)
		}
		eq(t, "iref setup stream", m2.writes[0], append([]byte{0x00}, ssd1315SetupBytes(false, iref)...)...)
	}
	m3 := &ssd1306Mock{}
	if _, err := NewSSD1315Minimal(m3, 0, 0, true, SSD1315IrefExternal); err != nil {
		t.Fatal(err)
	}
	eq(t, "external vcc setup stream", m3.writes[0], append([]byte{0x00}, ssd1315SetupBytes(true, SSD1315IrefExternal)...)...)
	if _, err := NewSSD1315Minimal(&ssd1306Mock{}, 0, 0, false, 2); err != ErrSSD1306Argument {
		t.Error("internalIref 2 must be rejected")
	}
	if _, err := NewSSD1315Minimal(&ssd1306Mock{}, 129, 64, false, SSD1315IrefExternal); err != ErrSSD1306Argument {
		t.Error("width 129 must be rejected")
	}
}

func TestSSD1315Overrides(t *testing.T) {
	m, f := ssd1315NewFull(t)
	ssd1315Cmd(t, m, "contrast", func() error { return f.SetContrast(0x55) }, 0x81, 0x55)
	ssd1315Cmd(t, m, "contrast zero raised to 1", func() error { return f.SetContrast(0) }, 0x81, 0x01)
	ssd1315Cmd(t, m, "precharge dclk units", func() error { return f.SetPrecharge(4, 10) }, 0xD9, 0x52)
	ssd1315Cmd(t, m, "precharge odd rounds up", func() error { return f.SetPrecharge(3, 5) }, 0xD9, 0x32)
	ssd1315Cmd(t, m, "precharge max", func() error { return f.SetPrecharge(30, 30) }, 0xD9, 0xFF)
	ssd1315Cmd(t, m, "vcomh masked", func() error { return f.SetVcomh(0xFF) }, 0xDB, 0x30)
	ssd1315Cmd(t, m, "pump 7.5", func() error { return f.SetChargePump(true, SSD1315Pump7V5) }, 0x8D, 0x14)
	ssd1315Cmd(t, m, "pump 8.5", func() error { return f.SetChargePump(true, SSD1315Pump8V5) }, 0x8D, 0x94)
	ssd1315Cmd(t, m, "pump 9.0", func() error { return f.SetChargePump(true, SSD1315Pump9V0) }, 0x8D, 0x95)
	ssd1315Cmd(t, m, "pump off", func() error { return f.SetChargePump(false, SSD1315Pump9V0) }, 0x8D, 0x10)
	if f.SetChargePump(true, 7) != ErrSSD1306Argument {
		t.Error("bad pump voltage must be rejected")
	}
	ssd1315Cmd(t, m, "scroll h right", func() error { return f.SetScrollHorizontal(true, 0, 7, 7, 0, 127) }, 0x26, 0x00, 0, 7, 7, 0x00, 0x7F)
	ssd1315Cmd(t, m, "scroll h left window", func() error { return f.SetScrollHorizontal(false, 1, 3, 4, 8, 120) }, 0x27, 0x00, 1, 4, 3, 8, 120)
	ssd1315Cmd(t, m, "scroll diagonal", func() error { return f.SetScrollVertical(true, 0, 7, 6, 5, 1, 0, 127) }, 0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F)
	ssd1315Cmd(t, m, "scroll diagonal left window", func() error { return f.SetScrollVertical(false, 2, 4, 0, 1, 0, 4, 100) }, 0x2A, 0x00, 2, 0, 4, 1, 4, 100)
}

func TestSSD1315NewCommands(t *testing.T) {
	m, f := ssd1315NewFull(t)
	ssd1315Cmd(t, m, "iref 19", func() error { return f.SetInternalIref(true, 19) }, 0xAD, 0x10)
	ssd1315Cmd(t, m, "iref 30", func() error { return f.SetInternalIref(true, 30) }, 0xAD, 0x30)
	ssd1315Cmd(t, m, "iref external", func() error { return f.SetInternalIref(false, 19) }, 0xAD, 0x00)
	ssd1315Cmd(t, m, "content scroll left", func() error { return f.ScrollContent(false, 2, 5, 8, 120) }, 0x2D, 0x00, 2, 0x01, 5, 8, 120)
	ssd1315Cmd(t, m, "content scroll right", func() error { return f.ScrollContent(true, 0, 7, 0, 127) }, 0x2C, 0x00, 0, 0x01, 7, 0, 127)
	ssd1315Cmd(t, m, "fade", func() error { return f.SetFade(SSD1315FadeFade, 3) }, 0x23, 0x23)
	ssd1315Cmd(t, m, "blink", func() error { return f.SetFade(SSD1315FadeBlink, 15) }, 0x23, 0x3F)
	ssd1315Cmd(t, m, "fade off", func() error { return f.SetFade(SSD1315FadeOff, 0) }, 0x23, 0x00)
	ssd1315Cmd(t, m, "zoom on", func() error { return f.SetZoom(true) }, 0xD6, 0x01)
	ssd1315Cmd(t, m, "zoom off", func() error { return f.SetZoom(false) }, 0xD6, 0x00)
	ssd1315Cmd(t, m, "com sequential", func() error { return f.SetComConfig(false, false) }, 0xDA, 0x02)
	if f.SetZoom(true) != ErrSSD1315ZoomNeedsAlternativeCom {
		t.Error("zoom must be refused with the sequential COM configuration")
	}
	ssd1315Cmd(t, m, "com alternative", func() error { return f.SetComConfig(true, false) }, 0xDA, 0x12)
	ssd1315Cmd(t, m, "zoom after alternative", func() error { return f.SetZoom(true) }, 0xD6, 0x01)
	m32 := &ssd1306Mock{}
	f32, err := NewSSD1315Full(m32, 128, 32, false, SSD1315IrefExternal)
	if err != nil {
		t.Fatal(err)
	}
	if f32.SetZoom(true) != ErrSSD1315ZoomNeedsAlternativeCom {
		t.Error("32-row panel zoom must be refused")
	}
}

func TestSSD1315Inherited(t *testing.T) {
	m, f := ssd1315NewFull(t)
	ssd1315Cmd(t, m, "display on", func() error { return f.SetDisplay(true) }, 0xAF)
	ssd1315Cmd(t, m, "invert", func() error { return f.SetInvert(true) }, 0xA7)
	ssd1315Cmd(t, m, "raw", func() error { return f.SendCommand(0xE3, 0xE3) }, 0xE3, 0xE3)
	f.SetPixel(3, 10, true)
	if !f.GetPixel(3, 10) || f.GetPixel(4, 10) {
		t.Error("framebuffer pixel")
	}
	n := len(m.writes)
	if err := f.Show(); err != nil {
		t.Fatal(err)
	}
	if len(m.writes)-n != 48 {
		t.Errorf("show writes %d", len(m.writes)-n)
	}
	f.ScrollStart()
	if f.Show() != ErrSSD1306ScrollActive {
		t.Error("show must be refused while scrolling")
	}
}

func TestSSD1315SPI(t *testing.T) {
	dc := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	lcd, err := NewSSD1315SpiMinimal(dc, 0, 0, false, SSD1315Iref30uA)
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
	want := ssd1315SetupBytes(false, SSD1315Iref30uA)
	eq(t, "setup stream", cmds[:len(want)], want...)
	if cmds[len(cmds)-1] != 0xAF {
		t.Errorf("last cmd %#x", cmds[len(cmds)-1])
	}
	lcd.SetPixel(5, 0, true)
	if err := lcd.Show(); err != nil {
		t.Error(err)
	}
	dc2 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	f, err := NewSSD1315SpiFull(dc2, 0, 0, false, SSD1315IrefExternal)
	if err != nil {
		t.Fatal(err)
	}
	m := len(dc2.Events)
	f.SetZoom(true)
	if e := dc2.Events[m:]; len(e) != 2 || e[0].Cmd != 0xD6 || e[1].Cmd != 0x01 {
		t.Error("SPI zoom should be two commands")
	}
}
