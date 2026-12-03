package display

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

type pcf8566Mock struct{ writes [][]byte }

func (m *pcf8566Mock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *pcf8566Mock) Read(n int) ([]byte, error)                   { return make([]byte, n), nil }
func (m *pcf8566Mock) WriteRead(data []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *pcf8566Mock) Close() error                                 { return nil }
func (m *pcf8566Mock) Enable()                                      {}
func (m *pcf8566Mock) Disable()                                     {}
func (m *pcf8566Mock) IsEnabled() bool                              { return true }
func (m *pcf8566Mock) IntPin() connection.InputPin                  { return nil }
func (m *pcf8566Mock) EnPin() connection.OutputPin                  { return nil }

func (m *pcf8566Mock) last() []byte { return m.writes[len(m.writes)-1] }

func pcf8566Zeros(n int) []byte { return make([]byte, n) }

func pcf8566Expect(t *testing.T, label string, got, want []byte) {
	t.Helper()
	if !bytes.Equal(got, want) {
		t.Errorf("%s: got % X, want % X", label, got, want)
	}
}

func TestPCF8566Minimal(t *testing.T) {
	m := &pcf8566Mock{}
	lcd, err := NewPCF8566Minimal(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 1 {
		t.Fatalf("init: %d transactions, want 1", len(m.writes))
	}
	pcf8566Expect(t, "init", m.writes[0], append([]byte{0xC8, 0x00}, pcf8566Zeros(12)...))

	_ = lcd.Clear()
	pcf8566Expect(t, "clear", m.last(), append([]byte{0x00}, pcf8566Zeros(12)...))
	_ = lcd.WriteRaw(5, []byte{0xAB, 0xCD})
	pcf8566Expect(t, "write_raw", m.last(), []byte{0x05, 0xAB, 0xCD})
	_ = lcd.WriteRaw(23, []byte{0x01})
	pcf8566Expect(t, "write_raw_last", m.last(), []byte{0x17, 0x01})
	n := len(m.writes)
	if err := lcd.WriteRaw(3, nil); err != nil || len(m.writes) != n {
		t.Error("write_raw empty should be a no-op")
	}
	if lcd.WriteRaw(24, []byte{1}) != ErrPCF8566Address {
		t.Error("write_raw 24 should fail")
	}
	_ = lcd.SetDigit7seg(3, PCF8566SevenSeg[7])
	pcf8566Expect(t, "set_digit_7seg", m.last(), []byte{0x06, 0xE0})
	_ = lcd.SetDigit7seg(11, PCF8566SevenSeg[8]|PCF8566SegDP)
	pcf8566Expect(t, "set_digit_7seg_dp", m.last(), []byte{0x16, 0xFF})
	if lcd.SetDigit7seg(12, 0) != ErrPCF8566Position {
		t.Error("set_digit_7seg 12 should fail")
	}
}

func TestPCF8566Full(t *testing.T) {
	m := &pcf8566Mock{}
	lcd, err := NewPCF8566Full(m)
	if err != nil {
		t.Fatal(err)
	}
	pcf8566Expect(t, "init", m.writes[0], append([]byte{0xC8, 0x00}, pcf8566Zeros(12)...))
	if lcd.ColumnsPerByte() != 2 {
		t.Error("columns per byte default")
	}
	_ = lcd.Disable()
	pcf8566Expect(t, "disable", m.last(), []byte{0x40})
	_ = lcd.Enable()
	pcf8566Expect(t, "enable", m.last(), []byte{0x48})

	cases := []struct {
		bp, bias, mode uint8
		cpb            uint8
		clear          int
	}{
		{1, PCF8566Bias1_2, 0x4D, 8, 3},
		{2, PCF8566Bias1_3, 0x4A, 4, 6},
		{3, PCF8566Bias1_3, 0x4B, 3, 8},
		{4, PCF8566Bias1_3, 0x48, 2, 12},
	}
	for _, c := range cases {
		_ = lcd.SetMode(c.bp, c.bias)
		pcf8566Expect(t, "set_mode", m.last(), []byte{c.mode})
		if lcd.ColumnsPerByte() != c.cpb {
			t.Errorf("columns per byte for %d backplanes: %d", c.bp, lcd.ColumnsPerByte())
		}
		_ = lcd.Clear()
		pcf8566Expect(t, "clear", m.last(), append([]byte{0x00}, pcf8566Zeros(c.clear)...))
	}
	if lcd.SetMode(5, 0) != ErrPCF8566Backplanes || lcd.SetMode(4, 2) != ErrPCF8566Bias {
		t.Error("set_mode range checks")
	}

	_ = lcd.SetPowerSaving(true)
	pcf8566Expect(t, "power_saving_on", m.last(), []byte{0x58})
	_ = lcd.SetMode(2, 1)
	pcf8566Expect(t, "set_mode_keeps_lp", m.last(), []byte{0x5E})
	_ = lcd.Disable()
	pcf8566Expect(t, "disable_keeps_lp", m.last(), []byte{0x56})
	_ = lcd.Enable()
	_ = lcd.SetPowerSaving(false)
	pcf8566Expect(t, "power_saving_off", m.last(), []byte{0x4E})

	_ = lcd.SetBlink(PCF8566Blink1Hz, false)
	pcf8566Expect(t, "blink", m.last(), []byte{0x72})
	_ = lcd.SetBlink(PCF8566Blink0_5Hz, true)
	pcf8566Expect(t, "blink_alternate", m.last(), []byte{0x77})
	if lcd.SetBlink(4, false) != ErrPCF8566Frequency {
		t.Error("blink range check")
	}
	_ = lcd.SetBank(1, 0)
	pcf8566Expect(t, "bank_1_0", m.last(), []byte{0x7A})
	_ = lcd.SetBank(0, 1)
	pcf8566Expect(t, "bank_0_1", m.last(), []byte{0x79})
	if lcd.SetBank(2, 0) != ErrPCF8566Bank {
		t.Error("bank range check")
	}
	_ = lcd.DeviceSelect(5)
	pcf8566Expect(t, "device_select", m.last(), []byte{0x65})
	if lcd.DeviceSelect(8) != ErrPCF8566Subaddress {
		t.Error("device select range check")
	}
}
