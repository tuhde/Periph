package display

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// pcf2119Mock is an in-memory fake connection.Connection for unit tests — no hardware, no bus.
// Every Write is logged to writes; Read pops queued responses (zeros when empty).
type pcf2119Mock struct {
	writes [][]byte
	reads  [][]byte
}

func (m *pcf2119Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *pcf2119Mock) Read(n int) ([]byte, error) {
	if len(m.reads) > 0 {
		r := m.reads[0]
		m.reads = m.reads[1:]
		return r, nil
	}
	return make([]byte, n), nil
}
func (m *pcf2119Mock) WriteRead(data []byte, n int) ([]byte, error) {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if len(m.reads) > 0 {
		r := m.reads[0]
		m.reads = m.reads[1:]
		return r, nil
	}
	return make([]byte, n), nil
}
func (m *pcf2119Mock) Close() error                { return nil }
func (m *pcf2119Mock) Enable()                     {}
func (m *pcf2119Mock) Disable()                    {}
func (m *pcf2119Mock) IsEnabled() bool             { return true }
func (m *pcf2119Mock) IntPin() connection.InputPin { return nil }
func (m *pcf2119Mock) EnPin() connection.OutputPin { return nil }

func (m *pcf2119Mock) last() []byte { return m.writes[len(m.writes)-1] }

func pcf2119Want(t *testing.T, m *pcf2119Mock, want []byte, label string) {
	t.Helper()
	if !bytes.Equal(m.last(), want) {
		t.Errorf("%s = % X, want % X", label, m.last(), want)
	}
}

func pcf2119I(b byte) []byte { return []byte{0x00, b} }

func pcf2119Ins(bytes ...byte) [][]byte {
	var l [][]byte
	for _, b := range bytes {
		l = append(l, []byte{0x00, b})
	}
	return l
}

func pcf2119Data(first byte, n int, fill byte) []byte {
	d := make([]byte, n+1)
	d[0] = first
	for i := 1; i <= n; i++ {
		d[i] = fill
	}
	return d
}

// pcf2119Ext is H = 1, the instructions, H = 0 for the default 2-line layout.
func pcf2119Ext(bytes ...byte) [][]byte {
	l := pcf2119Ins(0x35)
	l = append(l, pcf2119Ins(bytes...)...)
	return append(l, pcf2119Ins(0x34)...)
}

func pcf2119Equal(a, b [][]byte) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if !bytes.Equal(a[i], b[i]) {
			return false
		}
	}
	return true
}

func pcf2119Log(t *testing.T, got [][]byte, want [][]byte, label string) {
	t.Helper()
	if !pcf2119Equal(got, want) {
		t.Errorf("%s:\n got % X\nwant % X", label, got, want)
	}
}

func pcf2119New(t *testing.T, variant int, charset string, vlcd float64) (*pcf2119Mock, *PCF2119Full) {
	t.Helper()
	conn := &pcf2119Mock{}
	lcd, err := NewPCF2119Full(conn, variant, charset, vlcd)
	if err != nil {
		t.Fatal(err)
	}
	return conn, lcd
}

func TestPCF2119MinimalInitAndText(t *testing.T) {
	conn := &pcf2119Mock{}
	lcd, err := NewPCF2119Minimal(conn, 2119, "A", 0)
	if err != nil {
		t.Fatal(err)
	}
	want := pcf2119Ins(0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40)
	want = append(want, pcf2119Data(0x40, 96, 0), pcf2119Data(0x40, 32, 0))
	want = append(want, pcf2119Ins(0x01, 0x06, 0x0C)...)
	pcf2119Log(t, conn.writes, want, "init")
	if lcd.Rows() != 2 || lcd.Columns() != 16 {
		t.Errorf("size = %d x %d, want 2 x 16", lcd.Rows(), lcd.Columns())
	}

	lcd.Clear()
	pcf2119Want(t, conn, pcf2119I(0x01), "clear")
	lcd.Home()
	pcf2119Want(t, conn, pcf2119I(0x02), "home")
	lcd.SetCursor(5, 0)
	pcf2119Want(t, conn, pcf2119I(0x85), "set_cursor_row0")
	lcd.SetCursor(5, 1)
	pcf2119Want(t, conn, pcf2119I(0xC5), "set_cursor_row1")
	n := len(conn.writes)
	lcd.SetCursor(16, 0)
	lcd.SetCursor(0, 2)
	lcd.SetCursor(-1, 0)
	if len(conn.writes) != n {
		t.Errorf("out-of-range SetCursor wrote to the bus")
	}

	lcd.Write("Hi")
	pcf2119Want(t, conn, []byte{0x40, 0x48, 0x69}, "write")
	lcd.Write("aé~\x7f")
	pcf2119Want(t, conn, []byte{0x40, 0x61, 0x3F, 0x7E, 0x3F}, "write_replaces_non_ascii")
	n = len(conn.writes)
	lcd.Write("")
	if len(conn.writes) != n {
		t.Errorf("empty Write wrote to the bus")
	}
	lcd.WriteChar(0xFF)
	pcf2119Want(t, conn, []byte{0x40, 0xFF}, "write_char")
	lcd.PrintAt(2, 1, "X")
	if !bytes.Equal(conn.writes[len(conn.writes)-2], pcf2119I(0xC2)) || !bytes.Equal(conn.last(), []byte{0x40, 0x58}) {
		t.Errorf("PrintAt did not move the cursor and write")
	}
}

