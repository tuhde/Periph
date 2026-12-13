package display_test

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func newST7735(t *testing.T, opts display.ST7735Options) (*display.ST7735Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7735Full(m, opts)
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return d, m
}

// st7735Trace renders events compactly: "c2A:00340036", "w2C", "d:...", "e".
func st7735Trace(events []connection.DisplayEvent) []string {
	const hex = "0123456789ABCDEF"
	h := func(b []byte) string {
		var s []byte
		for _, v := range b {
			s = append(s, hex[v>>4], hex[v&15])
		}
		return string(s)
	}
	var out []string
	for _, e := range events {
		switch e.Kind {
		case "command":
			out = append(out, "c"+h([]byte{e.Cmd})+":"+h(e.Data))
		case "beginWrite":
			out = append(out, "w"+h([]byte{e.Cmd}))
		case "data":
			out = append(out, "d:"+h(e.Data))
		case "endWrite":
			out = append(out, "e")
		case "reset":
			out = append(out, "reset")
		case "delay":
			out = append(out, "delay:"+e.Timeout.String())
		case "backlight":
			if e.On {
				out = append(out, "bl:1")
			} else {
				out = append(out, "bl:0")
			}
		default:
			out = append(out, e.Kind)
		}
	}
	return out
}

func st7735Expect(t *testing.T, m *connection.DisplayConnectionMock, want ...string) {
	t.Helper()
	got := st7735Trace(m.Events)
	if len(got) != len(want) {
		t.Fatalf("got %v, want %v", got, want)
	}
	for i := range got {
		if got[i] != want[i] {
			t.Fatalf("event %d: got %v, want %v", i, got, want)
		}
	}
	m.Events = nil
}

func st7735DataLen(events []connection.DisplayEvent) (n int) {
	for _, e := range events {
		if e.Kind == "data" {
			n += len(e.Data)
		}
	}
	return n
}

func TestST7735Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7735Minimal(m, display.ST7735Options{})
	if err != nil {
		t.Fatal(err)
	}
	got := st7735Trace(m.Events)
	want := []string{"bl:0", "reset", "delay:120ms", "c01:", "delay:120ms", "c11:", "delay:120ms", "c3A:55", "c36:08", "c20:",
		"cB1:012C2D", "cB2:012C2D", "cB3:012C2D012C2D", "cB4:07", "cC0:A20284", "cC1:C5", "cC2:0A00", "cC3:8A2A", "cC4:8AEE",
		"cC5:0E", "cE0:021C071237322" + "92D29252B3900010310", "cE1:031D07062E2C292D2E2E373F00000210",
		"c13:", "c2A:00020081", "c2B:000100A0", "w2C"}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("event %d: got %s, want %s", i, got[i], w)
		}
	}
	if st7735DataLen(m.Events[23:]) != 128*160*2 {
		t.Fatal("clear size")
	}
	tail := got[len(got)-3:]
	if tail[0] != "e" || tail[1] != "c29:" || tail[2] != "bl:1" || d.Width() != 128 || d.Height() != 160 {
		t.Fatal("tail", tail)
	}
}

