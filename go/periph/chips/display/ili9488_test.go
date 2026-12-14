package display_test

import (
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func newILI9488(t *testing.T) (*display.ILI9488Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewILI9488Full(m, 0, true, false, true)
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return d, m
}

// ili9488Trace renders events compactly: "c2A:00340036", "w2C", "d:...", "e".
func ili9488Trace(events []connection.DisplayEvent) []string {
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

func ili9488Expect(t *testing.T, m *connection.DisplayConnectionMock, want ...string) {
	t.Helper()
	got := ili9488Trace(m.Events)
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

func ili9488DataLen(events []connection.DisplayEvent) (n int) {
	for _, e := range events {
		if e.Kind == "data" {
			n += len(e.Data)
		}
	}
	return n
}

func TestILI9488Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewILI9488Minimal(m, 0, true, false, true)
	if err != nil {
		t.Fatal(err)
	}
	if d.Width() != 320 || d.Height() != 480 {
		t.Fatal("default geometry")
	}
	got := ili9488Trace(m.Events)
	want := []string{"bl:0", "reset", "delay:120ms", "c01:", "delay:120ms", "c11:", "delay:120ms", "c3A:66", "c36:48", "c20:",
		"cE0:00030908160A3F784C090A08161A0F", "cE1:001619030F05324546040E0D35370F",
		"cC0:1715", "cC1:41", "cC5:001280", "cB0:00", "cB1:A0", "cB4:02", "cB6:02023B", "cB7:C6", "cF7:A9512C82",
		"c13:", "c2A:0000013F", "c2B:000001DF", "w2C"}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("event %d: got %s, want %s", i, got[i], w)
		}
	}
	if ili9488DataLen(m.Events) != 320*480*3 {
		t.Fatal("panel not cleared")
	}
	if tail := got[len(got)-3:]; tail[0] != "e" || tail[1] != "c29:" || tail[2] != "bl:1" {
		t.Fatalf("init tail: %v", tail)
	}
	if _, err := display.NewILI9488Minimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), 4, true, false, true); err == nil {
		t.Fatal("rotation 4 accepted")
	}
}

func TestILI9488MADCTL(t *testing.T) {
	for _, c := range []struct {
		mirrorX, bgr bool
		want         [4]byte
	}{
		{true, true, [4]byte{0x48, 0x28, 0x88, 0xE8}},
		{false, false, [4]byte{0x00, 0x60, 0xC0, 0xA0}},
		{true, false, [4]byte{0x40, 0x20, 0x80, 0xE0}},
	} {
		m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
		d, err := display.NewILI9488Full(m, 0, c.mirrorX, false, c.bgr)
		if err != nil {
			t.Fatal(err)
		}
		m.Events = nil
		for r := 0; r < 4; r++ {
			if err := d.SetRotation(r); err != nil {
				t.Fatal(err)
			}
		}
		for r, e := range m.Events {
			if e.Cmd != 0x36 || e.Data[0] != c.want[r] {
				t.Fatalf("mirrorX=%v bgr=%v rotation %d: %v", c.mirrorX, c.bgr, r, ili9488Trace(m.Events))
			}
		}
	}
}

func TestILI9488Operations(t *testing.T) {
	d, m := newILI9488(t)
	check := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	// Full-scale RGB565 channels become FC on the wire (6 bits, top bit replicated).
	check(d.FillRect(1, 2, 2, 1, 0xF800))
	ili9488Expect(t, m, "c2A:00010002", "c2B:00020002", "w2C", "d:FC0000FC0000", "e")
	// A 3 x 2 bitmap clipped on the left: columns 1 and 2 of each row, cut in source units.
	words := []uint16{0xF800, 0x07E0, 0x001F, 0x001F, 0xF800, 0x07E0}
	var raw []byte
	for _, w := range words {
		raw = append(raw, byte(w>>8), byte(w))
	}
	clipped := []string{"c2A:00000001", "c2B:00000001", "w2C", "d:00FC000000FC", "d:FC000000FC00", "e"}
	check(d.Blit(-1, 0, 3, 2, raw))
	ili9488Expect(t, m, clipped...)
	check(d.Blit16(-1, 0, 3, 2, words))
	ili9488Expect(t, m, clipped...)
	check(d.BeginPixels(0, 0, 3, 1))
	m.Events = nil
	check(d.WritePixels(raw[:6]))
	ili9488Expect(t, m, "d:FC000000FC000000FC")
	check(d.WritePixels16(words[:3]))
	ili9488Expect(t, m, "d:FC000000FC000000FC")
	check(d.EndPixels())
	m.Events = nil
	check(d.SetScrollArea(10, 30))
	ili9488Expect(t, m, "c33:000A01B8001E")
	check(d.Sleep())
	ili9488Expect(t, m, "bl:0", "c28:", "c10:", "delay:"+(120*time.Millisecond).String())
	check(d.Wake())
	ili9488Expect(t, m, "c11:", "delay:120ms", "c29:", "bl:1")

	check(d.SetBrightness(200))
	ili9488Expect(t, m, "c51:C8", "c53:24")
	check(d.SetContentAdaptive(2))
	ili9488Expect(t, m, "c55:02")
	check(d.SetFrameRate(10, 0, 17))
	ili9488Expect(t, m, "cB1:A011")
	check(d.SetFrameRate(15, 3, 31))
	ili9488Expect(t, m, "cB1:F31F")
	check(d.SetDotInversion(2))
	ili9488Expect(t, m, "cB4:02")
	check(d.SetPowerControl(31, 1, 7))
	ili9488Expect(t, m, "cC0:1F01", "cC1:47")
	check(d.SetVCOM(128))
	ili9488Expect(t, m, "cC5:008080")
	var table [15]byte
	for i := range table {
		table[i] = byte(i)
	}
	check(d.SetGammaTable(table, table))
	ili9488Expect(t, m, "cE0:000102030405060708090A0B0C0D0E", "cE1:000102030405060708090A0B0C0D0E")

	for name, err := range map[string]error{
		"gamma curve": d.SetGammaCurve(1), "mode": d.SetContentAdaptive(4), "frs": d.SetFrameRate(16, 0, 17),
		"diva": d.SetFrameRate(10, 4, 17), "rtna low": d.SetFrameRate(10, 0, 15), "rtna high": d.SetFrameRate(10, 0, 32),
		"dots": d.SetDotInversion(3), "vrh1": d.SetPowerControl(0, 1, 0), "vrh2": d.SetPowerControl(1, 32, 0),
		"bt 2": d.SetPowerControl(1, 1, 2), "bt 8": d.SetPowerControl(1, 1, 8), "vcm": d.SetVCOM(129),
	} {
		if err == nil {
			t.Errorf("%s out of range accepted", name)
		}
	}
	if len(m.Events) != 0 {
		t.Fatalf("rejected calls sent %v", ili9488Trace(m.Events))
	}
}