func TestPCF2119ConfigAndCharsets(t *testing.T) {
	for _, c := range []struct {
		vlcd float64
		code byte
	}{{5.0, 40}, {2.2, 5}, {6.5, 58}} {
		conn, _ := pcf2119New(t, 2119, "A", c.vlcd)
		if !bytes.Equal(conn.writes[9], pcf2119I(0x80|c.code)) {
			t.Errorf("vlcd %v: VA = % X, want %02X", c.vlcd, conn.writes[9], 0x80|c.code)
		}
	}
	for _, c := range []struct {
		variant int
		cs      string
		vlcd    float64
	}{{2119, "A", 2.0}, {2119, "A", 7.0}, {2119, "W", 0}, {2113, "R", 0}, {2116, "A", 0}} {
		if _, err := NewPCF2119Minimal(&pcf2119Mock{}, c.variant, c.cs, c.vlcd); err != ErrPCF2119InvalidArgument {
			t.Errorf("%v: err = %v, want ErrPCF2119InvalidArgument", c, err)
		}
	}
	// PCF2113 set E: 12 columns, ASCII offset 0x80.
	conn, lcd := pcf2119New(t, 2113, "e", 0)
	if lcd.Columns() != 12 {
		t.Errorf("PCF2113 columns = %d, want 12", lcd.Columns())
	}
	lcd.Write("A~ ")
	pcf2119Want(t, conn, []byte{0x40, 0xC1, 0xFE, 0xA0}, "charset_e_offset")

	// Set R: init and Clear use the blank 0xA0, never Clear display.
	conn, lcd = pcf2119New(t, 2119, "R", 0)
	blanks := pcf2119Data(0x40, 80, 0xA0)
	filled := false
	for _, w := range conn.writes {
		if bytes.Equal(w, pcf2119I(0x01)) {
			t.Errorf("set R init sent Clear display")
		}
		if bytes.Equal(w, blanks) {
			filled = true
		}
	}
	if !filled {
		t.Errorf("set R init did not fill the DDRAM with 0xA0")
	}
	conn.writes = nil
	lcd.Clear()
	want := pcf2119Ins(0x06, 0x80)
	want = append(want, blanks)
	want = append(want, pcf2119Ins(0x02, 0x06)...)
	pcf2119Log(t, conn.writes, want, "charset_r_clear")
}

func TestPCF2119LayoutsAndDisplayControl(t *testing.T) {
	conn, lcd := pcf2119New(t, 2119, "A", 0)
	for _, c := range []struct {
		layout     int
		fn         byte
		rows, cols int
	}{{PCF2119Layout1Line, 0x30, 1, 32}, {PCF2119Layout1LineMux9, 0x36, 1, 16}, {PCF2119Layout2Lines, 0x34, 2, 16}} {
		if err := lcd.Configure(c.layout); err != nil {
			t.Fatal(err)
		}
		pcf2119Want(t, conn, pcf2119I(c.fn), "configure")
		if lcd.Rows() != c.rows || lcd.Columns() != c.cols {
			t.Errorf("layout %d = %d x %d, want %d x %d", c.layout, lcd.Rows(), lcd.Columns(), c.rows, c.cols)
		}
	}
	if lcd.Configure(7) != ErrPCF2119InvalidArgument {
		t.Errorf("Configure(7) did not fail")
	}
	lcd.Configure(PCF2119Layout1Line)
	lcd.SetCursor(31, 0)
	pcf2119Want(t, conn, pcf2119I(0x80|31), "one_line_cursor")
	lcd.Configure(PCF2119Layout2Lines)

	steps := []struct {
		name string
		do   func()
		want byte
	}{
		{"display_off", func() { lcd.Display(false) }, 0x08},
		{"display_on", func() { lcd.Display(true) }, 0x0C},
		{"cursor_blink", func() { lcd.Cursor(true, true) }, 0x0F},
		{"cursor_off", func() { lcd.Cursor(false, false); lcd.Display(true) }, 0x0C},
		{"entry_inc", func() { lcd.SetEntryMode(true, false) }, 0x06},
		{"entry_dec_shift", func() { lcd.SetEntryMode(false, true) }, 0x05},
		{"shift_display_right", func() { lcd.SetEntryMode(true, false); lcd.ShiftDisplay(true) }, 0x1C},
		{"shift_display_left", func() { lcd.ShiftDisplay(false) }, 0x18},
		{"shift_cursor_right", func() { lcd.ShiftCursor(true) }, 0x14},
		{"shift_cursor_left", func() { lcd.ShiftCursor(false) }, 0x10},
	}
	for _, s := range steps {
		s.do()
		pcf2119Want(t, conn, pcf2119I(s.want), s.name)
	}
}

