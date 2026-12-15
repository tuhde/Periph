package display

import (
	"strings"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// st7032Trace formats the events from index `from`: R reset, I<hh> instruction,
// D<hh> data byte, d<ms> millisecond delay, u<us> microsecond delay.
func st7032Trace(m *connection.CharLcdMock, from int) string {
	var out []string
	for _, e := range m.Events[from:] {
		switch {
		case e == "reset":
			out = append(out, "R")
		case strings.HasPrefix(e, "I ") || strings.HasPrefix(e, "D "):
			out = append(out, strings.Replace(e, " ", "", 1))
		case strings.HasPrefix(e, "ms "):
			out = append(out, "d"+strings.TrimPrefix(e, "ms "))
		case strings.HasPrefix(e, "us "):
			out = append(out, "u"+strings.TrimPrefix(e, "us "))
		default:
			out = append(out, "?")
		}
	}
	return strings.Join(out, " ")
}

const st7032Tail = " d200 I38 u30 I0C u30 I01 ms2 I06 u30"

func st7032Want(s string) string { return strings.ReplaceAll(s, "ms2", "d2") }

func newST7032FullT(t *testing.T, lines, columns int, supply ST7032Supply, contrast int) (*ST7032Full, *connection.CharLcdMock) {
	t.Helper()
	m := connection.NewCharLcdMock(8, false)
	d, err := NewST7032Full(m, lines, columns, supply, contrast)
	if err != nil {
		t.Fatal(err)
	}
	return d, m
}

func expectST7032(t *testing.T, label string, m *connection.CharLcdMock, from int, want string) {
	t.Helper()
	if got := st7032Trace(m, from); got != st7032Want(want) {
		t.Errorf("%s: got %q, want %q", label, got, st7032Want(want))
	}
}

func TestST7032InitAndPresets(t *testing.T) {
	m := connection.NewCharLcdMock(8, false)
	d, err := NewST7032Minimal(m)
	if err != nil {
		t.Fatal(err)
	}
	expectST7032(t, "3v3", m, 0, "R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30"+st7032Tail)
	if d.Columns() != 16 || d.Rows() != 2 {
		t.Errorf("geometry %dx%d", d.Columns(), d.Rows())
	}
	cases := []struct {
		lines, columns int
		supply         ST7032Supply
		contrast       int
		want           string
		label          string
	}{
		{2, 16, ST7032Supply5V, -1, "R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30" + st7032Tail, "5v"},
		{1, 8, ST7032Supply3V3, -1, "R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30 d200 I30 u30 I0C u30 I01 ms2 I06 u30", "1 line 3v3"},
		{1, 16, ST7032Supply5V, -1, "R I31 u30 I14 u30 I79 u30 I50 u30 I6C u30 d200 I30 u30 I0C u30 I01 ms2 I06 u30", "1 line 5v"},
		{2, 16, ST7032Supply3V3, 0x2A, "R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30" + st7032Tail, "contrast override"},
	}
	for _, c := range cases {
		_, m := newST7032FullT(t, c.lines, c.columns, c.supply, c.contrast)
		expectST7032(t, c.label, m, 0, c.want)
	}
	for _, bad := range [][3]int{{3, 16, 0}, {2, 20, 0}, {2, 16, 7}} {
		if _, err := NewST7032Full(connection.NewCharLcdMock(8, false), bad[0], bad[1], ST7032Supply(bad[2]), -1); err != ErrST7032InvalidArgument {
			t.Errorf("%v: err %v", bad, err)
		}
	}
}

func TestST7032Minimal(t *testing.T) {
	m := connection.NewCharLcdMock(8, false)
	d, _ := NewST7032Minimal(m)
	step := func(label, want string, f func()) {
		t.Helper()
		n := len(m.Events)
		f()
		expectST7032(t, label, m, n, want)
	}
	step("clear", "I01 d2", func() { _ = d.Clear() })
	step("home", "I02 d2", func() { _ = d.Home() })
	step("cursor row1 col3", "IC3 u30", func() { _ = d.SetCursor(3, 1) })
	step("cursor origin", "I80 u30", func() { _ = d.SetCursor(0, 0) })
	step("cursor out of range", "", func() { _ = d.SetCursor(16, 0); _ = d.SetCursor(0, 2); _ = d.SetCursor(-1, 0) })
	step("write", "D48 u30 D69 u30", func() { _ = d.Write("Hi") })
	step("write non-ASCII", "D61 u30 D3F u30 D7A u30 D3F u30", func() { _ = d.Write("aäz~") })
	step("write_char", "D05 u30", func() { _ = d.WriteChar(5) })
	step("print_at", "IC2 u30 D78 u30", func() { _ = d.PrintAt(2, 1, "x") })
}

func TestST7032Full(t *testing.T) {
	d, m := newST7032FullT(t, 2, 16, ST7032Supply3V3, -1)
	step := func(label, want string, f func()) {
		t.Helper()
		n := len(m.Events)
		f()
		expectST7032(t, label, m, n, want)
	}
	step("display off", "I08 u30", func() { _ = d.Display(false) })
	step("display on", "I0C u30", func() { _ = d.Display(true) })
	step("cursor+blink", "I0E u30 I0F u30", func() { _ = d.Cursor(true, true) })
	step("cursor off", "I0D u30 I0C u30", func() { _ = d.Cursor(false, false) })
	step("entry dec shift", "I05 u30", func() { _ = d.SetEntryMode(false, true) })
	step("entry inc", "I06 u30", func() { _ = d.SetEntryMode(true, false) })
	step("shift cursor", "I14 u30 I10 u30", func() { _ = d.ShiftCursor(true); _ = d.ShiftCursor(false) })
	step("shift display", "I1C u30 I18 u30", func() { _ = d.ShiftDisplay(true); _ = d.ShiftDisplay(false) })
	step("return home", "I02 d2", func() { _ = d.ReturnHome() })
	step("ddram", "IC5 u30", func() { _ = d.SetDDRAMAddress(0x45) })
	step("raw", "I1F u30 I02 d2 D41 u30", func() { _ = d.SendCommand(0x1F); _ = d.SendCommand(0x02); _ = d.SendData(0x41) })

	step("contrast 0x2D", "I39 u30 I56 u30 I7D u30 I38 u30", func() { _ = d.SetContrast(0x2D) })
	step("booster off", "I39 u30 I52 u30 I38 u30", func() { _ = d.SetBooster(false) })
	step("booster on", "I39 u30 I56 u30 I38 u30", func() { _ = d.SetBooster(true) })
	step("follower on 3", "I39 u30 I6B u30 I38 u30", func() { _ = d.SetFollower(true, 3) })
	step("follower off 7", "I39 u30 I67 u30 I38 u30", func() { _ = d.SetFollower(false, 7) })
	step("bias 1/4 keeps F", "I39 u30 I1C u30 I38 u30", func() { _ = d.SetBias(true) })
	step("osc 7 keeps BS", "I39 u30 I1F u30 I38 u30", func() { _ = d.SetOscFrequency(7) })
	step("bias 1/5 keeps F", "I39 u30 I17 u30 I38 u30", func() { _ = d.SetBias(false) })
	step("icon on", "I39 u30 I5E u30 I38 u30", func() { _ = d.Icon(true) })
	step("write icon", "I39 u30 I43 u30 D15 u30 I38 u30 IC6 u30", func() { _ = d.WriteIcon(3, 0x15) })

	_ = d.SetCursor(5, 1)
	glyph := [8]uint8{0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10}
	step("create_char", "I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30",
		func() { _ = d.CreateChar(2, glyph) })
	n := len(m.Events)
	_ = d.CreateChar(9, glyph)
	if got := st7032Trace(m, n); !strings.HasPrefix(got, "I48 u30") {
		t.Errorf("index masked: %q", got)
	}
	step("double height on", "I34 u30 I80 u30", func() { _ = d.SetDoubleHeight(true) })
	step("double height row 1 ignored", "", func() { _ = d.SetCursor(0, 1) })
	n = len(m.Events)
	_ = d.SetContrast(0x28)
	if got := st7032Trace(m, n); !strings.HasPrefix(got, "I35 u30") {
		t.Errorf("double height kept in table switch: %q", got)
	}
	step("double height off", "I38 u30 I80 u30", func() { _ = d.SetDoubleHeight(false) })

	one, m1 := newST7032FullT(t, 1, 8, ST7032Supply3V3, -1)
	n = len(m1.Events)
	_ = one.SetDoubleHeight(true)
	expectST7032(t, "1 line double on", m1, n, "I34 u30 I80 u30")
	n = len(m1.Events)
	_ = one.SetDoubleHeight(false)
	expectST7032(t, "1 line double off", m1, n, "I30 u30 I80 u30")
}
