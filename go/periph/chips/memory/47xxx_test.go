package memory

import (
	"bytes"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// eeram47xxxMock is an in-memory fake RegisterConnection with a configurable
// register address width (big-endian), recording every write/read frame.
type eeram47xxxMock struct {
	regBytes  int
	registers map[uint32]byte
	writes    [][]byte
}

func newEERAM47XXXMock(regBytes int) *eeram47xxxMock {
	return &eeram47xxxMock{regBytes: regBytes, registers: map[uint32]byte{}}
}

func (m *eeram47xxxMock) addr(b []byte) uint32 {
	var a uint32
	for i := 0; i < m.regBytes; i++ {
		a = a<<8 | uint32(b[i])
	}
	return a
}

func (m *eeram47xxxMock) frame(reg uint32) []byte {
	f := make([]byte, m.regBytes)
	for i := 0; i < m.regBytes; i++ {
		f[i] = byte(reg >> (8 * (m.regBytes - 1 - i)))
	}
	return f
}

func (m *eeram47xxxMock) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if len(data) > m.regBytes {
		a := m.addr(data)
		for i, v := range data[m.regBytes:] {
			m.registers[a+uint32(i)] = v
		}
	}
	return nil
}

func (m *eeram47xxxMock) Read(n int) ([]byte, error) { return make([]byte, n), nil }

func (m *eeram47xxxMock) WriteRead(data []byte, n int) ([]byte, error) {
	m.writes = append(m.writes, append([]byte(nil), data...))
	a := m.addr(data)
	out := make([]byte, n)
	for i := range out {
		out[i] = m.registers[a+uint32(i)]
	}
	return out, nil
}

func (m *eeram47xxxMock) ReadReg(reg uint32, length int) ([]byte, error) {
	return m.WriteRead(m.frame(reg), length)
}

func (m *eeram47xxxMock) WriteReg(reg uint32, data []byte) error {
	return m.Write(append(m.frame(reg), data...))
}

func (m *eeram47xxxMock) Close() error                { return nil }
func (m *eeram47xxxMock) Enable()                     {}
func (m *eeram47xxxMock) Disable()                    {}
func (m *eeram47xxxMock) IsEnabled() bool             { return true }
func (m *eeram47xxxMock) IntPin() connection.InputPin { return nil }
func (m *eeram47xxxMock) EnPin() connection.OutputPin { return nil }

