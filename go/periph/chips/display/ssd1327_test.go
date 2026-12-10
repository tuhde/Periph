package display

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// ssd1327Mock is an in-memory fake connection.Connection: every write is logged.
type ssd1327Mock struct {
	writes [][]byte
}

func (m *ssd1327Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *ssd1327Mock) Read(n int) ([]byte, error)                { return make([]byte, n), nil }
func (m *ssd1327Mock) WriteRead(d []byte, n int) ([]byte, error) { return m.Read(n) }
func (m *ssd1327Mock) Close() error                              { return nil }
func (m *ssd1327Mock) Enable()                                   {}
func (m *ssd1327Mock) Disable()                                  {}
func (m *ssd1327Mock) IsEnabled() bool                           { return true }
func (m *ssd1327Mock) IntPin() connection.InputPin               { return nil }
func (m *ssd1327Mock) EnPin() connection.OutputPin               { return nil }
func (m *ssd1327Mock) last() []byte                              { return m.writes[len(m.writes)-1] }

var ssd1327Setup = []byte{0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00, 0xAB, 0x01,
	0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4}
var ssd1327Window = []byte{0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F}

func ssd1327Payload(ws [][]byte) []byte {
	var out []byte
	for _, w := range ws {
		out = append(out, w[1:]...)
	}
	return out
}

func ssd1327NewFull(t *testing.T) (*ssd1327Mock, *SSD1327Full) {
	m := &ssd1327Mock{}
	chip, err := NewSSD1327Full(m, 0, 0, 0)
	if err != nil {
		t.Fatalf("NewSSD1327Full: %v", err)
	}
	return m, chip
}

func TestSSD1327Init(t *testing.T) {
	m := &ssd1327Mock{}
	lcd, err := NewSSD1327Minimal(m, 0, 0, 0)
	if err != nil {
		t.Fatal(err)
	}
	if lcd.Width() != 128 || lcd.Height() != 128 {
		t.Errorf("geometry %dx%d", lcd.Width(), lcd.Height())
	}
	eq(t, "setup stream", m.writes[0], ssd1327Setup...)
	eq(t, "clear window", m.writes[1], ssd1327Window...)
	data := m.writes[2 : len(m.writes)-1]
	for _, w := range data {
		if w[0] != 0x40 || len(bytes.Trim(w[1:], "\x00")) != 0 {
			t.Fatalf("clear chunk % X", w[:4])
		}
	}
	if n := len(ssd1327Payload(data)); n != 8192 {
		t.Errorf("clear bytes %d", n)
	}
	eq(t, "display on last", m.last(), 0x00, 0xAF)
}

func TestSSD1327Options(t *testing.T) {
	m := &ssd1327Mock{}
	if _, err := NewSSD1327Minimal(m, 128, 96, 0x51); err != nil {
		t.Fatal(err)
	}
	eq(t, "multiplex", m.writes[0][4:6], 0xA8, 0x5F)
	eq(t, "remap", m.writes[0][10:12], 0xA0, 0x51)
	if n := len(ssd1327Payload(m.writes[2 : len(m.writes)-1])); n != 6144 {
		t.Errorf("clear bytes %d", n)
	}
	for _, wh := range [][2]int{{127, 128}, {130, 128}, {128, 8}, {128, 129}, {-2, 128}} {
		if _, err := NewSSD1327Minimal(&ssd1327Mock{}, wh[0], wh[1], 0); err != ErrSSD1327Argument {
			t.Errorf("%dx%d: err = %v", wh[0], wh[1], err)
		}
	}
}