func TestPCF2119ExtendedTable(t *testing.T) {
	conn, lcd := pcf2119New(t, 2119, "A", 0)
	conn.writes = nil
	lcd.SetVlcd(5.0)
	pcf2119Log(t, conn.writes, pcf2119Ext(0x80|40), "set_vlcd")
	conn.writes = nil
	lcd.SetVlcd(0)
	pcf2119Log(t, conn.writes, pcf2119Ext(0x80), "set_vlcd_off")
	conn.writes = nil
	lcd.SetIconVlcd(4.0)
	pcf2119Log(t, conn.writes, pcf2119Ext(0xC0|27), "set_icon_vlcd")
	if lcd.SetVlcd(7.0) != ErrPCF2119InvalidArgument || lcd.SetIconVlcd(1.0) != ErrPCF2119InvalidArgument {
		t.Errorf("out-of-range VLCD accepted")
	}
	conn.writes = nil
	lcd.SetVoltageMultiplier(3)
	pcf2119Log(t, conn.writes, pcf2119Ext(0x41), "set_voltage_multiplier")
	if lcd.SetVoltageMultiplier(5) != ErrPCF2119InvalidArgument {
		t.Errorf("SetVoltageMultiplier(5) did not fail")
	}
	for level, code := range []byte{0, 2, 1, 3} {
		conn.writes = nil
		lcd.SetTemperatureCoefficient(level)
		pcf2119Log(t, conn.writes, pcf2119Ext(0x10|code), "temperature")
	}
	if lcd.SetTemperatureCoefficient(4) != ErrPCF2119InvalidArgument {
		t.Errorf("SetTemperatureCoefficient(4) did not fail")
	}
	conn.writes = nil
	lcd.SetOrientation(true, true)
	pcf2119Log(t, conn.writes, pcf2119Ext(0x07), "set_orientation")
	lcd.SetOrientation(false, false)
	conn.writes = nil
	lcd.SetScreen(true)
	pcf2119Log(t, conn.writes, pcf2119Ext(0x03), "set_screen")
}

