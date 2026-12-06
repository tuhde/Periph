package display

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

type pcf8577cMock struct{ writes [][]byte }

func (m *pcf8577cMock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	return nil
}
func (m *pcf8577cMock) Read(n int) ([]byte, error)                   { return make([]byte, n), nil }
func (m *pcf8577cMock) WriteRead(data []byte, n int) ([]byte, error) { return make([]byte, n), nil }
func (m *pcf8577cMock) Close() error                                 { return nil }
func (m *pcf8577cMock) Enable()                                      {}
func (m *pcf8577cMock) Disable()                                     {}
func (m *pcf8577cMock) IsEnabled() bool                              { return true }
func (m *pcf8577cMock) IntPin() connection.InputPin                  { return nil }
func (m *pcf8577cMock) EnPin() connection.OutputPin                  { return nil }

func (m *pcf8577cMock) last() []byte { return m.writes[len(m.writes)-1] }

func pcf8577cZeros(n int) []byte { return make([]byte, n) }

func pcf8577cExpect(t *testing.T, label string, got, want []byte) {
	t.Helper()
	if !bytes.Equal(got, want) {
		t.Errorf("%s: got % X, want % X", label, got, want)
	}
}

func TestPCF8577CMinimal(t *testing.T) {
	m := &pcf8577cMock{}
	lcd, err := NewPCF8577CMinimal(m)
	if err != nil {
		t.Fatal(err)
	}
	if len(m.writes) != 1 {
		t.Fatalf("init: %d transactions, want 1", len(m.writes))
	}
	pcf8577cExpect(t, "init", m.writes[0], []byte{0x00, 0, 0, 0, 0})
	if PCF8577CI2CAddress != 0x3A {
		t.Errorf("address 0x%02X", PCF8577CI2CAddress)
	}

	_ = lcd.WriteSegments(0x80000001)
	pcf8577cExpect(t, "write_segments", m.last(), []byte{0x00, 0x01, 0, 0, 0x80})
	_ = lcd.WriteSegments(0x04030201)
	pcf8577cExpect(t, "byte order", m.last(), []byte{0x00, 1, 2, 3, 4})
	_ = lcd.Clear()
	pcf8577cExpect(t, "clear", m.last(), []byte{0x00, 0, 0, 0, 0})
	_ = lcd.SetSegment(1, true)
	pcf8577cExpect(t, "set 1", m.last(), []byte{0x00, 0x01, 0, 0, 0})
	_ = lcd.SetSegment(32, true)
	pcf8577cExpect(t, "set 32", m.last(), []byte{0x00, 0x01, 0, 0, 0x80})
	_ = lcd.SetSegment(9, true)
	pcf8577cExpect(t, "set 9", m.last(), []byte{0x00, 0x01, 0x01, 0, 0x80})
	_ = lcd.SetSegment(1, false)
	pcf8577cExpect(t, "clear 1", m.last(), []byte{0x00, 0x00, 0x01, 0, 0x80})
	if err := lcd.SetSegment(0, true); err != ErrPCF8577CSegment {
		t.Errorf("segment 0: %v", err)
	}
	if err := lcd.SetSegment(33, true); err != ErrPCF8577CSegment {
		t.Errorf("segment 33: %v", err)
	}
	_ = lcd.WriteRaw([]byte{0xAA})
	pcf8577cExpect(t, "raw 1", m.last(), []byte{0x00, 0xAA})
	_ = lcd.SetSegment(2, true)
	pcf8577cExpect(t, "raw shadow", m.last(), []byte{0x00, 0xAA, 0x01, 0, 0x80})
	_ = lcd.WriteRaw([]byte{1, 2, 3, 4})
	pcf8577cExpect(t, "raw 4", m.last(), []byte{0x00, 1, 2, 3, 4})
	if err := lcd.WriteRaw(nil); err != ErrPCF8577CData {
		t.Errorf("empty raw: %v", err)
	}
	if err := lcd.WriteRaw(make([]byte, 5)); err != ErrPCF8577CData {
		t.Errorf("5-byte raw: %v", err)
	}
}

