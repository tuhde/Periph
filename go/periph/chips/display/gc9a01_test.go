package display_test

import (
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func newGC9A01(t *testing.T) (*display.GC9A01Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewGC9A01Full(m, 0, true, true, true)
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return d, m
}

// gc9a01Trace renders events compactly: "c2A:00340036", "w2C", "d:...", "e".
func gc9a01Trace(events []connection.DisplayEvent) []string {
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

func gc9a01Expect(t *testing.T, m *connection.DisplayConnectionMock, want ...string) {
	t.Helper()
	got := gc9a01Trace(m.Events)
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

func gc9a01DataLen(events []connection.DisplayEvent) (n int) {
	for _, e := range events {
		if e.Kind == "data" {
			n += len(e.Data)
		}
	}
	return n
}

func TestGC9A01Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewGC9A01Minimal(m, 0, true, true, true)
	if err != nil {
		t.Fatal(err)
	}
	if d.Width() != 240 || d.Height() != 240 {
		t.Fatal("default geometry")
	}
	got := gc9a01Trace(m.Events)
	want := []string{"bl:0", "reset", "delay:120ms", "c01:", "delay:150ms", "c11:", "delay:120ms", "c3A:55", "c36:48", "c21:",
		"cEF:", "cEB:14", "cFE:", "cEF:", "cEB:14",
		"c84:40", "c85:FF", "c86:FF", "c87:FF", "c88:0A",
		"c89:21", "c8A:00", "c8B:80", "c8C:01", "c8D:01",
		"c8E:FF", "c8F:FF", "cB6:0000", "c90:08080808", "cBD:06",
		"cBC:00", "cFF:600104", "cC3:13", "cC4:13", "cC9:22",
		"cBE:11", "cE1:100E", "cDF:210C02", "cF0:45090808262A", "cF1:43707236376F",
		"cF2:45090808262A", "cF3:43707236376F", "cED:1B0B", "cAE:77", "cCD:63",
		"cE8:34", "c62:180D71ED7070180F71EF7070", "c63:181171F17070181371F37070", "c64:2829F101F10007", "c66:3C00CD67454510000000",
		"c67:003C0000000154103298", "c74:10858000004E00", "c98:3E07", "c13:", "c2A:000000EF",
		"c2B:000000EF", "w2C"}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("event %d: got %s, want %s", i, got[i], w)
		}
	}
	if gc9a01DataLen(m.Events) != 240*240*2 {
		t.Fatal("panel not cleared")
	}
	if tail := got[len(got)-3:]; tail[0] != "e" || tail[1] != "c29:" || tail[2] != "bl:1" {
		t.Fatalf("init tail: %v", tail)
	}
	if _, err := display.NewGC9A01Minimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), 4, true, false, true); err == nil {
		t.Fatal("rotation 4 accepted")
	}
}

func TestGC9A01MADCTL(t *testing.T) {
	for _, c := range []struct {
		mirrorX, bgr bool
		want         [4]byte
	}{
		{true, true, [4]byte{0x48, 0x28, 0x88, 0xE8}},
		{false, false, [4]byte{0x00, 0x60, 0xC0, 0xA0}},
		{true, false, [4]byte{0x40, 0x20, 0x80, 0xE0}},
	} {
		m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
		d, err := display.NewGC9A01Full(m, 0, c.mirrorX, false, c.bgr)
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
				t.Fatalf("mirrorX=%v bgr=%v rotation %d: %v", c.mirrorX, c.bgr, r, gc9a01Trace(m.Events))
			}
		}
	}
}

func TestGC9A01Operations(t *testing.T) {
	d, m := newGC9A01(t)
	check := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	check(d.FillRect(1, 2, 3, 2, 0x1234))
	gc9a01Expect(t, m, "c2A:00010003", "c2B:00020003", "w2C", "d:123412341234123412341234", "e")
	check(d.SetScrollArea(10, 30))
	gc9a01Expect(t, m, "c33:000A00C8001E")
	check(d.Sleep())
	gc9a01Expect(t, m, "bl:0", "c28:", "c10:", "delay:"+(120*time.Millisecond).String())
	check(d.Wake())
	gc9a01Expect(t, m, "c11:", "delay:120ms", "c29:", "bl:1")

	check(d.SetBrightness(200))
	gc9a01Expect(t, m, "c51:C8", "c53:24")
	for _, dots := range []int{0, 1, 2, 4, 8} {
		check(d.SetDotInversion(dots))
	}
	gc9a01Expect(t, m, "cE8:04", "cE8:14", "cE8:24", "cE8:34", "cE8:44")
	check(d.SetPowerControl(19, 18, 34))
	gc9a01Expect(t, m, "cC3:13", "cC4:12", "cC9:22")
	var positive, negative [12]byte
	for i := range positive {
		positive[i] = byte(i)
		negative[i] = byte(20 + i)
	}
	check(d.SetGammaTable(positive, negative))
	gc9a01Expect(t, m, "cF2:000102030405", "cF3:060708090A0B", "cF0:141516171819", "cF1:1A1B1C1D1E1F")

	for name, err := range map[string]error{
		"gamma curve": d.SetGammaCurve(1), "dots": d.SetDotInversion(3), "vreg1a": d.SetPowerControl(128, 0, 0),
		"vreg1b": d.SetPowerControl(0, -1, 0), "vrh": d.SetPowerControl(0, 0, 64),
	} {
		if err == nil {
			t.Errorf("%s accepted", name)
		}
	}
	if len(m.Events) != 0 {
		t.Fatalf("rejected calls sent %v", gc9a01Trace(m.Events))
	}
}