func TestSSD1327PixelsAndShow(t *testing.T) {
	m, c := ssd1327NewFull(t)
	n0 := len(m.writes)
	c.SetPixel(0, 0, 5)
	c.SetPixel(1, 0, 9)
	c.SetPixel(127, 127, 15)
	c.SetPixel(128, 0, 15)
	c.SetPixel(-1, 5, 15)
	if len(m.writes) != n0 {
		t.Fatal("SetPixel must not touch the bus")
	}
	if err := c.Show(); err != nil {
		t.Fatal(err)
	}
	eq(t, "show window", m.writes[n0], ssd1327Window...)
	p := ssd1327Payload(m.writes[n0+1:])
	if len(p) != 8192 || p[0] != 0x95 || p[8191] != 0xF0 {
		t.Errorf("payload len %d first %#x last %#x", len(p), p[0], p[len(p)-1])
	}
	c.SetPixel(1, 0, 3)
	if c.fb[0] != 0x35 {
		t.Errorf("neighbour nibble lost: %#x", c.fb[0])
	}
	c.Clear(15)
	if c.GetPixel(127, 127) != 15 || c.fb[0] != 0xFF {
		t.Error("Clear(15)")
	}
	c.Clear(0)
	if c.fb[100] != 0 {
		t.Error("Clear(0)")
	}
}

func TestSSD1327Drawing(t *testing.T) {
	_, c := ssd1327NewFull(t)
	c.SetPixel(10, 4, 7)
	if c.GetPixel(10, 4) != 7 || c.GetPixel(11, 4) != 0 || c.GetPixel(-1, 0) != 0 {
		t.Error("GetPixel")
	}
	c.Fill(15)
	if c.GetPixel(127, 127) != 15 {
		t.Error("Fill")
	}
	c.Clear(0)
	c.DrawLine(0, 0, 3, 3, 9)
	for i := 0; i < 4; i++ {
		if c.GetPixel(i, i) != 9 {
			t.Errorf("diagonal %d", i)
		}
	}
	c.Clear(0)
	c.DrawRect(2, 2, 4, 3, 8, false)
	if c.GetPixel(2, 2) != 8 || c.GetPixel(5, 4) != 8 || c.GetPixel(3, 3) != 0 {
		t.Error("outline")
	}
	c.DrawRect(10, 10, 3, 3, 6, true)
	if c.GetPixel(11, 11) != 6 {
		t.Error("fill")
	}
	c.Clear(0)
	if err := c.Blit(0, 0, []byte{0b10100000}, 3, 1, 12); err != nil {
		t.Fatal(err)
	}
	if c.GetPixel(0, 0) != 12 || c.GetPixel(1, 0) != 0 || c.GetPixel(2, 0) != 12 {
		t.Error("Blit")
	}
	if err := c.BlitGray(4, 0, []byte{0x21, 0x03}, 3, 1); err != nil {
		t.Fatal(err)
	}
	if c.GetPixel(4, 0) != 1 || c.GetPixel(5, 0) != 2 || c.GetPixel(6, 0) != 3 {
		t.Error("BlitGray")
	}
	if c.Blit(0, 0, nil, 8, 1, 1) != ErrSSD1327Argument || c.BlitGray(0, 0, nil, 2, 1) != ErrSSD1327Argument {
		t.Error("short bitmap must fail")
	}
}

func TestSSD1327ShowRegion(t *testing.T) {
	m, c := ssd1327NewFull(t)
	c.Clear(0)
	c.SetPixel(5, 2, 15)
	n0 := len(m.writes)
	if err := c.ShowRegion(5, 2, 2, 1); err != nil {
		t.Fatal(err)
	}
	eq(t, "window", m.writes[n0], 0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02)
	eq(t, "data", m.writes[n0+1], 0x40, 0xF0, 0x00)
}

