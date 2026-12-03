package temperature

import (
	"bytes"
	"errors"
	"math"
	"testing"

	"github.com/tuhde/Periph/go/periph/connection"
)

// smbusConnection models the MLX90614: RAM/EEPROM words, flags and a PEC on
// every transfer.
type smbusConnection struct {
	sa       uint8
	ram      map[uint8]uint16
	eeprom   map[uint8]uint16
	flags    uint16
	corrupt  bool
	stuck    bool
	writes   [][]byte
	eeWrites [][2]uint16
}

func newSMBusConnection(sa uint8) *smbusConnection {
	return &smbusConnection{
		sa:  sa,
		ram: map[uint8]uint16{0x04: 0x0010, 0x05: 0x8020, 0x06: 0x3AD2, 0x07: 0x3AD2, 0x08: 0x3B00},
		eeprom: map[uint8]uint16{0x00: 0x9993, 0x01: 0x62E3, 0x04: 0xFFFF, 0x05: 0x9FB4, 0x0E: 0xBE5A,
			0x1C: 0x1111, 0x1D: 0x2222, 0x1E: 0x3333, 0x1F: 0x4444},
		flags: 0x0010,
	}
}

func (m *smbusConnection) word(cmd uint8) uint16 {
	switch {
	case cmd == 0xF0:
		return m.flags
	case cmd < 0x20:
		return m.ram[cmd]
	default:
		return m.eeprom[cmd-0x20]
	}
}

func (m *smbusConnection) Write(data []byte) error {
	m.writes = append(m.writes, append([]byte(nil), data...))
	if len(data) == 4 && data[0] >= 0x20 && data[0] < 0x40 && !m.stuck {
		if data[3] != MLX90614CRC8([]byte{m.sa << 1, data[0], data[1], data[2]}) {
			return errors.New("bad PEC")
		}
		v := uint16(data[1]) | uint16(data[2])<<8
		m.eeprom[data[0]-0x20] = v
		m.eeWrites = append(m.eeWrites, [2]uint16{uint16(data[0] - 0x20), v})
	}
	return nil
}

func (m *smbusConnection) Read(n int) ([]byte, error) { return make([]byte, n), nil }

func (m *smbusConnection) WriteRead(data []byte, n int) ([]byte, error) {
	m.writes = append(m.writes, append([]byte(nil), data...))
	cmd := data[0]
	w := m.word(cmd)
	pec := MLX90614CRC8([]byte{m.sa << 1, cmd, m.sa<<1 | 1, byte(w), byte(w >> 8)})
	if m.corrupt {
		pec ^= 1
	}
	return []byte{byte(w), byte(w >> 8), pec}[:n], nil
}

func (m *smbusConnection) ReadReg(reg uint32, length int) ([]byte, error) {
	return m.WriteRead([]byte{byte(reg)}, length)
}

func (m *smbusConnection) WriteReg(reg uint32, data []byte) error {
	return m.Write(append([]byte{byte(reg)}, data...))
}

func (m *smbusConnection) Close() error                { return nil }
func (m *smbusConnection) Enable()                     {}
func (m *smbusConnection) Disable()                    {}
func (m *smbusConnection) IsEnabled() bool             { return true }
func (m *smbusConnection) IntPin() connection.InputPin { return nil }
func (m *smbusConnection) EnPin() connection.OutputPin { return nil }

type recordingPin struct{ levels []bool }

func (p *recordingPin) Set(high bool) error { p.levels = append(p.levels, high); return nil }

func near(a, b float32) bool { return math.Abs(float64(a-b)) < 1e-3 }

func init() {
	mlx90614EEPROMWait, mlx90614WakeLow, mlx90614WakeValid = 0, 0, 0
}

func TestMLX90614PECExamples(t *testing.T) {
	for _, c := range []struct {
		data []byte
		want uint8
	}{
		{[]byte{0xB4, 0x07, 0xB5, 0xD2, 0x3A}, 0x30},
		{[]byte{0xB4, 0x22, 0x07, 0xC8}, 0x48},
		{[]byte{0xB4, 0xFF}, 0xE8},
	} {
		if got := MLX90614CRC8(c.data); got != c.want {
			t.Errorf("PEC % X: got 0x%02X, want 0x%02X", c.data, got, c.want)
		}
	}
}