func TestEERAM47XXXFullAPI(t *testing.T) {
	conn := newEERAM47XXXMock(2)
	ctrl := newEERAM47XXXMock(1)
	ram, err := NewEERAM47XXXFull(conn, 512, ctrl)
	if err != nil {
		t.Fatal(err)
	}
	if len(conn.writes) != 0 || len(ctrl.writes) != 0 {
		t.Errorf("init generated bus traffic")
	}
	if ram.Size() != 512 {
		t.Errorf("Size = %d", ram.Size())
	}
	if _, err := NewEERAM47XXXMinimal(conn, 100); err != ErrEERAM47XXXSize {
		t.Errorf("bad size err = %v", err)
	}
	big, _ := NewEERAM47XXXMinimal(conn, 2048)
	if _, err := big.ReadUserByte(0x7FF); err != nil {
		t.Errorf("2048 last byte: %v", err)
	}

	conn.registers[0x01FF] = 0x42
	if v, err := ram.ReadUserByte(0x01FF); err != nil || v != 0x42 {
		t.Errorf("ReadUserByte = %v, %v", v, err)
	}
	if !bytes.Equal(conn.writes[len(conn.writes)-1], []byte{0x01, 0xFF}) {
		t.Errorf("ReadUserByte frame = %v", conn.writes[len(conn.writes)-1])
	}
	if err := ram.WriteUserByte(0x0010, 0x99); err != nil || conn.registers[0x10] != 0x99 {
		t.Errorf("WriteUserByte failed: %v", err)
	}
	if !bytes.Equal(conn.writes[len(conn.writes)-1], []byte{0x00, 0x10, 0x99}) {
		t.Errorf("WriteUserByte frame = %v", conn.writes[len(conn.writes)-1])
	}
	if _, err := ram.ReadUserByte(512); err != ErrEERAM47XXXRange {
		t.Errorf("ReadUserByte(512) err = %v", err)
	}
	if err := ram.WriteUserByte(-1, 1); err != ErrEERAM47XXXRange {
		t.Errorf("WriteUserByte(-1) err = %v", err)
	}

	data := make([]byte, 70)
	for i := range data {
		data[i] = byte(i)
	}
	conn.writes = nil
	if err := ram.Write(0x0100, data); err != nil {
		t.Fatal(err)
	}
	if len(conn.writes) != 3 ||
		!bytes.Equal(conn.writes[0], append([]byte{0x01, 0x00}, data[:30]...)) ||
		!bytes.Equal(conn.writes[2], append([]byte{0x01, 60}, data[60:]...)) {
		t.Errorf("Write chunking wrong: %v", conn.writes)
	}
	conn.writes = nil
	got, err := ram.Read(0x0100, 70)
	if err != nil || !bytes.Equal(got, data) || len(conn.writes) != 3 {
		t.Errorf("Read round trip failed: %v, %d frames", err, len(conn.writes))
	}
	if ram.SetMaxChunk(0) == nil {
		t.Errorf("SetMaxChunk(0) should fail")
	}
	if err := ram.Fill(0x0000, 65, 0xAB); err != nil || conn.registers[64] != 0xAB || conn.registers[65] != 0 {
		t.Errorf("Fill wrong: %v", err)
	}
	if ram.Write(0x01FF, []byte{1, 2}) != ErrEERAM47XXXRange {
		t.Errorf("write wrap not rejected")
	}
	if _, err := ram.Read(0x01F0, 0x20); err != ErrEERAM47XXXRange {
		t.Errorf("read wrap not rejected")
	}
	if ram.Fill(0x01FF, 2, 0) != ErrEERAM47XXXRange {
		t.Errorf("fill wrap not rejected")
	}

	// STATUS: AM=1, BP=5, ASE=1, EVENT=1.
	ctrl.registers[0] = 0x80 | 5<<2 | 0x02 | 0x01
	if s, _ := ram.ReadStatus(); s != 0x97 {
		t.Errorf("ReadStatus = %#x", s)
	}
	if am, _ := ram.ArrayModified(); !am {
		t.Errorf("ArrayModified")
	}
	if ase, _ := ram.AutoStoreEnabled(); !ase {
		t.Errorf("AutoStoreEnabled")
	}
	if ev, _ := ram.Event(); !ev {
		t.Errorf("Event")
	}
	if bp, _ := ram.BlockProtect(); bp != 5 {
		t.Errorf("BlockProtect = %d", bp)
	}

	last := func() []byte { return ctrl.writes[len(ctrl.writes)-1] }
	ctrl.registers[0] = 0
	_ = ram.SetAutoStore(true)
	if !bytes.Equal(last(), []byte{0x00, 0x02}) {
		t.Errorf("SetAutoStore(true) = %v", last())
	}
	_ = ram.SetBlockProtect(3)
	if !bytes.Equal(last(), []byte{0x00, 0x02 | 3<<2}) {
		t.Errorf("SetBlockProtect(3) = %v", last())
	}
	_ = ram.SetAutoStore(false)
	if !bytes.Equal(last(), []byte{0x00, 3 << 2}) {
		t.Errorf("SetAutoStore(false) = %v", last())
	}
	ctrl.registers[0] = 0x80 | 3<<2 | 0x02 | 0x01
	_ = ram.ClearEvent()
	if !bytes.Equal(last(), []byte{0x00, 3<<2 | 0x02}) {
		t.Errorf("ClearEvent = %v", last())
	}
	if ram.SetBlockProtect(8) == nil {
		t.Errorf("SetBlockProtect(8) should fail")
	}

	ctrl.writes = nil
	_ = ram.Store()
	if len(ctrl.writes) != 1 || !bytes.Equal(ctrl.writes[0], []byte{0x55, 0x33}) {
		t.Errorf("Store frame = %v", ctrl.writes)
	}
	_ = ram.Recall()
	if !bytes.Equal(last(), []byte{0x55, 0xDD}) {
		t.Errorf("Recall frame = %v", last())
	}
}
