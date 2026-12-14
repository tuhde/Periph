package display_test

import (
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func newILI9341(t *testing.T) (*display.ILI9341Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewILI9341Full(m, 0, true, false, true)
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return d, m
}

// ili9341Trace renders events compactly: "c2A:00340036", "w2C", "d:...", "e".
func ili9341Trace(events []connection.DisplayEvent) []string {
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

func ili9341Expect(t *testing.T, m *connection.DisplayConnectionMock, want ...string) {
	t.Helper()
	got := ili9341Trace(m.Events)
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

func ili9341DataLen(events []connection.DisplayEvent) (n int) {
	for _, e := range events {
		if e.Kind == "data" {
			n += len(e.Data)
		}
	}
	return n
}

func TestILI9341Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewILI9341Minimal(m, 0, true, false, true)
	if err != nil {
		t.Fatal(err)
	}
	if d.Width() != 240 || d.Height() != 320 {
		t.Fatal("default geometry")
	}
	got := ili9341Trace(m.Events)
	want := []string{"bl:0", "reset", "delay:120ms", "c01:", "delay:120ms", "c11:", "delay:120ms", "c3A:55", "c36:48", "c20:",
		"cCF:00C130", "cED:64031281", "cE8:850078", "cCB:392C003402", "cF7:20", "cEA:0000", "cC0:23", "cC1:10",
		"cC5:3E28", "cC7:86", "cB1:0018", "cB6:088227", "cF2:00", "c26:01",
		"cE0:0F312B0C0E084EF1370710030E0900", "cE1:000E1403110731C148080F0C31360F",
		"c13:", "c2A:000000EF", "c2B:0000013F", "w2C"}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("event %d: got %s, want %s", i, got[i], w)
		}
	}
	if ili9341DataLen(m.Events) != 240*320*2 {
		t.Fatal("panel not cleared")
	}
	if tail := got[len(got)-3:]; tail[0] != "e" || tail[1] != "c29:" || tail[2] != "bl:1" {
		t.Fatalf("init tail: %v", tail)
	}
	if _, err := display.NewILI9341Minimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), 4, true, false, true); err == nil {
		t.Fatal("rotation 4 accepted")
	}
}

func TestILI9341MADCTL(t *testing.T) {
	for _, c := range []struct {
		mirrorX, bgr bool
		want         [4]byte
	}{
		{true, true, [4]byte{0x48, 0x28, 0x88, 0xE8}},
		{false, false, [4]byte{0x00, 0x60, 0xC0, 0xA0}},
		{true, false, [4]byte{0x40, 0x20, 0x80, 0xE0}},
	} {
		m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
		d, err := display.NewILI9341Full(m, 0, c.mirrorX, false, c.bgr)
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
				t.Fatalf("mirrorX=%v bgr=%v rotation %d: %v", c.mirrorX, c.bgr, r, ili9341Trace(m.Events))
			}
		}
	}
}

func TestILI9341Operations(t *testing.T) {
	d, m := newILI9341(t)
	check := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	check(d.FillRect(1, 2, 3, 2, 0x1234))
	ili9341Expect(t, m, "c2A:00010003", "c2B:00020003", "w2C", "d:123412341234123412341234", "e")
	check(d.SetScrollArea(10, 30))
	ili9341Expect(t, m, "c33:000A0118001E")
	check(d.Sleep())
	ili9341Expect(t, m, "bl:0", "c28:", "c10:", "delay:"+(120*time.Millisecond).String())
	check(d.Wake())
	ili9341Expect(t, m, "c11:", "delay:120ms", "c29:", "bl:1")

	check(d.SetBrightness(200))
	ili9341Expect(t, m, "c51:C8", "c53:24")
	check(d.SetContentAdaptive(2))
	ili9341Expect(t, m, "c55:02")
	check(d.SetFrameRate(31, 3))
	ili9341Expect(t, m, "cB1:031F")
	check(d.SetInversionControl(true, false, false))
	check(d.SetInversionControl(false, true, true))
	ili9341Expect(t, m, "cB4:04", "cB4:03")
	check(d.SetPowerControl(35, 2))
	ili9341Expect(t, m, "cC0:23", "cC1:12")
	check(d.SetVCOM(62, 40))
	ili9341Expect(t, m, "cC5:3E28")
	check(d.SetVCOMOffset(-58))
	check(d.SetVCOMOffset(63))
	ili9341Expect(t, m, "cC7:86", "cC7:FF")
	var table [15]byte
	for i := range table {
		table[i] = byte(i)
	}
	check(d.SetGammaTable(table, table))
	ili9341Expect(t, m, "cE0:000102030405060708090A0B0C0D0E", "cE1:000102030405060708090A0B0C0D0E")

	for name, err := range map[string]error{
		"mode": d.SetContentAdaptive(4), "rtna low": d.SetFrameRate(15, 0), "rtna high": d.SetFrameRate(32, 0),
		"diva": d.SetFrameRate(24, 4), "vrh": d.SetPowerControl(2, 0), "bt": d.SetPowerControl(35, 4),
		"vmh": d.SetVCOM(128, 0), "vml": d.SetVCOM(0, 101), "offset high": d.SetVCOMOffset(64),
		"offset low": d.SetVCOMOffset(-64),
	} {
		if err == nil {
			t.Errorf("%s out of range accepted", name)
		}
	}
	if len(m.Events) != 0 {
		t.Fatalf("rejected calls sent %v", ili9341Trace(m.Events))
	}
}