func TestSSD1327Commands(t *testing.T) {
	m, c := ssd1327NewFull(t)
	steps := []struct {
		name string
		do   func() error
		want []byte
	}{
		{"contrast", func() error { return c.SetContrast(0x40) }, []byte{0x00, 0x81, 0x40}},
		{"display off", func() error { return c.SetDisplay(false) }, []byte{0x00, 0xAE}},
		{"display on", func() error { return c.SetDisplay(true) }, []byte{0x00, 0xAF}},
		{"invert on", func() error { return c.SetInvert(true) }, []byte{0x00, 0xA7}},
		{"invert off", func() error { return c.SetInvert(false) }, []byte{0x00, 0xA4}},
		{"all on 1", func() error { return c.SetAllOn(1) }, []byte{0x00, 0xA5}},
		{"all on 2", func() error { return c.SetAllOn(2) }, []byte{0x00, 0xA6}},
		{"all on 0", func() error { return c.SetAllOn(0) }, []byte{0x00, 0xA4}},
		{"flip h", func() error { return c.SetFlip(true, false) }, []byte{0x00, 0xA0, 0x03}},
		{"flip v", func() error { return c.SetFlip(false, true) }, []byte{0x00, 0xA0, 0x10}},
		{"flip hv", func() error { return c.SetFlip(true, true) }, []byte{0x00, 0xA0, 0x13}},
		{"remap", func() error { return c.SetRemap(0x51) }, []byte{0x00, 0xA0, 0x51}},
		{"flip keeps other bits", func() error { return c.SetFlip(false, false) }, []byte{0x00, 0xA0, 0x40}},
		{"start line", func() error { return c.SetStartLine(20) }, []byte{0x00, 0xA1, 20}},
		{"offset", func() error { return c.SetDisplayOffset(16) }, []byte{0x00, 0xA2, 16}},
		{"multiplex", func() error { return c.SetMultiplex(96) }, []byte{0x00, 0xA8, 95}},
		{"clock", func() error { return c.SetClock(2, 9) }, []byte{0x00, 0xB3, 0x91}},
		{"phase", func() error { return c.SetPhaseLength(3, 5) }, []byte{0x00, 0xB1, 0x53}},
		{"second precharge", func() error { return c.SetSecondPrecharge(true, 6) }, []byte{0x00, 0xB6, 6}},
		{"external vsl", func() error { return c.SetExternalVSL(true) }, []byte{0x00, 0xD5, 0x63}},
		{"precharge voltage", func() error { return c.SetPrechargeVoltage(7) }, []byte{0x00, 0xBC, 7}},
		{"vcomh", func() error { return c.SetVcomh(4) }, []byte{0x00, 0xBE, 4}},
		{"gray table", func() error { return c.SetGrayTable([]byte{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}) },
			[]byte{0x00, 0xB8, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}},
		{"gray linear", func() error { return c.SetGrayTable(nil) }, []byte{0x00, 0xB9}},
		{"vdd external", func() error { return c.SetVddRegulator(false) }, []byte{0x00, 0xAB, 0x00}},
		{"vdd internal", func() error { return c.SetVddRegulator(true) }, []byte{0x00, 0xAB, 0x01}},
		{"gpio", func() error { return c.SetGPIO(3) }, []byte{0x00, 0xB5, 3}},
		{"lock", func() error { return c.SetCommandLock(true) }, []byte{0x00, 0xFD, 0x16}},
		{"unlock", func() error { return c.SetCommandLock(false) }, []byte{0x00, 0xFD, 0x12}},
		{"scroll right", func() error { return c.SetScrollHorizontal(true, 0, 127, 2, 0, 63) }, []byte{0x00, 0x26, 0, 0, 2, 127, 0, 63, 0}},
		{"scroll left", func() error { return c.SetScrollHorizontal(false, 8, 40, 4, 2, 30) }, []byte{0x00, 0x27, 0, 8, 4, 40, 2, 30, 0}},
		{"scroll start", c.ScrollStart, []byte{0x00, 0x2F}},
		{"raw", func() error { return c.SendCommand(0x84, 0x85) }, []byte{0x00, 0x84, 0x85}},
	}
	for _, s := range steps {
		if err := s.do(); err != nil {
			t.Fatalf("%s: %v", s.name, err)
		}
		eq(t, s.name, m.last(), s.want...)
	}
	// second pre-charge writes 0xD5 first
	for i, w := range m.writes {
		if len(w) == 3 && w[1] == 0xB6 {
			eq(t, "second precharge function B", m.writes[i-1], 0x00, 0xD5, 0x62)
		}
	}
}