func TestMLX90614ObjectTemperature(t *testing.T) {
	m := newSMBusConnection(0x5A)
	d := NewMLX90614Minimal(m, MLX90614I2CAddress)
	if len(m.writes) != 0 {
		t.Fatalf("constructor accessed the bus")
	}
	if got, _ := d.ReadObjectTemperature(); !near(got, 0x3AD2*0.02-273.15) {
		t.Errorf("object: got %v", got)
	}
	if !bytes.Equal(m.writes[0], []byte{0x07}) {
		t.Errorf("command: got % X", m.writes[0])
	}
	m.ram[0x07] = 0x27AD
	if got, _ := d.ReadObjectTemperature(); !near(got, -70.01) {
		t.Errorf("min: got %v", got)
	}
	m.ram[0x07] = 0x7FFF
	if got, _ := d.ReadObjectTemperature(); !near(got, 382.19) {
		t.Errorf("max: got %v", got)
	}
	m.ram[0x07] = 0x8000
	if _, err := d.ReadObjectTemperature(); err != ErrMLX90614ErrorFlag {
		t.Errorf("error flag: got %v", err)
	}
	m.ram[0x07] = 0x3AD2
	m.corrupt = true
	if _, err := d.ReadObjectTemperature(); err != ErrMLX90614PEC {
		t.Errorf("PEC mismatch: got %v", err)
	}
	other := newSMBusConnection(0x5B)
	if _, err := NewMLX90614Minimal(other, 0x5B).ReadObjectTemperature(); err != nil {
		t.Errorf("custom address: %v", err)
	}
	if _, err := NewMLX90614Minimal(other, 0x5A).ReadObjectTemperature(); err != ErrMLX90614PEC {
		t.Errorf("wrong address: got %v", err)
	}
}

func TestMLX90614FullReads(t *testing.T) {
	m := newSMBusConnection(0x5A)
	d := NewMLX90614Full(m, MLX90614I2CAddress, nil)
	if got, _ := d.ReadAmbientTemperature(); !near(got, 0x3AD2*0.02-273.15) {
		t.Errorf("ambient: got %v", got)
	}
	if _, err := d.ReadObject2Temperature(); err != ErrMLX90614SingleZone {
		t.Errorf("single zone: got %v", err)
	}
	m.eeprom[0x05] |= 0x0040
	if got, _ := d.ReadObject2Temperature(); !near(got, 0x3B00*0.02-273.15) {
		t.Errorf("object 2: got %v", got)
	}
	if v, _ := d.ReadRawIR(1); v != 16 {
		t.Errorf("raw IR1: got %d", v)
	}
	if v, _ := d.ReadRawIR(2); v != -32 {
		t.Errorf("raw IR2: got %d", v)
	}
	if _, err := d.ReadRawIR(0); err != ErrMLX90614Argument {
		t.Errorf("raw IR channel: got %v", err)
	}
	if v, _ := d.ReadRAM(0x06); v != 0x3AD2 {
		t.Errorf("ReadRAM: got 0x%04X", v)
	}
	if v, _ := d.ReadEEPROM(0x05); v != m.eeprom[0x05] || !bytes.Equal(m.writes[len(m.writes)-1], []byte{0x25}) {
		t.Errorf("ReadEEPROM: got 0x%04X", v)
	}
	if _, err := d.ReadRAM(0x20); err != ErrMLX90614Argument {
		t.Errorf("ReadRAM range: got %v", err)
	}
	if v, _ := d.ReadFlags(); v != 0x0010 {
		t.Errorf("flags: got 0x%04X", v)
	}
	if v, _ := d.ReadID(); v != 0x4444333322221111 {
		t.Errorf("ID: got 0x%016X", v)
	}
	if v, _ := d.GetAddress(); v != 0x5A {
		t.Errorf("address: got 0x%02X", v)
	}
}

