package display

import (
	"errors"
	"reflect"
	"strconv"
	"strings"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

func hdFull(t *testing.T, columns, rows int, rom HD44780Rom, tall bool) (*HD44780Full, *connection.CharLcdMock) {
	t.Helper()
	m := connection.NewCharLcdMock(4, true)
	lcd, err := NewHD44780Full(m, columns, rows, rom, tall)
	if err != nil {
		t.Fatal(err)
	}
	return lcd, m
}

// hdWrites returns only the instruction and data events and clears the log.
func hdWrites(m *connection.CharLcdMock) string {
	var out []string
	for _, e := range m.Events {
		if strings.HasPrefix(e, "I ") || strings.HasPrefix(e, "D ") {
			out = append(out, strings.Replace(e, " ", "", 1))
		}
	}
	m.Events = nil
	return strings.Join(out, " ")
}

func hdExpect(t *testing.T, label, got, want string) {
	t.Helper()
	if got != want {
		t.Errorf("%s: got %q, want %q", label, got, want)
	}
}

func TestHD44780Init(t *testing.T) {
	_, m := hdFull(t, 16, 2, HD44780RomA00, false)
	want := []string{"reset", "backlight true", "I 28", "us 100", "I 08", "us 100", "I 01", "ms 10",
		"I 06", "us 100", "I 0C", "us 100"}
	if !reflect.DeepEqual(m.Events, want) {
		t.Errorf("init %q", m.Events)
	}
	first := func(bits, cols, rows int, tall bool) string {
		m := connection.NewCharLcdMock(bits, true)
		if _, err := NewHD44780Full(m, cols, rows, HD44780RomA00, tall); err != nil {
			t.Fatal(err)
		}
		return m.Events[2]
	}
	hdExpect(t, "8bit", first(8, 16, 2, false), "I 38")
	hdExpect(t, "one line", first(4, 8, 1, false), "I 20")
	hdExpect(t, "tall", first(4, 16, 1, true), "I 24")
	hdExpect(t, "tall ignored", first(4, 16, 2, true), "I 28")
	for _, bad := range [][3]int{{16, 3, 0}, {40, 4, 0}, {0, 2, 0}, {16, 2, 9}} {
		m := connection.NewCharLcdMock(4, true)
		if _, err := NewHD44780Minimal(m, bad[0], bad[1], HD44780Rom(bad[2])); !errors.Is(err, ErrHD44780InvalidArgument) || len(m.Events) != 0 {
			t.Error("geometry accepted", bad)
		}
	}
	failing := connection.NewCharLcdMock(4, true)
	failing.Err = connection.ErrMockFault
	if _, err := NewHD44780Minimal(failing, 16, 2, HD44780RomA00); !errors.Is(err, connection.ErrMockFault) {
		t.Error("bus error not surfaced")
	}
}

func TestHD44780CursorAndText(t *testing.T) {
	lcd, m := hdFull(t, 20, 4, HD44780RomA00, false)
	m.Events = nil
	for row, want := range []string{"I82", "IC2", "I96", "ID6"} {
		lcd.SetCursor(2, row)
		hdExpect(t, "row "+strconv.Itoa(row), hdWrites(m), want)
	}
	lcd.SetCursor(20, 0)
	lcd.SetCursor(0, 4)
	lcd.SetCursor(-1, 0)
	hdExpect(t, "out of range", hdWrites(m), "")
	lcd.Clear()
	lcd.Home()
	if !reflect.DeepEqual(m.Events, []string{"I 01", "ms 5", "I 02", "ms 5"}) {
		t.Errorf("clear/home %q", m.Events)
	}
	m.Events = nil
	lcd.Write("Hi")
	if !reflect.DeepEqual(m.Events, []string{"D 48", "us 100", "D 69", "us 100"}) {
		t.Errorf("write %q", m.Events)
	}
	m.Events = nil
	lcd.PrintAt(1, 1, "X")
	lcd.WriteChar(0xF4)
	hdExpect(t, "print_at", hdWrites(m), "IC1 D58 DF4")
}

func hdCodes(m *connection.CharLcdMock) []byte {
	var out []byte
	for _, w := range strings.Fields(hdWrites(m)) {
		v, _ := strconv.ParseUint(w[1:], 16, 8)
		out = append(out, byte(v))
	}
	return out
}

func TestHD44780CharacterSets(t *testing.T) {
	lcd, m := hdFull(t, 16, 2, HD44780RomA00, false)
	m.Events = nil
	lcd.Write("\x00\x07\n\x10\\~}¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█｡ﾟé")
	want := []byte{0x00, 0x07, 0x0A, 0x3F, 0x3F, 0x3F, 0x7D, 0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2,
		0xE3, 0xE4, 0xE4, 0xE5, 0xE6, 0xE8, 0xEC, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF,
		0xA1, 0xDF, 0x3F}
	if got := hdCodes(m); !reflect.DeepEqual(got, want) {
		t.Errorf("A00 % X", got)
	}
	lcd, m = hdFull(t, 16, 2, HD44780RomA02, false)
	m.Events = nil
	lcd.Write("\\~⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμµé°¨ÿ€")
	want = []byte{0x5C, 0x7E, 0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99,
		0x9A, 0x9B, 0x9C, 0x9D, 0x9E, 0xA8, 0xB8, 0xB5, 0xB5, 0xE9, 0xB0, 0x3F, 0xFF, 0x3F}
	if got := hdCodes(m); !reflect.DeepEqual(got, want) {
		t.Errorf("A02 % X", got)
	}
}

func TestHD44780DisplayControl(t *testing.T) {
	lcd, m := hdFull(t, 16, 2, HD44780RomA00, false)
	m.Events = nil
	lcd.Display(false)
	lcd.Cursor(true, true)
	lcd.Display(true)
	lcd.Cursor(true, false)
	lcd.Cursor(false, true)
	lcd.Cursor(false, false)
	hdExpect(t, "display", hdWrites(m), "I08 I0B I0F I0E I0D I0C")
	lcd.Backlight(false)
	if !reflect.DeepEqual(m.Events, []string{"backlight false"}) {
		t.Errorf("backlight %q", m.Events)
	}
	m.Events = nil
	lcd.SetEntryMode(true, true)
	lcd.SetEntryMode(false, false)
	lcd.ShiftCursor(true)
	lcd.ShiftCursor(false)
	lcd.ShiftDisplay(true)
	lcd.ShiftDisplay(false)
	hdExpect(t, "entry/shift", hdWrites(m), "I07 I04 I14 I10 I1C I18")
	lcd.SendCommand(0x02)
	lcd.SendCommand(0x80)
	lcd.SendData(0x41)
	if !reflect.DeepEqual(m.Events, []string{"I 02", "ms 5", "I 80", "us 100", "D 41", "us 100"}) {
		t.Errorf("raw %q", m.Events)
	}
}

func TestHD44780CreateChar(t *testing.T) {
	lcd, m := hdFull(t, 16, 2, HD44780RomA00, false)
	ramp := []byte{1, 2, 3, 4, 5, 6, 7, 8}
	lcd.SetCursor(3, 1)
	lcd.Write("ab")
	m.Events = nil
	lcd.CreateChar(2, []byte{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF})
	hdExpect(t, "create", hdWrites(m), "I50 D00 D0A D1F D1F D0E D04 D00 D1F IC5")
	restored := func() string {
		lcd.CreateChar(0, make([]byte, 8))
		w := strings.Fields(hdWrites(m))
		return w[len(w)-1]
	}
	lcd.ShiftCursor(false)
	hdExpect(t, "shift cursor", restored(), "IC4")
	lcd.Clear()
	hdExpect(t, "clear", restored(), "I80")
	lcd.SetDDRAMAddress(0x27)
	lcd.WriteChar(' ')
	hdExpect(t, "wrap line 0", restored(), "IC0")
	lcd.SetDDRAMAddress(0x67)
	lcd.WriteChar(' ')
	hdExpect(t, "wrap line 1", restored(), "I80")
	lcd.ShiftCursor(false)
	hdExpect(t, "wrap backward", restored(), "IE7")
	lcd.Home()
	hdExpect(t, "home", restored(), "I80")

	lcd.SetDDRAMAddress(0x05)
	lcd.SetEntryMode(false, false)
	lcd.WriteChar(' ')
	m.Events = nil
	lcd.CreateChar(1, ramp)
	hdExpect(t, "decrement", hdWrites(m), "I4F D08 D07 D06 D05 D04 D03 D02 D01 I84")
	lcd.Clear()
	m.Events = nil
	lcd.CreateChar(1, ramp)
	hdExpect(t, "increment again", strings.Fields(hdWrites(m))[0], "I48")
	if lcd.CreateChar(8, ramp) == nil || lcd.CreateChar(0, ramp[:7]) == nil {
		t.Error("invalid create_char accepted")
	}

	tall, tm := hdFull(t, 16, 1, HD44780RomA00, true)
	tm.Events = nil
	rows := []byte{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}
	tall.CreateChar(3, rows)
	hdExpect(t, "tall", hdWrites(tm), "I70 D01 D02 D03 D04 D05 D06 D07 D08 D09 D0A I80")
	if tall.CreateChar(4, rows) == nil || tall.CreateChar(0, ramp) == nil {
		t.Error("invalid tall create_char accepted")
	}
}