func TestSSD1327Validation(t *testing.T) {
	_, c := ssd1327NewFull(t)
	bad := []error{
		c.SetAllOn(3), c.SetMultiplex(8), c.SetClock(17, 0), c.SetPhaseLength(0, 1), c.SetSecondPrecharge(true, 16),
		c.SetPrechargeVoltage(9), c.SetVcomh(8), c.SetGPIO(4), c.SetScrollHorizontal(true, 0, 1, 8, 0, 63),
		c.SetGrayTable([]byte{1, 2, 3}), c.SetGrayTable(bytes.Repeat([]byte{1}, 15)),
		c.SetGrayTable([]byte{50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64}),
	}
	for i, err := range bad {
		if err != ErrSSD1327Argument {
			t.Errorf("case %d: err = %v", i, err)
		}
	}
}

func TestSSD1327ScrollStopAndSleep(t *testing.T) {
	m, c := ssd1327NewFull(t)
	n0 := len(m.writes)
	if err := c.ScrollStop(); err != nil {
		t.Fatal(err)
	}
	eq(t, "scroll stop", m.writes[n0], 0x00, 0x2E)
	eq(t, "scroll stop window", m.writes[n0+1], ssd1327Window...)
	if n := len(ssd1327Payload(m.writes[n0+2:])); n != 8192 {
		t.Errorf("rewrite bytes %d", n)
	}
	c.Sleep(true)
	eq(t, "deep sleep off", m.writes[len(m.writes)-2], 0x00, 0xAE)
	eq(t, "deep sleep regulator", m.last(), 0x00, 0xAB, 0x00)
	c.Wake()
	eq(t, "wake regulator", m.writes[len(m.writes)-2], 0x00, 0xAB, 0x01)
	eq(t, "wake on", m.last(), 0x00, 0xAF)
	c.Sleep(false)
	eq(t, "light sleep", m.last(), 0x00, 0xAE)
	c.Wake()
	eq(t, "light wake", m.last(), 0x00, 0xAF)
	eq(t, "light wake has no regulator", m.writes[len(m.writes)-2], 0x00, 0xAE)
}

func TestSSD1327Spi(t *testing.T) {
	dc := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	lcd, err := NewSSD1327SpiMinimal(dc, 0, 0, 0)
	if err != nil {
		t.Fatal(err)
	}
	if dc.Events[0].Kind != "reset" {
		t.Error("reset first")
	}
	var cmds []byte
	datas := 0
	for _, e := range dc.Events {
		switch e.Kind {
		case "command":
			if len(e.Data) != 0 {
				t.Error("parameters must be sent as commands")
			}
			cmds = append(cmds, e.Cmd)
		case "data":
			datas += len(e.Data)
		}
	}
	eq(t, "setup stream", cmds[:25], ssd1327Setup[1:]...)
	eq(t, "window", cmds[25:31], 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F)
	if cmds[len(cmds)-1] != 0xAF || datas != 8192 {
		t.Errorf("last cmd %#x, data bytes %d", cmds[len(cmds)-1], datas)
	}
	lcd.SetPixel(0, 0, 4)
	n := len(dc.Events)
	lcd.Show()
	ev := dc.Events[n:]
	if ev[6].Kind != "data" || len(ev[6].Data) != 128 || ev[6].Data[0] != 0x04 {
		t.Error("show data")
	}
	dc2 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	f, _ := NewSSD1327SpiFull(dc2, 0, 0, 0)
	m := len(dc2.Events)
	f.SetScrollHorizontal(true, 0, 127, 0, 0, 63)
	var got []byte
	for _, e := range dc2.Events[m:] {
		got = append(got, e.Cmd)
	}
	eq(t, "SPI scroll setup", got, 0x26, 0, 0, 0, 127, 0, 63, 0)
}
