package display_test

import (
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func newST7796S(t *testing.T) (*display.ST7796SFull, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7796SFull(m, 0, true, false, true)
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return d, m
}

// st7796sTrace renders events compactly: "c2A:00340036", "w2C", "d:...", "e".
func st7796sTrace(events []connection.DisplayEvent) []string {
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

func st7796sExpect(t *testing.T, m *connection.DisplayConnectionMock, want ...string) {
	t.Helper()
	got := st7796sTrace(m.Events)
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

func st7796sDataLen(events []connection.DisplayEvent) (n int) {
	for _, e := range events {
		if e.Kind == "data" {
			n += len(e.Data)
		}
	}
	return n
}

func TestST7796SInit(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7796SMinimal(m, 0, true, false, true)
	if err != nil {
		t.Fatal(err)
	}
	if d.Width() != 320 || d.Height() != 480 {
		t.Fatal("default geometry")
	}
	got := st7796sTrace(m.Events)
	want := []string{"bl:0", "reset", "delay:120ms", "c01:", "delay:120ms", "c11:", "delay:120ms", "c3A:55", "c36:48", "c20:",
		"cF0:C3", "cF0:96", "cB4:01", "cB6:80023B", "cE8:408A00002919A533", "cC1:06", "cC2:A7", "cC5:18",
		"cE0:F0090B0604152F54423C1714181B", "cE1:E0090B0604032B43423B1614171B", "cF0:3C", "cF0:69",
		"c13:", "c2A:0000013F", "c2B:000001DF", "w2C"}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("event %d: got %s, want %s", i, got[i], w)
		}
	}
	if st7796sDataLen(m.Events) != 320*480*2 {
		t.Fatal("panel not cleared")
	}
	if tail := got[len(got)-3:]; tail[0] != "e" || tail[1] != "c29:" || tail[2] != "bl:1" {
		t.Fatalf("init tail: %v", tail)
	}
	if _, err := display.NewST7796SMinimal(connection.NewDisplayConnectionMock(connection.WireModeSimplex), 4, true, false, true); err == nil {
		t.Fatal("rotation 4 accepted")
	}
}

func TestST7796SMADCTL(t *testing.T) {
	for _, c := range []struct {
		mirrorX, bgr bool
		want         [4]byte
	}{
		{true, true, [4]byte{0x48, 0x28, 0x88, 0xE8}},
		{false, false, [4]byte{0x00, 0x60, 0xC0, 0xA0}},
		{true, false, [4]byte{0x40, 0x20, 0x80, 0xE0}},
	} {
		m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
		d, err := display.NewST7796SFull(m, 0, c.mirrorX, false, c.bgr)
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
				t.Fatalf("mirrorX=%v bgr=%v rotation %d: %v", c.mirrorX, c.bgr, r, st7796sTrace(m.Events))
			}
		}
	}
}

func TestST7796SOperations(t *testing.T) {
	d, m := newST7796S(t)
	check := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}
	check(d.FillRect(1, 2, 3, 2, 0x1234))
	st7796sExpect(t, m, "c2A:00010003", "c2B:00020003", "w2C", "d:123412341234123412341234", "e")
	check(d.SetScrollArea(10, 30))
	st7796sExpect(t, m, "c33:000A01B8001E")
	check(d.Sleep())
	st7796sExpect(t, m, "bl:0", "c28:", "c10:", "delay:"+(120*time.Millisecond).String())
	check(d.Wake())
	st7796sExpect(t, m, "c11:", "delay:120ms", "c29:", "bl:1")

	check(d.SetBrightness(200))
	st7796sExpect(t, m, "c51:C8", "c53:24")
	check(d.SetContentAdaptive(2))
	st7796sExpect(t, m, "c55:02")
	locked := func(want ...string) {
		t.Helper()
		all := append([]string{"cF0:C3", "cF0:96"}, want...)
		st7796sExpect(t, m, append(all, "cF0:3C", "cF0:69")...)
	}
	check(d.SetFrameRate(10, 16, 0))
	locked("cB1:A010")
	check(d.SetFrameRate(15, 31, 3))
	locked("cB1:F31F")
	check(d.SetDotInversion(2))
	locked("cB4:02")
	check(d.SetPowerControl(39))
	locked("cC1:27")
	check(d.SetGateVoltages(2, 5))
	locked("cC0:8025")
	check(d.SetVCOM(63))
	locked("cC5:3F")
	check(d.SetVCOMOffset(-32))
	locked("cC6:A0")
	check(d.SetVCOMOffset(31))
	locked("cC6:9F")
	var table [14]byte
	for i := range table {
		table[i] = byte(i)
	}
	check(d.SetGammaTable(table, table))
	locked("cE0:000102030405060708090A0B0C0D", "cE1:000102030405060708090A0B0C0D")

	for name, err := range map[string]error{
		"gamma curve": d.SetGammaCurve(1), "mode": d.SetContentAdaptive(4), "frs": d.SetFrameRate(16, 0, 0),
		"rtna": d.SetFrameRate(10, 32, 0), "diva": d.SetFrameRate(10, 16, 4), "dots": d.SetDotInversion(3),
		"vrh": d.SetPowerControl(40), "vghs": d.SetGateVoltages(8, 0), "vgls": d.SetGateVoltages(0, 8),
		"vcmp": d.SetVCOM(64), "offset high": d.SetVCOMOffset(32), "offset low": d.SetVCOMOffset(-33),
	} {
		if err == nil {
			t.Errorf("%s out of range accepted", name)
		}
	}
	if len(m.Events) != 0 {
		t.Fatalf("rejected calls sent %v", st7796sTrace(m.Events))
	}
}
