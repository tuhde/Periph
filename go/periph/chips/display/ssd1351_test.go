package display

import (
	"bytes"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/connection"
)

func newSSD1351Full(t *testing.T) (*SSD1351Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewSSD1351Full(m, 128, 128, 0x44)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

type ssdCmd struct {
	cmd  byte
	data []byte
}

// ssd1351Cmds returns the commands from index from; Write RAM payloads are reduced to their length.
func ssd1351Cmds(m *connection.DisplayConnectionMock, from int) []ssdCmd {
	var out []ssdCmd
	for _, e := range m.Events[from:] {
		if e.Kind != "command" {
			continue
		}
		if e.Cmd == 0x5C {
			out = append(out, ssdCmd{0x5C, []byte{byte(len(e.Data))}})
		} else {
			out = append(out, ssdCmd{e.Cmd, e.Data})
		}
	}
	return out
}

func ssd1351Expect(t *testing.T, label string, got []ssdCmd, want []ssdCmd) {
	t.Helper()
	if len(got) != len(want) {
		t.Fatalf("%s: got %v want %v", label, got, want)
	}
	for i := range got {
		if got[i].cmd != want[i].cmd || !bytes.Equal(got[i].data, want[i].data) {
			t.Fatalf("%s: got %v want %v", label, got, want)
		}
	}
}

func ssd1351RAM(m *connection.DisplayConnectionMock, from int) int {
	n := 0
	for _, e := range m.Events[from:] {
		if e.Kind == "data" || (e.Kind == "command" && e.Cmd == 0x5C) {
			n += len(e.Data)
		}
	}
	return n
}

func TestSSD1351Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := NewSSD1351Minimal(m, 128, 128, 0x44)
	if err != nil {
		t.Fatal(err)
	}
	if m.Events[0].Kind != "reset" || m.Events[1].Kind != "delay" || m.Events[1].Timeout != 100*time.Millisecond {
		t.Fatalf("events = %+v", m.Events[:2])
	}
	c := ssd1351Cmds(m, 2)
	ssd1351Expect(t, "init head", c[:13], []ssdCmd{
		{0xFD, []byte{0x12}}, {0xFD, []byte{0xB1}}, {0xAE, nil}, {0xCA, []byte{0x7F}}, {0xA1, []byte{0}},
		{0xA2, []byte{0}}, {0xA0, []byte{0x44}}, {0xB9, nil}, {0xC1, []byte{0x8A, 0x51, 0x8A}},
		{0xC7, []byte{0x0F}}, {0xA6, nil}, {0x15, []byte{0, 0x7F}}, {0x75, []byte{0, 0x7F}},
	})
	if ssd1351RAM(m, 0) != 32768 {
		t.Fatalf("init RAM bytes = %d", ssd1351RAM(m, 0))
	}
	last := m.Events[len(m.Events)-1]
	if last.Kind != "delay" || last.Timeout != 200*time.Millisecond {
		t.Fatalf("last event %+v", last)
	}
	if d.Width() != 128 || d.Height() != 128 || len(d.fb) != 32768 {
		t.Fatal("geometry")
	}
	for _, sz := range [][2]int{{0, 128}, {129, 128}, {128, 15}, {128, 129}} {
		if _, err := NewSSD1351Minimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), sz[0], sz[1], 0x44); err == nil {
			t.Fatalf("size %v accepted", sz)
		}
	}
	m96 := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	if _, err := NewSSD1351Minimal(m96, 128, 96, 0x74); err != nil {
		t.Fatal(err)
	}
	c = ssd1351Cmds(m96, 0)
	if c[3].cmd != 0xCA || c[3].data[0] != 0x5F || c[6].data[0] != 0x74 {
		t.Fatalf("96-row init %v", c[:8])
	}
}