func TestPCF2119CustomCharsAndIcons(t *testing.T) {
	heart := []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}
	conn, lcd := pcf2119New(t, 2119, "A", 0)
	lcd.SetCursor(3, 1)
	conn.writes = nil
	lcd.CreateChar(2, heart)
	want := pcf2119Ins(0x80, 0x40|16)
	want = append(want, append([]byte{0x40}, heart...))
	want = append(want, pcf2119Ins(0xC3)...)
	pcf2119Log(t, conn.writes, want, "create_char")
	conn.writes = nil
	lcd.CreateChar(9, []byte{0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF})
	want = pcf2119Ins(0xC0, 0x40|8)
	want = append(want, pcf2119Data(0x40, 8, 0x1F))
	want = append(want, pcf2119Ins(0xC3)...)
	pcf2119Log(t, conn.writes, want, "create_char_high")
	if lcd.CreateChar(16, heart) != ErrPCF2119InvalidArgument || lcd.CreateChar(0, heart[:7]) != ErrPCF2119InvalidArgument {
		t.Errorf("invalid CreateChar arguments accepted")
	}
	lcd.SetEntryMode(false, false)
	conn.writes = nil
	lcd.CreateChar(0, heart)
	if !bytes.Equal(conn.writes[0], pcf2119I(0x06)) || !bytes.Equal(conn.last(), pcf2119I(0x04)) {
		t.Errorf("CreateChar did not force increment mode and restore it")
	}
	lcd.SetEntryMode(true, false)

	// Icons: icon n is bit 4 - n % 5 of CGRAM address n / 5.
	lcd.SetCursor(0, 0)
	conn.writes = nil
	lcd.SetIcon(7, true, false)
	want = pcf2119Ins(0x80, 0x41)
	want = append(want, []byte{0x40, 0x04})
	want = append(want, pcf2119Ins(0x80)...)
	pcf2119Log(t, conn.writes, want, "set_icon")
	conn.writes = nil
	lcd.SetIcon(9, true, false)
	if !bytes.Equal(conn.writes[2], []byte{0x40, 0x05}) {
		t.Errorf("same-address icon = % X, want 40 05", conn.writes[2])
	}
	conn.writes = nil
	lcd.SetIcon(7, false, false)
	if !bytes.Equal(conn.writes[2], []byte{0x40, 0x01}) {
		t.Errorf("icon off = % X, want 40 01", conn.writes[2])
	}
	if lcd.SetIcon(160, true, false) != ErrPCF2119InvalidArgument {
		t.Errorf("SetIcon(160) did not fail")
	}
	conn.writes = nil
	lcd.SetIcon(0, true, true)
	if len(conn.writes) != 4 {
		t.Errorf("blink disabled: %d transactions, want 4 (no odd-phase write)", len(conn.writes))
	}

	// Blink on: icon control bits, then the odd-phase bytes from the icon state.
	conn.writes = nil
	lcd.SetIconMode(false, true, false)
	pcf2119Log(t, conn.writes[:3], pcf2119Ext(0x0A), "set_icon_mode_blink")
	if !bytes.Equal(conn.writes[3], pcf2119I(0x80)) || !bytes.Equal(conn.writes[4], pcf2119I(0x60)) {
		t.Errorf("odd phase address = % X % X", conn.writes[3], conn.writes[4])
	}
	odd := conn.writes[5]
	if len(odd) != 33 || odd[0] != 0x40 || odd[1] != 0x00 || odd[2] != 0x01 {
		t.Errorf("odd phase bytes = % X", odd)
	}
	conn.writes = nil
	lcd.SetIcon(1, true, true)
	if !bytes.Equal(conn.writes[2], []byte{0x40, 0x18}) || !bytes.Equal(conn.writes[6], []byte{0x40, 0x00}) {
		t.Errorf("blink-enabled icon writes = % X", conn.writes)
	}
	conn.writes = nil
	lcd.SetIconMode(true, false, true)
	pcf2119Log(t, conn.writes, pcf2119Ext(0x0D), "set_icon_mode_bits")
	lcd.SetIconMode(false, false, false)
	conn.writes = nil
	lcd.ClearIcons()
	want = pcf2119Ins(0x80, 0x40)
	want = append(want, pcf2119Data(0x40, 32, 0))
	want = append(want, pcf2119Ins(0x80)...)
	pcf2119Log(t, conn.writes, want, "clear_icons")

	conn2, lcd2 := pcf2119New(t, 2113, "A", 0)
	conn2.writes = nil
	lcd2.ClearIcons()
	if !bytes.Equal(conn2.writes[2], pcf2119Data(0x40, 24, 0)) {
		t.Errorf("PCF2113 ClearIcons = %d bytes, want 25", len(conn2.writes[2]))
	}
	if lcd2.SetIcon(120, true, false) != ErrPCF2119InvalidArgument {
		t.Errorf("PCF2113 SetIcon(120) did not fail")
	}

	lcd.WriteChars([]byte{1, 2, 3})
	pcf2119Want(t, conn, []byte{0x40, 1, 2, 3}, "write_chars")
}

func TestPCF2119ResetAndReadBusy(t *testing.T) {
	conn, lcd := pcf2119New(t, 2119, "A", 5.0)
	lcd.SetVoltageMultiplier(3)
	lcd.Configure(PCF2119Layout1Line)
	conn.writes = nil
	lcd.ResetByInstruction()
	pcf2119Log(t, conn.writes[:12], pcf2119Ins(0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41, 0x80|40, 0xC0, 0x30), "reset_by_instruction")

	conn.reads = [][]byte{{0x85}, {0x13}}
	busy, address, err := lcd.ReadBusy()
	if err != nil || !busy || address != 5 {
		t.Errorf("ReadBusy = %v %d %v, want true 5 nil", busy, address, err)
	}
	busy, address, _ = lcd.ReadBusy()
	if busy || address != 0x13 {
		t.Errorf("ReadBusy = %v %d, want false 19", busy, address)
	}
}