func TestST7735Geometry(t *testing.T) {
	zero := 0
	cases := []struct {
		opts display.ST7735Options
		want [4][4]int
	}{
		{display.ST7735Options{}, [4][4]int{{128, 160, 2, 1}, {160, 128, 1, 2}, {128, 160, 2, 1}, {160, 128, 1, 2}}},
		{display.ST7735Options{Panel: display.ST7735Green128x128},
			[4][4]int{{128, 128, 2, 1}, {128, 128, 1, 2}, {128, 128, 2, 3}, {128, 128, 3, 2}}},
		{display.ST7735Options{Panel: display.ST7735Mini80x160IPS},
			[4][4]int{{80, 160, 26, 1}, {160, 80, 1, 26}, {80, 160, 26, 1}, {160, 80, 1, 26}}},
		{display.ST7735Options{Width: 100, Height: 100},
			[4][4]int{{100, 100, 16, 31}, {100, 100, 31, 16}, {100, 100, 16, 31}, {100, 100, 31, 16}}},
		{display.ST7735Options{XOffset: &zero, YOffset: &zero},
			[4][4]int{{128, 160, 0, 0}, {160, 128, 0, 4}, {128, 160, 4, 2}, {160, 128, 2, 0}}},
	}
	for n, c := range cases {
		d, m := newST7735(t, c.opts)
		for r := 0; r < 4; r++ {
			if err := d.SetRotation(r); err != nil {
				t.Fatal(err)
			}
			m.Events = nil
			d.DrawPixel(0, 0, 0)
			col := int(m.Events[0].Data[0])<<8 | int(m.Events[0].Data[1])
			row := int(m.Events[1].Data[0])<<8 | int(m.Events[1].Data[1])
			got := [4]int{d.Width(), d.Height(), col, row}
			if got != c.want[r] {
				t.Errorf("case %d r%d: got %v want %v", n, r, got, c.want[r])
			}
		}
	}
	for _, c := range []struct {
		panel       display.ST7735Panel
		madctl, inv string
	}{{display.ST7735Red128x160, "c36:08", "c20:"}, {display.ST7735Black128x160, "c36:00", "c20:"},
		{display.ST7735Mini80x160, "c36:00", "c20:"}, {display.ST7735Mini80x160IPS, "c36:08", "c21:"}} {
		m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
		if _, err := display.NewST7735Minimal(m, display.ST7735Options{Panel: c.panel}); err != nil {
			t.Fatal(err)
		}
		if got := st7735Trace(m.Events); got[8] != c.madctl || got[9] != c.inv {
			t.Error("preset", c.panel, got[8], got[9])
		}
	}
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	if _, err := display.NewST7735Minimal(m, display.ST7735Options{Invert: display.ST7735On, BGR: display.ST7735Off}); err != nil {
		t.Fatal(err)
	}
	if got := st7735Trace(m.Events); got[8] != "c36:00" || got[9] != "c21:" {
		t.Error("override", got[8], got[9])
	}
	five := 5
	for _, a := range []display.ST7735Options{{Width: 133}, {Height: 163}, {Width: -1}, {XOffset: &five}, {Rotation: 4},
		{Panel: 6}, {Panel: -1}} {
		if _, err := display.NewST7735Minimal(m, a); err == nil {
			t.Error("accepted", a)
		}
	}
}

func TestST7735Drawing(t *testing.T) {
	d, m := newST7735(t, display.ST7735Options{Panel: display.ST7735Mini80x160IPS})
	d.FillRect(1, 2, 3, 2, 0x1234)
	st7735Expect(t, m, "c2A:001B001D", "c2B:00030004", "w2C", "d:123412341234123412341234", "e")
	d.FillRect(80, 0, 5, 5, 0)
	d.FillRect(0, 0, 0, 5, 0)
	d.DrawPixel(-1, 0, 1)
	st7735Expect(t, m)

	bitmap := make([]byte, 24)
	for i := range bitmap {
		bitmap[i] = byte(i)
	}
	d.Blit(10, 20, 4, 3, bitmap)
	if len(m.Events) != 5 || !bytes.Equal(m.Events[3].Data, bitmap) {
		t.Fatal(st7735Trace(m.Events))
	}
	m.Events = nil
	d.Blit(78, -1, 4, 3, bitmap)
	st7735Expect(t, m, "c2A:00680069", "c2B:00010002", "w2C", "d:08090A0B", "d:10111213", "e")
	d.Blit16(0, 0, 2, 2, []uint16{0x0102, 0x0304, 0x0506, 0x0708})
	st7735Expect(t, m, "c2A:001A001B", "c2B:00010002", "w2C", "d:0102030405060708", "e")
	if d.Blit(0, 0, 4, 3, bitmap[:22]) != display.ErrTFTArgument {
		t.Fatal("short data accepted")
	}

	d.DrawLine(9, 5, 0, 5, 1)
	if len(m.Events) != 5 {
		t.Fatal("horizontal line must be one window")
	}
	m.Events = nil
	d.DrawLine(0, 0, 3, 3, 1)
	if len(m.Events) != 20 || st7735DataLen(m.Events) != 8 {
		t.Fatal("diagonal")
	}
	m.Events = nil
	d.DrawRect(0, 0, 4, 3, 1, false)
	if st7735DataLen(m.Events) != 20 {
		t.Fatal("outline")
	}
	m.Events = nil

	d.BeginPixels(1, 1, 2, 2)
	d.WritePixels([]byte{0, 1, 0, 2})
	d.WritePixels16([]uint16{3, 4})
	d.EndPixels()
	st7735Expect(t, m, "c2A:001B001C", "c2B:00020003", "w2C", "d:00010002", "d:00030004", "e")
	if d.BeginPixels(0, 0, 81, 1) == nil || d.BeginPixels(-1, 0, 2, 2) == nil {
		t.Fatal("window outside accepted")
	}
}