func TestSSD1351Framebuffer(t *testing.T) {
	d, _ := newSSD1351Full(t)
	d.SetPixel(0, 0, SSD1351Red)
	d.SetPixel(127, 127, SSD1351Blue)
	d.SetPixel(1, 2, 0x1234)
	d.SetPixel(-1, 0, 1)
	d.SetPixel(128, 0, 1)
	d.SetPixel(0, 128, 1)
	if d.fb[0] != 0xF8 || d.fb[32766] != 0 || d.fb[32767] != 0x1F || d.GetPixel(1, 2) != 0x1234 || d.GetPixel(200, 200) != 0 {
		t.Fatal("pixel mapping")
	}
	if SSD1351RGB(255, 0, 0) != 0xF800 || SSD1351RGB(0, 255, 0) != 0x07E0 || SSD1351RGB(0, 0, 255) != 0x001F {
		t.Fatal("rgb")
	}
	d.Fill(SSD1351Green)
	if d.GetPixel(0, 0) != SSD1351Green || d.GetPixel(127, 127) != SSD1351Green {
		t.Fatal("fill")
	}
	d.Clear(0)
	d.DrawLine(0, 0, 4, 4, SSD1351White)
	if d.GetPixel(2, 2) != SSD1351White || d.GetPixel(4, 0) != 0 {
		t.Fatal("line")
	}
	d.Clear(0)
	d.DrawRect(2, 2, 4, 3, SSD1351White, false)
	d.DrawRect(10, 10, 3, 3, SSD1351Red, true)
	if d.GetPixel(2, 2) != SSD1351White || d.GetPixel(3, 3) != 0 || d.GetPixel(11, 11) != SSD1351Red || d.GetPixel(13, 13) != 0 {
		t.Fatal("rect")
	}
	d.Blit(20, 20, []byte{0, 1, 0, 2, 0, 3, 0, 4}, 2, 2)
	if d.GetPixel(20, 20) != 1 || d.GetPixel(21, 21) != 4 {
		t.Fatal("blit")
	}
}

func TestSSD1351Show(t *testing.T) {
	d, m := newSSD1351Full(t)
	d.Clear(SSD1351Red)
	n := len(m.Events)
	if err := d.Show(); err != nil {
		t.Fatal(err)
	}
	ssd1351Expect(t, "show", ssd1351Cmds(m, n), []ssdCmd{{0x15, []byte{0, 0x7F}}, {0x75, []byte{0, 0x7F}}, {0x5C, []byte{0}}})
	if len(m.Events[n+2].Data) != 32768 || m.Events[n+2].Data[0] != 0xF8 {
		t.Fatal("show payload")
	}
	d.SetPixel(10, 20, 0x1234)
	n = len(m.Events)
	_ = d.ShowRegion(10, 20, 4, 2)
	c := ssd1351Cmds(m, n)
	ssd1351Expect(t, "region", c[:2], []ssdCmd{{0x15, []byte{10, 13}}, {0x75, []byte{20, 21}}})
	if ssd1351RAM(m, n) != 16 || m.Events[n+2].Data[0] != 0x12 || m.Events[n+2].Data[1] != 0x34 {
		t.Fatal("region data")
	}
	n = len(m.Events)
	_ = d.ShowRegion(120, 120, 20, 20)
	ssd1351Expect(t, "clipped", ssd1351Cmds(m, n)[:2], []ssdCmd{{0x15, []byte{120, 127}}, {0x75, []byte{120, 127}}})
	if ssd1351RAM(m, n) != 128 {
		t.Fatal("clipped bytes")
	}
	n = len(m.Events)
	_ = d.ShowRegion(200, 0, 5, 5)
	if len(m.Events) != n {
		t.Fatal("off panel must be a no-op")
	}
}

