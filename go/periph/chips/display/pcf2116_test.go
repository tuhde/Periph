package display

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// pcf2116Mock is an in-memory fake connection.Connection for unit tests — no hardware, no bus.
// Every Write is logged to writes; Read pops queued responses (zeros when empty).
type pcf2116Mock struct {
	writes [][]byte
	reads  [][]byte
}

func (m *pcf2116Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *pcf2116Mock) Read(n int) ([]byte, error) {
	if len(m.reads) > 0 {
		r := m.reads[0]
		m.reads = m.reads[1:]
		return r, nil
	}
	return make([]byte, n), nil
}
func (m *pcf2116Mock) WriteRead(data []byte, n int) ([]byte, error) {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return make([]byte, n), nil
}
func (m *pcf2116Mock) Close() error                { return nil }
func (m *pcf2116Mock) Enable()                     {}
func (m *pcf2116Mock) Disable()                    {}
func (m *pcf2116Mock) IsEnabled() bool             { return true }
func (m *pcf2116Mock) IntPin() connection.InputPin { return nil }
func (m *pcf2116Mock) EnPin() connection.OutputPin { return nil }

func (m *pcf2116Mock) last() []byte { return m.writes[len(m.writes)-1] }

func pcf2116Want(t *testing.T, m *pcf2116Mock, want []byte, label string) {
	t.Helper()
	if !bytes.Equal(m.last(), want) {
		t.Errorf("%s = % X, want % X", label, m.last(), want)
	}
}

func pcf2116I(b byte) []byte { return []byte{0x00, b} }

func TestPCF2116MinimalInitAndText(t *testing.T) {
	conn := &pcf2116Mock{}
	lcd, err := NewPCF2116Minimal(conn)
	if err != nil {
		t.Fatal(err)
	}
	want := [][]byte{pcf2116I(0x28), pcf2116I(0x0C), pcf2116I(0x01), pcf2116I(0x06)}
	if len(conn.writes) != 4 {
		t.Fatalf("init wrote %d transactions, want 4", len(conn.writes))
	}
	for i, w := range want {
		if !bytes.Equal(conn.writes[i], w) {
			t.Errorf("init[%d] = % X, want % X", i, conn.writes[i], w)
		}
	}

	lcd.Clear()
	pcf2116Want(t, conn, pcf2116I(0x01), "clear")
	lcd.Home()
	pcf2116Want(t, conn, pcf2116I(0x02), "home")
	lcd.SetCursor(5, 0)
	pcf2116Want(t, conn, pcf2116I(0x85), "set_cursor_row0")
	lcd.SetCursor(5, 1)
	pcf2116Want(t, conn, pcf2116I(0xC5), "set_cursor_row1")
	n := len(conn.writes)
	lcd.SetCursor(24, 0)
	lcd.SetCursor(0, 2)
	lcd.SetCursor(-1, 0)
	if len(conn.writes) != n {
		t.Errorf("out-of-range SetCursor wrote to the bus")
	}

	lcd.Write("Hi")
	pcf2116Want(t, conn, []byte{0x40, 0x48, 0x69}, "write")
	lcd.Write("aé~\x7f")
	pcf2116Want(t, conn, []byte{0x40, 0x61, 0x3F, 0x7E, 0x3F}, "write_replaces_non_ascii")
	n = len(conn.writes)
	lcd.Write("")
	if len(conn.writes) != n {
		t.Errorf("empty Write wrote to the bus")
	}
	lcd.WriteChar(0xFF)
	pcf2116Want(t, conn, []byte{0x40, 0xFF}, "write_char")
	lcd.PrintAt(2, 1, "X")
	if !bytes.Equal(conn.writes[len(conn.writes)-2], pcf2116I(0xC2)) {
		t.Errorf("print_at cursor = % X", conn.writes[len(conn.writes)-2])
	}
	pcf2116Want(t, conn, []byte{0x40, 0x58}, "print_at_text")
}

