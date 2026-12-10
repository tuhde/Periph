package display

import (
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ssd1312SetupBytes is the expected command stream without the 0x00 control byte.
func ssd1312SetupBytes(external, iref bool) []byte {
	pump := byte(0x12)
	if external {
		pump = 0x10
	}
	b := []byte{0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, pump, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20}
	if iref {
		b = append(b, 0xAD, 0x50)
	}
	return append(b, 0xA4, 0xA6)
}

func ssd1312NewFull(t *testing.T) (*ssd1306Mock, *SSD1312Full) {
	m := &ssd1306Mock{}
	chip, err := NewSSD1312Full(m, 0, 0, false, false)
	if err != nil {
		t.Fatalf("NewSSD1312Full: %v", err)
	}
	return m, chip
}

// ssd1312Cmd runs call and checks the single command stream it writes.
func ssd1312Cmd(t *testing.T, m *ssd1306Mock, label string, call func() error, want ...byte) {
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

func TestSSD1312Init(t *testing.T) {
	m := &ssd1306Mock{}
	lcd, err := NewSSD1312Minimal(m, 0, 0, false, false)
	if err != nil {
		t.Fatal(err)
	}
	if lcd.Width() != 128 || lcd.Height() != 64 {
		t.Errorf("geometry %dx%d", lcd.Width(), lcd.Height())
	}
	eq(t, "setup stream pump 0x12", m.writes[0], append([]byte{0x00}, ssd1312SetupBytes(false, false)...)...)
	if len(m.writes) != 1+8*6+1 {
		t.Errorf("init writes = %d", len(m.writes))
	}
	eq(t, "display on last", m.last(), 0x00, 0xAF)
	m2 := &ssd1306Mock{}
	NewSSD1312Minimal(m2, 0, 0, false, true)
	eq(t, "iref setup stream", m2.writes[0], append([]byte{0x00}, ssd1312SetupBytes(false, true)...)...)
	m3 := &ssd1306Mock{}
	NewSSD1312Minimal(m3, 0, 0, true, false)
	eq(t, "external vcc setup stream", m3.writes[0], append([]byte{0x00}, ssd1312SetupBytes(true, false)...)...)
}

func TestSSD1312Overrides(t *testing.T) {
	m, f := ssd1312NewFull(t)
	ssd1312Cmd(t, m, "contrast", func() error { return f.SetContrast(0x55) }, 0x81, 0x55)
	ssd1312Cmd(t, m, "contrast zero raised to 1", func() error { return f.SetContrast(0) }, 0x81, 0x01)
	ssd1312Cmd(t, m, "precharge dclk units", func() error { return f.SetPrecharge(4, 10) }, 0xD9, 0x52)
	ssd1312Cmd(t, m, "precharge odd rounds up", func() error { return f.SetPrecharge(3, 5) }, 0xD9, 0x32)
	ssd1312Cmd(t, m, "vcomh masked", func() error { return f.SetVcomh(0xFF) }, 0xDB, 0x30)
	ssd1312Cmd(t, m, "pump 7.5", func() error { return f.SetChargePump(true, SSD1312Pump7V5) }, 0x8D, 0x12)
	ssd1312Cmd(t, m, "pump 8.0", func() error { return f.SetChargePump(true, SSD1312Pump8V0) }, 0x8D, 0x52)
	ssd1312Cmd(t, m, "pump 9.0", func() error { return f.SetChargePump(true, SSD1312Pump9V0) }, 0x8D, 0x72)
	ssd1312Cmd(t, m, "pump 10.0", func() error { return f.SetChargePump(true, SSD1312Pump10V0) }, 0x8D, 0x92)
	ssd1312Cmd(t, m, "pump off", func() error { return f.SetChargePump(false, SSD1312Pump10V0) }, 0x8D, 0x10)
	ssd1312Cmd(t, m, "seg default", func() error { return f.SetComConfig(true, false) }, 0xDA, 0x10)
	ssd1312Cmd(t, m, "seg sequential", func() error { return f.SetComConfig(false, false) }, 0xDA, 0x00)
	ssd1312Cmd(t, m, "seg swap", func() error { return f.SetComConfig(true, true) }, 0xDA, 0x30)
}

func TestSSD1312AddressingAndScroll(t *testing.T) {
	m, f := ssd1312NewFull(t)
	ssd1312Cmd(t, m, "vertical", func() error { return f.SetAddressingMode(SSD1312AddrVertical) }, 0x20, 0x01)
	n := len(m.writes)
	if err := f.Show(); err != nil {
		t.Fatal(err)
	}
	eq(t, "vertical ranges", m.writes[n], 0x00, 0x21, 0, 127, 0x22, 0, 7)
	ssd1312Cmd(t, m, "seg page", func() error { return f.SetAddressingMode(SSD1312AddrSegPage) }, 0x20, 0x09)
	n = len(m.writes)
	if f.Show() != ErrSSD1312Unsupported || f.ShowPage(0) != ErrSSD1312Unsupported || len(m.writes) != n {
		t.Error("Show / ShowPage must be refused in SEG-Page mode without traffic")
	}
	ssd1312Cmd(t, m, "page", func() error { return f.SetAddressingMode(SSD1312AddrPage) }, 0x20, 0x02)
	n = len(m.writes)
	if err := f.Show(); err != nil || len(m.writes)-n != 48 {
		t.Errorf("page show: %v, %d writes", err, len(m.writes)-n)
	}
	if f.SetAddressingMode(7) != ErrSSD1306Argument {
		t.Error("unknown mode must be rejected")
	}
	n = len(m.writes)
	if f.SetScrollHorizontal(true, 0, 7, 0) != ErrSSD1312Unsupported || f.SetScrollVertical(true, 0, 7, 0, 1) != ErrSSD1312Unsupported ||
		f.SetScrollArea(0, 8) != ErrSSD1312Unsupported || f.ScrollStart() != ErrSSD1312Unsupported || f.ScrollStop() != ErrSSD1312Unsupported {
		t.Error("scroll methods must return ErrSSD1312Unsupported")
	}
	if len(m.writes) != n {
		t.Error("unsupported methods must not send anything")
	}
}

func TestSSD1312NewCommands(t *testing.T) {
	m, f := ssd1312NewFull(t)
	ssd1312Cmd(t, m, "iref internal", func() error { return f.SetInternalIref(true) }, 0xAD, 0x50)
	ssd1312Cmd(t, m, "iref external", func() error { return f.SetInternalIref(false) }, 0xAD, 0x40)
	ssd1312Cmd(t, m, "lock", func() error { return f.SetCommandLock(true) }, 0xFD, 0x16)
	ssd1312Cmd(t, m, "unlock", func() error { return f.SetCommandLock(false) }, 0xFD, 0x12)
	ssd1312Cmd(t, m, "display on", func() error { return f.SetDisplay(true) }, 0xAF)
	f.SetPixel(3, 10, true)
	if !f.GetPixel(3, 10) {
		t.Error("framebuffer pixel")
	}
}

func TestSSD1312SPI(t *testing.T) {
	dc := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	lcd, err := NewSSD1312SpiMinimal(dc, 0, 0, false, true)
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
	want := ssd1312SetupBytes(false, true)
	eq(t, "setup stream", cmds[:len(want)], want...)
	if cmds[len(cmds)-1] != 0xAF {
		t.Errorf("last cmd %#x", cmds[len(cmds)-1])
	}
	lcd.SetPixel(5, 0, true)
	if err := lcd.Show(); err != nil {
		t.Error(err)
	}
	dc2 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	f, err := NewSSD1312SpiFull(dc2, 0, 0, false, false)
	if err != nil {
		t.Fatal(err)
	}
	m := len(dc2.Events)
	f.SetCommandLock(true)
	if e := dc2.Events[m:]; len(e) != 2 || e[0].Cmd != 0xFD || e[1].Cmd != 0x16 {
		t.Error("SPI command lock should be two commands")
	}
}
