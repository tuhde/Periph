package display_test

import (
	"bytes"
	"testing"
	"time"

	"github.com/tuhde/Periph/go/periph/chips/display"
	"github.com/tuhde/Periph/go/periph/connection"
)

func newST7789(t *testing.T, width, height int) (*display.ST7789Full, *connection.DisplayConnectionMock) {
	t.Helper()
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7789Full(m, width, height, -1, -1, 0, true, false)
	if err != nil {
		t.Fatal(err)
	}
	m.Events = nil
	return d, m
}

// st7789Trace renders events compactly: "c2A:00340036", "w2C", "d:...", "e".
func st7789Trace(events []connection.DisplayEvent) []string {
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

func st7789Expect(t *testing.T, m *connection.DisplayConnectionMock, want ...string) {
	t.Helper()
	got := st7789Trace(m.Events)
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

func st7789DataLen(events []connection.DisplayEvent) (n int) {
	for _, e := range events {
		if e.Kind == "data" {
			n += len(e.Data)
		}
	}
	return n
}

func TestST7789Init(t *testing.T) {
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	d, err := display.NewST7789Minimal(m, 240, 320, -1, -1, 0, true, false)
	if err != nil {
		t.Fatal(err)
	}
	got := st7789Trace(m.Events)
	want := []string{"bl:0", "reset", "delay:" + (120 * time.Millisecond).String(), "c01:", "delay:120ms", "c11:", "delay:120ms",
		"c3A:55", "c36:00", "c21:", "c13:", "c2A:000000EF", "c2B:0000013F", "w2C"}
	for i, w := range want {
		if got[i] != w {
			t.Fatalf("event %d: got %s, want %s", i, got[i], w)
		}
	}
	if st7789DataLen(m.Events) != 240*320*2 {
		t.Fatal("clear size")
	}
	tail := got[len(got)-3:]
	if tail[0] != "e" || tail[1] != "c29:" || tail[2] != "bl:1" || d.Width() != 240 || d.Height() != 320 {
		t.Fatal("tail", tail)
	}
}

func TestST7789Geometry(t *testing.T) {
	cases := []struct {
		w, h int
		want [4][4]int
	}{
		{135, 240, [4][4]int{{135, 240, 52, 40}, {240, 135, 40, 53}, {135, 240, 53, 40}, {240, 135, 40, 52}}},
		{240, 240, [4][4]int{{240, 240, 0, 0}, {240, 240, 0, 0}, {240, 240, 0, 80}, {240, 240, 80, 0}}},
		{240, 280, [4][4]int{{240, 280, 0, 20}, {280, 240, 20, 0}, {240, 280, 0, 20}, {280, 240, 20, 0}}},
	}
	for _, c := range cases {
		d, m := newST7789(t, c.w, c.h)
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
				t.Errorf("%dx%d r%d: got %v want %v", c.w, c.h, r, got, c.want[r])
			}
		}
	}
	m := connection.NewDisplayConnectionMock(connection.WireModeSimplex)
	for _, a := range [][5]int{{241, 320, -1, -1, 0}, {240, 321, -1, -1, 0}, {0, 10, -1, -1, 0}, {240, 320, 1, -1, 0}, {240, 320, -1, -1, 4}} {
		if _, err := display.NewST7789Minimal(m, a[0], a[1], a[2], a[3], a[4], true, false); err == nil {
			t.Error("accepted", a)
		}
	}
}