func TestPCF2116FullLayoutsAndDisplayControl(t *testing.T) {
	conn := &pcf2116Mock{}
	lcd, err := NewPCF2116Full(conn, PCF2116Layout2x24, false)
	if err != nil {
		t.Fatal(err)
	}
	for _, c := range []struct {
		layout        int
		fn            byte
		lines, column int
	}{
		{PCF2116Layout1x24, 0x20, 1, 24},
		{PCF2116Layout2x12, 0x20, 2, 12},
		{PCF2116Layout2x24, 0x28, 2, 24},
		{PCF2116Layout4x12, 0x2C, 4, 12},
	} {
		if err := lcd.Configure(c.layout, false); err != nil {
			t.Fatal(err)
		}
		pcf2116Want(t, conn, pcf2116I(c.fn), "configure")
		if lcd.Lines() != c.lines || lcd.Columns() != c.column {
			t.Errorf("layout %d: %d x %d, want %d x %d", c.layout, lcd.Lines(), lcd.Columns(), c.lines, c.column)
		}
	}
	lcd.Configure(PCF2116Layout2x24, true)
	pcf2116Want(t, conn, pcf2116I(0x2A), "configure_generator")
	n := len(conn.writes)
	if lcd.Configure(7, false) != ErrPCF2116InvalidArgument || len(conn.writes) != n {
		t.Errorf("invalid layout accepted")
	}
	c4 := &pcf2116Mock{}
	if _, err := NewPCF2116Full(c4, PCF2116Layout4x12, true); err != nil || !bytes.Equal(c4.writes[0], pcf2116I(0x2E)) {
		t.Errorf("init with layout: % X, %v", c4.writes, err)
	}
	if _, err := NewPCF2116Full(&pcf2116Mock{}, 9, false); err != ErrPCF2116InvalidArgument {
		t.Errorf("invalid layout in constructor: %v", err)
	}

	lcd.Configure(PCF2116Layout4x12, false)
	for row, base := range []byte{0x00, 0x20, 0x40, 0x60} {
		lcd.SetCursor(3, row)
		pcf2116Want(t, conn, pcf2116I(0x80|(base+3)), "four_line_row")
	}
	n = len(conn.writes)
	lcd.SetCursor(12, 0)
	lcd.SetCursor(0, 4)
	if len(conn.writes) != n {
		t.Errorf("out-of-range four-line SetCursor wrote to the bus")
	}
	lcd.Configure(PCF2116Layout1x24, false)
	lcd.SetCursor(23, 0)
	pcf2116Want(t, conn, pcf2116I(0x80|23), "one_line_cursor")
	lcd.Configure(PCF2116Layout2x24, false)

	steps := []struct {
		name string
		do   func() error
		want byte
	}{
		{"display_off", func() error { return lcd.Display(false) }, 0x08},
		{"display_on", func() error { return lcd.Display(true) }, 0x0C},
		{"cursor_blink", func() error { return lcd.Cursor(true, true) }, 0x0F},
		{"cursor_only", func() error { return lcd.Cursor(true, false) }, 0x0E},
		{"display_off_keeps_cursor", func() error { return lcd.Display(false) }, 0x0A},
		{"cursor_off", func() error { return lcd.Cursor(false, false) }, 0x08},
		{"display_on_again", func() error { return lcd.Display(true) }, 0x0C},
		{"entry_inc", func() error { return lcd.SetEntryMode(true, false) }, 0x06},
		{"entry_dec_shift", func() error { return lcd.SetEntryMode(false, true) }, 0x05},
		{"shift_display_right", func() error { return lcd.ShiftDisplay(true) }, 0x1C},
		{"shift_display_left", func() error { return lcd.ShiftDisplay(false) }, 0x18},
		{"shift_cursor_right", func() error { return lcd.ShiftCursor(true) }, 0x14},
		{"shift_cursor_left", func() error { return lcd.ShiftCursor(false) }, 0x10},
	}
	for _, s := range steps {
		if err := s.do(); err != nil {
			t.Fatal(err)
		}
		pcf2116Want(t, conn, pcf2116I(s.want), s.name)
	}
}

func TestPCF2116CreateChar(t *testing.T) {
	conn := &pcf2116Mock{}
	lcd, _ := NewPCF2116Full(conn, PCF2116Layout2x24, false)
	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	if err := lcd.CreateChar(2, heart); err != nil {
		t.Fatal(err)
	}
	w := conn.writes
	if !bytes.Equal(w[len(w)-3], pcf2116I(0x40|16)) {
		t.Errorf("set CGRAM address = % X", w[len(w)-3])
	}
	if !bytes.Equal(w[len(w)-2], append([]byte{0x40}, heart...)) {
		t.Errorf("data = % X", w[len(w)-2])
	}
	if !bytes.Equal(w[len(w)-1], pcf2116I(0x80)) {
		t.Errorf("restore DDRAM = % X", w[len(w)-1])
	}
	solid := bytes.Repeat([]byte{0xFF}, 8)
	if err := lcd.CreateChar(9, solid); err != nil {
		t.Fatal(err)
	}
	w = conn.writes
	if !bytes.Equal(w[len(w)-3], pcf2116I(0x40)) {
		t.Errorf("high index CGRAM address = % X", w[len(w)-3])
	}
	d := w[len(w)-2]
	if len(d) != 81 || d[0] != 0x40 || !bytes.Equal(d[17:25], heart) || !bytes.Equal(d[73:], bytes.Repeat([]byte{0x1F}, 8)) {
		t.Errorf("high index data = % X", d)
	}
	n := len(conn.writes)
	if lcd.CreateChar(16, heart) != ErrPCF2116InvalidArgument || lcd.CreateChar(0, heart[:7]) != ErrPCF2116InvalidArgument ||
		len(conn.writes) != n {
		t.Errorf("invalid CreateChar accepted")
	}
	lcd.WriteChars([]byte{1, 2, 3})
	pcf2116Want(t, conn, []byte{0x40, 1, 2, 3}, "write_chars")
}

func TestPCF2116ResetAndReadBusy(t *testing.T) {
	conn := &pcf2116Mock{}
	lcd, _ := NewPCF2116Full(conn, PCF2116Layout2x24, false)
	conn.writes = nil
	if err := lcd.ResetByInstruction(); err != nil {
		t.Fatal(err)
	}
	want := [][]byte{pcf2116I(0x30), pcf2116I(0x30), pcf2116I(0x30), pcf2116I(0x28), pcf2116I(0x0C), pcf2116I(0x01), pcf2116I(0x06)}
	if len(conn.writes) != len(want) {
		t.Fatalf("reset wrote %d transactions, want %d", len(conn.writes), len(want))
	}
	for i, w := range want {
		if !bytes.Equal(conn.writes[i], w) {
			t.Errorf("reset[%d] = % X, want % X", i, conn.writes[i], w)
		}
	}

	conn.reads = [][]byte{{0x85}, {0x13}}
	busy, addr, err := lcd.ReadBusy()
	if err != nil || !busy || addr != 5 {
		t.Errorf("ReadBusy = %v %d %v", busy, addr, err)
	}
	pcf2116Want(t, conn, []byte{0x20}, "read_busy_control_byte")
	busy, addr, err = lcd.ReadBusy()
	if err != nil || busy || addr != 0x13 {
		t.Errorf("ReadBusy idle = %v %d %v", busy, addr, err)
	}
}