func TestMLX90614EEPROMWrite(t *testing.T) {
	m := newSMBusConnection(0x5A)
	d := NewMLX90614Full(m, MLX90614I2CAddress, nil)
	if err := d.WriteEEPROM(0x02, 0xC807); err != nil {
		t.Fatal(err)
	}
	if len(m.eeWrites) != 2 || m.eeWrites[0] != [2]uint16{2, 0} || m.eeWrites[1] != [2]uint16{2, 0xC807} {
		t.Errorf("erase/write: got %v", m.eeWrites)
	}
	found := false
	for _, w := range m.writes {
		found = found || bytes.Equal(w, []byte{0x22, 0x07, 0xC8, 0x48})
	}
	if !found {
		t.Errorf("datasheet write frame not sent")
	}
	for _, cell := range []uint8{0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20} {
		if err := d.WriteEEPROM(cell, 0); err != ErrMLX90614Protected {
			t.Errorf("cell 0x%02X: got %v", cell, err)
		}
	}
	stuck := newSMBusConnection(0x5A)
	stuck.stuck = true
	if err := NewMLX90614Full(stuck, 0x5A, nil).WriteEEPROM(0x02, 1); err != ErrMLX90614EEPROMWrite {
		t.Errorf("verify: got %v", err)
	}
}

func TestMLX90614Settings(t *testing.T) {
	m := newSMBusConnection(0x5A)
	d := NewMLX90614Full(m, MLX90614I2CAddress, nil)
	if e, _ := d.GetEmissivity(); e != 1.0 {
		t.Errorf("emissivity: got %v", e)
	}
	if err := d.SetEmissivity(0.95); err != nil || m.eeprom[0x04] != uint16(math.Round(65535*0.95)) {
		t.Errorf("SetEmissivity: 0x%04X %v", m.eeprom[0x04], err)
	}
	if d.SetEmissivity(0.05) != ErrMLX90614Argument || d.SetEmissivity(1.01) != ErrMLX90614Argument {
		t.Errorf("emissivity range not checked")
	}
	m.eeprom[0x05] = 0x9FB4
	filtered := uint16(0x9FB4)&^0x0707 | 0x0401
	if err := d.SetFilters(128, 1); err != nil || m.eeprom[0x05] != filtered {
		t.Errorf("SetFilters: 0x%04X %v", m.eeprom[0x05], err)
	}
	if d.SetFilters(64, 0) != ErrMLX90614Argument || d.SetFilters(128, 8) != ErrMLX90614Argument {
		t.Errorf("filter range not checked")
	}
	if err := d.SetGain(3); err != nil || m.eeprom[0x05] != filtered&^0x3800|3<<11 {
		t.Errorf("SetGain: 0x%04X %v", m.eeprom[0x05], err)
	}
	if d.SetGain(8) != ErrMLX90614Argument {
		t.Errorf("gain range not checked")
	}
	if c, _ := d.GetConfig(); c != m.eeprom[0x05] {
		t.Errorf("GetConfig: got 0x%04X", c)
	}
	if err := d.SetAddress(0x5B); err != nil || m.eeprom[0x0E] != 0xBE5B {
		t.Errorf("SetAddress: 0x%04X %v", m.eeprom[0x0E], err)
	}
	if d.SetAddress(0x80) != ErrMLX90614Argument || d.SetAddress(0) != ErrMLX90614Argument {
		t.Errorf("address range not checked")
	}
	if err := d.SetRange(0, 50); err != nil || m.eeprom[0x01] != 27315 || m.eeprom[0x00] != 32315 {
		t.Errorf("SetRange: %d %d %v", m.eeprom[0x01], m.eeprom[0x00], err)
	}
	if lo, hi, _ := d.GetRange(); !near(lo, 0) || !near(hi, 50) {
		t.Errorf("GetRange: %v %v", lo, hi)
	}
	if d.SetRange(50, 0) != ErrMLX90614Argument {
		t.Errorf("range order not checked")
	}
}

func TestMLX90614SleepWake(t *testing.T) {
	m := newSMBusConnection(0x5A)
	pin := &recordingPin{}
	d := NewMLX90614Full(m, MLX90614I2CAddress, pin)
	if err := d.Sleep(); err != nil || !bytes.Equal(m.writes[len(m.writes)-1], []byte{0xFF, 0xE8}) {
		t.Errorf("Sleep: % X %v", m.writes, err)
	}
	if err := d.Wake(); err != nil || len(pin.levels) != 2 || pin.levels[0] || !pin.levels[1] {
		t.Errorf("Wake: %v %v", pin.levels, err)
	}
	if NewMLX90614Full(m, 0x5A, nil).Wake() != ErrMLX90614NoWakePin {
		t.Errorf("Wake without pin")
	}
}