func TestSSD1351Settings(t *testing.T) {
	d, m := newSSD1351Full(t)
	n := len(m.Events)
	run := func(label string, f func() error, want ...ssdCmd) {
		t.Helper()
		n = len(m.Events)
		if err := f(); err != nil {
			t.Fatal(err)
		}
		ssd1351Expect(t, label, ssd1351Cmds(m, n), want)
	}
	run("contrast", func() error { return d.SetContrast(1, 2, 3) }, ssdCmd{0xC1, []byte{1, 2, 3}})
	run("master 16", func() error { return d.SetMasterContrast(16) }, ssdCmd{0xC7, []byte{0x0F}})
	run("master 0", func() error { return d.SetMasterContrast(0) }, ssdCmd{0xC7, []byte{0}})
	run("modes", func() error {
		for _, md := range []uint8{SSD1351ModeOff, SSD1351ModeOn, SSD1351ModeNormal, SSD1351ModeInverse} {
			if err := d.SetDisplayMode(md); err != nil {
				return err
			}
		}
		return nil
	}, ssdCmd{0xA4, nil}, ssdCmd{0xA5, nil}, ssdCmd{0xA6, nil}, ssdCmd{0xA7, nil})
	run("remap", func() error { return d.SetRemap(0x74) }, ssdCmd{0xA0, []byte{0x74}})
	run("flip none", func() error { return d.SetFlip(false, false) }, ssdCmd{0xA0, []byte{0x64}})
	run("flip both", func() error { return d.SetFlip(true, true) }, ssdCmd{0xA0, []byte{0x76}})
	run("color order", func() error {
		if err := d.SetColorOrder(false); err != nil {
			return err
		}
		return d.SetColorOrder(true)
	}, ssdCmd{0xA0, []byte{0x72}}, ssdCmd{0xA0, []byte{0x76}})
	run("start/offset", func() error {
		if err := d.SetStartLine(0xFF); err != nil {
			return err
		}
		return d.SetDisplayOffset(32)
	}, ssdCmd{0xA1, []byte{0x7F}}, ssdCmd{0xA2, []byte{0x20}})
	run("mux", func() error {
		if err := d.SetMultiplex(96); err != nil {
			return err
		}
		return d.SetMultiplex(4)
	}, ssdCmd{0xCA, []byte{0x5F}}, ssdCmd{0xCA, []byte{0x0F}})
	run("timing", func() error {
		_ = d.SetClock(1, 13)
		_ = d.SetPhaseLength(2, 8)
		_ = d.SetSecondPrecharge(8)
		_ = d.SetPrechargeVoltage(0xFF)
		return d.SetVcomh(5)
	}, ssdCmd{0xB3, []byte{0xD1}}, ssdCmd{0xB1, []byte{0x82}}, ssdCmd{0xB6, []byte{8}}, ssdCmd{0xBB, []byte{0x1F}}, ssdCmd{0xBE, []byte{5}})
	table := make([]uint8, 63)
	for i := range table {
		table[i] = uint8(2 * i)
	}
	run("gray table", func() error { return d.SetGrayTable(table) }, ssdCmd{0xB8, table})
	run("gray linear", func() error { return d.SetGrayLinear() }, ssdCmd{0xB9, nil})
	bad := append([]uint8(nil), table...)
	bad[5] = bad[4] + 1
	big := append([]uint8(nil), table...)
	big[62] = 200
	n = len(m.Events)
	if d.SetGrayTable(bad) == nil || d.SetGrayTable(table[:62]) == nil || d.SetGrayTable(big) == nil || len(m.Events) != n {
		t.Fatal("invalid gray tables must be rejected without traffic")
	}
	run("power and io", func() error {
		_ = d.SetVSL(true)
		_ = d.SetVSL(false)
		_ = d.SetVddRegulator(false)
		_ = d.SetGPIO(2, 3)
		_ = d.SetCommandLock(true)
		return d.SetCommandLock(false)
	}, ssdCmd{0xB4, []byte{0xA2, 0xB5, 0x55}}, ssdCmd{0xB4, []byte{0xA0, 0xB5, 0x55}}, ssdCmd{0xAB, []byte{0}},
		ssdCmd{0xB5, []byte{0x0E}}, ssdCmd{0xFD, []byte{0x16}}, ssdCmd{0xFD, []byte{0x12}})
	run("scroll", func() error {
		_ = d.ScrollHorizontal(true, 1, 0, 128, 1)
		_ = d.ScrollHorizontal(false, 2, 8, 16, 3)
		return d.ScrollStart()
	}, ssdCmd{0x96, []byte{1, 0, 0x80, 0, 1}}, ssdCmd{0x96, []byte{0x82, 8, 16, 0, 3}}, ssdCmd{0x9F, nil})
	n = len(m.Events)
	_ = d.ScrollStop()
	c := ssd1351Cmds(m, n)
	if c[0].cmd != 0x9E || c[1].cmd != 0x15 || c[3].cmd != 0x5C {
		t.Fatalf("scrollStop %v", c)
	}
	run("display on/off", func() error { _ = d.DisplayOff(); return d.DisplayOn() }, ssdCmd{0xAE, nil}, ssdCmd{0xAF, nil})
	run("shallow sleep", func() error { _ = d.Sleep(false); return d.Wake() }, ssdCmd{0xAE, nil}, ssdCmd{0xAF, nil})
	run("deep sleep", func() error { _ = d.Sleep(true); return d.Wake() },
		ssdCmd{0xAE, nil}, ssdCmd{0xAB, []byte{0}}, ssdCmd{0xAB, []byte{1}}, ssdCmd{0xAF, nil})
	if last := m.Events[len(m.Events)-1]; last.Kind != "delay" || last.Timeout != 200*time.Millisecond {
		t.Fatal("wake must wait 200 ms")
	}
	run("raw command", func() error { return d.SendCommand(0xAA, 0x12, 0x34) }, ssdCmd{0xAA, []byte{0x12, 0x34}})
}