func TestST7789Drawing(t *testing.T) {
	d, m := newST7789(t, 135, 240)
	d.FillRect(1, 2, 3, 2, 0x1234)
	st7789Expect(t, m, "c2A:00350037", "c2B:002A002B", "w2C", "d:123412341234123412341234", "e")
	d.FillRect(135, 0, 5, 5, 0)
	d.FillRect(0, 0, 0, 5, 0)
	d.DrawPixel(-1, 0, 1)
	st7789Expect(t, m)

	bitmap := make([]byte, 24)
	for i := range bitmap {
		bitmap[i] = byte(i)
	}
	d.Blit(10, 20, 4, 3, bitmap)
	if len(m.Events) != 5 || !bytes.Equal(m.Events[3].Data, bitmap) {
		t.Fatal(st7789Trace(m.Events))
	}
	m.Events = nil
	d.Blit(133, -1, 4, 3, bitmap)
	st7789Expect(t, m, "c2A:00B900BA", "c2B:00280029", "w2C", "d:08090A0B", "d:10111213", "e")
	d.Blit16(0, 0, 2, 2, []uint16{0x0102, 0x0304, 0x0506, 0x0708})
	st7789Expect(t, m, "c2A:00340035", "c2B:00280029", "w2C", "d:0102030405060708", "e")
	if d.Blit(0, 0, 4, 3, bitmap[:22]) != display.ErrTFTArgument {
		t.Fatal("short data accepted")
	}

	d.DrawLine(9, 5, 0, 5, 1)
	if len(m.Events) != 5 {
		t.Fatal("horizontal line must be one window")
	}
	m.Events = nil
	d.DrawLine(0, 0, 3, 3, 1)
	if len(m.Events) != 20 || st7789DataLen(m.Events) != 8 {
		t.Fatal("diagonal")
	}
	m.Events = nil
	d.DrawRect(0, 0, 4, 3, 1, false)
	if st7789DataLen(m.Events) != 20 {
		t.Fatal("outline")
	}
	m.Events = nil

	d.BeginPixels(1, 1, 2, 2)
	d.WritePixels([]byte{0, 1, 0, 2})
	d.WritePixels16([]uint16{3, 4})
	d.EndPixels()
	st7789Expect(t, m, "c2A:00350036", "c2B:0029002A", "w2C", "d:00010002", "d:00030004", "e")
	if d.BeginPixels(0, 0, 136, 1) == nil || d.BeginPixels(-1, 0, 2, 2) == nil {
		t.Fatal("window outside accepted")
	}
}

func TestST7789Full(t *testing.T) {
	d, m := newST7789(t, 240, 280)
	d.SetScrollArea(10, 30)
	d.Scroll(5)
	d.Scroll(-1)
	d.ScrollOff()
	d.SetPartialArea(0, 99)
	d.PartialOff()
	st7789Expect(t, m, "c33:001E00F00032", "c37:0023", "c37:010D", "c13:", "c37:0000", "c30:00140077", "c12:", "c13:")
	if d.SetScrollArea(200, 80) == nil || d.SetPartialArea(0, 280) == nil {
		t.Fatal("range")
	}

	d.SetColorOrder(true)
	d.SetRotation(3)
	d.SetInversion(false)
	d.SetIdle(true)
	d.SetTearing(true, true)
	d.SetTearing(false, false)
	d.SetGammaCurve(4)
	st7789Expect(t, m, "c36:08", "c36:A8", "c20:", "c39:", "c35:01", "c34:", "c26:08")
	if d.Scroll(1) == nil || d.SetScrollArea(0, 0) == nil || d.SetRotation(4) == nil || d.SetGammaCurve(5) == nil {
		t.Fatal("argument accepted")
	}
	d.Sleep()
	d.Wake()
	st7789Expect(t, m, "bl:0", "c28:", "c10:", "delay:5ms", "c11:", "delay:120ms", "c29:", "bl:1")
	if _, err := d.ReadID(); err == nil {
		t.Fatal("read in simplex mode")
	}
	m.WireMode = connection.WireModeHalfDuplexPin
	m.QueueRead(0x85, 0x85, 0x52)
	if id, err := d.ReadID(); err != nil || id != [3]byte{0x85, 0x85, 0x52} {
		t.Fatal(id, err)
	}
	m.Events = nil

	d.SetBrightness(200)
	d.SetContentAdaptive(3, 3)
	d.SetContentAdaptive(2, -1)
	d.SetFrameRate(31, true)
	d.SetPorch(12, 13)
	d.SetGateVoltage(3, 5)
	d.SetVCOM(32)
	d.SetVRH(11)
	d.SetVDV(32)
	d.SetPowerControl(2, 2, 1)
	st7789Expect(t, m, "c51:C8", "c53:24", "c55:B3", "c55:02", "cC6:FF", "cB2:0C0D003333", "cB7:35", "cBB:20",
		"cC2:01FF", "cC3:0B", "cC2:01FF", "cC4:20", "cD0:A4A1")
	table := [14]byte{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13}
	d.SetGammaTable(table, table)
	st7789Expect(t, m, "cE0:000102030405060708090A0B0C0D", "cE1:000102030405060708090A0B0C0D")
	for i, err := range []error{d.SetContentAdaptive(4, -1), d.SetContentAdaptive(1, 2), d.SetFrameRate(32, false), d.SetPorch(0, 1),
		d.SetGateVoltage(8, 0), d.SetVCOM(64), d.SetVRH(40), d.SetVDV(64), d.SetPowerControl(3, 0, 0)} {
		if err == nil {
			t.Error("out of range accepted", i)
		}
	}
	st7789Expect(t, m)
}