func TestPCF8577CFullDirect(t *testing.T) {
	m := &pcf8577cMock{}
	lcd, _ := NewPCF8577CFull(m)
	pcf8577cExpect(t, "init", m.writes[0], []byte{0x00, 0, 0, 0, 0})
	_ = lcd.WriteBank(1, 0x0000FF00)
	pcf8577cExpect(t, "bank B", m.last(), []byte{0x01, 0x00, 0xFF, 0, 0})
	_ = lcd.WriteBank(0, 0x01020304)
	pcf8577cExpect(t, "bank A", m.last(), []byte{0x00, 4, 3, 2, 1})
	if err := lcd.WriteBank(2, 0); err != ErrPCF8577CBank {
		t.Errorf("bank 2: %v", err)
	}
	n := len(m.writes)
	_ = lcd.ShowBank(1)
	pcf8577cExpect(t, "show B", m.last(), []byte{0x40})
	if len(m.writes) != n+1 {
		t.Error("show_bank must be one control-only transaction")
	}
	_ = lcd.WriteBank(0, 0x11)
	pcf8577cExpect(t, "bank A while B shown", m.last(), []byte{0x40, 0x11, 0, 0, 0})
	_ = lcd.WriteBank(1, 0x22)
	pcf8577cExpect(t, "bank B while B shown", m.last(), []byte{0x41, 0x22, 0, 0, 0})
	_ = lcd.SetSegment(1, true)
	pcf8577cExpect(t, "set_segment on displayed bank", m.last(), []byte{0x41, 0x23, 0, 0, 0})
	_ = lcd.ShowBank(0)
	pcf8577cExpect(t, "show A", m.last(), []byte{0x00})
	if err := lcd.ShowBank(2); err != ErrPCF8577CBank {
		t.Errorf("show 2: %v", err)
	}

	n = len(m.writes)
	_ = lcd.SetSubaddress(5)
	if len(m.writes) != n {
		t.Error("SetSubaddress made bus access")
	}
	_ = lcd.WriteSegments(1)
	pcf8577cExpect(t, "subaddress", m.last(), []byte{0x28, 1, 0, 0, 0})
	_ = lcd.ShowBank(1)
	pcf8577cExpect(t, "subaddress + bank", m.last(), []byte{0x68})
	if err := lcd.SetSubaddress(8); err != ErrPCF8577CSubaddress {
		t.Errorf("subaddress 8: %v", err)
	}
	_ = lcd.SetSubaddress(0)
	_ = lcd.ShowBank(0)
	_ = lcd.OutputExpander(0xA5A5A5A5)
	pcf8577cExpect(t, "expander", m.last(), []byte{0x00, 0xA5, 0xA5, 0xA5, 0xA5})

	m2 := &pcf8577cMock{}
	l2, _ := NewPCF8577CFull(m2)
	_ = l2.WriteDuplex(1, 2)
	pcf8577cExpect(t, "duplex in direct A", m2.writes[1], []byte{0x00, 1, 0, 0, 0})
	pcf8577cExpect(t, "duplex in direct B", m2.writes[2], []byte{0x01, 2, 0, 0, 0})
	_ = l2.WriteRawAt(0x13, []byte{1, 2, 3})
	pcf8577cExpect(t, "raw at", m2.last(), []byte{0x13, 1, 2, 3})
	_ = l2.ShowBank(1)
	_ = l2.WriteRawAt(0x3F, []byte{0xFF})
	pcf8577cExpect(t, "raw at keeps bank", m2.last(), []byte{0x7F, 0xFF})
	_ = l2.WriteRawAt(0x08, nil)
	pcf8577cExpect(t, "raw at control only", m2.last(), []byte{0x48})
	if err := l2.WriteRawAt(64, []byte{0}); err != ErrPCF8577CVector {
		t.Errorf("sbv 64: %v", err)
	}
}

func TestPCF8577CFullDuplex(t *testing.T) {
	m := &pcf8577cMock{}
	lcd, _ := NewPCF8577CFull(m)
	_ = lcd.SetMode(true)
	pcf8577cExpect(t, "set_mode duplex", m.last(), []byte{0x80})
	_ = lcd.WriteDuplex(0x04030201, 0x08070605)
	pcf8577cExpect(t, "write_duplex", m.last(), []byte{0x80, 1, 5, 2, 6, 3, 7, 4, 8})
	_ = lcd.SetSegmentDuplex(1, 2, true)
	pcf8577cExpect(t, "bp2 seg 1 on", m.last(), []byte{0x80, 1, 5, 2, 6, 3, 7, 4, 8})
	_ = lcd.SetSegmentDuplex(1, 2, false)
	pcf8577cExpect(t, "bp2 seg 1 off", m.last(), []byte{0x80, 1, 4, 2, 6, 3, 7, 4, 8})
	_ = lcd.SetSegmentDuplex(32, 1, true)
	pcf8577cExpect(t, "bp1 seg 32", m.last(), []byte{0x80, 1, 4, 2, 6, 3, 7, 0x84, 8})
	if err := lcd.SetSegmentDuplex(1, 3, true); err != ErrPCF8577CBackplane {
		t.Errorf("backplane 3: %v", err)
	}
	if err := lcd.SetSegmentDuplex(0, 1, true); err != ErrPCF8577CSegment {
		t.Errorf("segment 0: %v", err)
	}
	_ = lcd.WriteSegments(0x0F)
	pcf8577cExpect(t, "write_segments is BP1", m.last(), []byte{0x80, 0x0F, 4, 0, 6, 0, 7, 0, 8})
	_ = lcd.WriteBank(1, 0)
	pcf8577cExpect(t, "write_bank 1 is BP2", m.last(), []byte{0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0})
	_ = lcd.SetMode(false)
	pcf8577cExpect(t, "set_mode direct", m.last(), []byte{0x00})
}