func TestST7735Full(t *testing.T) {
	d, m := newST7735(t, display.ST7735Options{})
	d.SetScrollArea(10, 30)
	d.Scroll(5)
	d.Scroll(-1)
	d.ScrollOff()
	d.SetPartialArea(0, 99)
	d.PartialOff()
	st7735Expect(t, m, "c33:000B0078001F", "c37:0010", "c37:0082", "c13:", "c37:0000", "c30:00010064", "c12:", "c13:")
	if d.SetScrollArea(100, 60) == nil || d.SetPartialArea(0, 160) == nil {
		t.Fatal("range")
	}

	d.SetColorOrder(false)
	d.SetRotation(3)
	d.SetInversion(true)
	d.SetIdle(true)
	d.SetTearing(true, true)
	d.SetTearing(false, false)
	d.SetGammaCurve(4)
	st7735Expect(t, m, "c36:00", "c36:A0", "c21:", "c39:", "c35:01", "c34:", "c26:08")
	if d.Scroll(1) == nil || d.SetScrollArea(0, 0) == nil || d.SetRotation(4) == nil || d.SetGammaCurve(5) == nil {
		t.Fatal("argument accepted")
	}
	d.Sleep()
	d.Wake()
	st7735Expect(t, m, "bl:0", "c28:", "c10:", "delay:120ms", "c11:", "delay:120ms", "c29:", "bl:1")
	if _, err := d.ReadID(); err == nil {
		t.Fatal("read in simplex mode")
	}
	m.WireMode = connection.WireModeHalfDuplexPin
	m.QueueRead(0x7C, 0x89, 0xF0)
	if id, err := d.ReadID(); err != nil || id != [3]byte{0x7C, 0x89, 0xF0} {
		t.Fatal(id, err)
	}
	m.Events = nil

	d.SetFrameRate(1, 44, 45)
	d.SetInversionControl(true, true, true)
	d.SetInversionControl(false, true, false)
	d.SetPowerControl(5, 2, 2)
	d.SetGateVoltage(3, 1, 1)
	d.SetVCOM(14)
	st7735Expect(t, m, "cB1:012C2D", "cB4:07", "cB4:02", "cC0:A20284", "cC1:C5", "cC5:0E")
	table := [16]byte{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}
	d.SetGammaTable(table, table)
	st7735Expect(t, m, "cE0:000102030405060708090A0B0C0D0E0F", "cE1:000102030405060708090A0B0C0D0E0F")
	for i, err := range []error{d.SetFrameRate(16, 1, 1), d.SetFrameRate(1, 0, 1), d.SetFrameRate(1, 1, 64),
		d.SetPowerControl(8, 0, 0), d.SetPowerControl(0, 32, 0), d.SetGateVoltage(0, 0, 3), d.SetGateVoltage(0, 4, 0), d.SetVCOM(64)} {
		if err == nil {
			t.Error("out of range accepted", i)
		}
	}
	st7735Expect(t, m)
}
