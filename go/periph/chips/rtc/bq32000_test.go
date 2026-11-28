package rtc

import (
	"bytes"
	"math"
	"testing"
)

// newBQ32000Full builds a BQ32000Full over the FIFO mock, consuming the constructor's
// presence read.
func newBQ32000Full(t *testing.T) (*BQ32000Full, *mockConnection) {
	t.Helper()
	conn := newMockConnection()
	conn.queueRead(make([]byte, 7))
	d, err := NewBQ32000Full(conn)
	if err != nil {
		t.Fatalf("NewBQ32000Full: %v", err)
	}
	conn.writes = nil
	return d, conn
}

// dataWrites returns the register writes (register byte plus data) since the last reset.
func dataWrites(conn *mockConnection) [][]byte {
	var out [][]byte
	for _, w := range conn.writes {
		if len(w) >= 2 {
			out = append(out, w)
		}
	}
	return out
}

func TestBQ32000ConstructReadsOnly(t *testing.T) {
	conn := newMockConnection()
	if _, err := NewBQ32000Minimal(conn); err != nil {
		t.Fatalf("NewBQ32000Minimal: %v", err)
	}
	if len(conn.writes) != 1 || !bytes.Equal(conn.writes[0], []byte{0x00}) {
		t.Errorf("constructor: want one pointer write to 0x00, got %v", conn.writes)
	}
}

func TestBQ32000GetSetDatetime(t *testing.T) {
	d, conn := newBQ32000Full(t)
	// 2026-11-28 Saturday 14:30:45 with STOP, OF, CENT_EN, CENT set (masked off).
	conn.queueRead([]byte{0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26})
	year, month, day, weekday, hour, minute, second, err := d.GetDatetime()
	if err != nil || year != 2026 || month != 11 || day != 28 || weekday != 6 || hour != 14 || minute != 30 || second != 45 {
		t.Errorf("GetDatetime: got %d-%d-%d wd=%d %d:%d:%d err=%v", year, month, day, weekday, hour, minute, second, err)
	}
	conn.queueRead([]byte{0, 0, 0, 0x01, 0, 0, 0})
	if _, _, _, wd, _, _, _, _ := d.GetDatetime(); wd != 0 {
		t.Errorf("GetDatetime Sunday: got weekday %d", wd)
	}

	conn.writes = nil
	if err := d.SetDatetime(2026, 11, 28, 6, 23, 59, 58); err != nil {
		t.Fatalf("SetDatetime: %v", err)
	}
	if w := dataWrites(conn); len(w) != 1 || !bytes.Equal(w[0], []byte{0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26}) {
		t.Errorf("SetDatetime: got %v", w)
	}
	conn.writes = nil
	for _, args := range [][3]int{{2100, 5, 0}, {1999, 5, 0}, {2026, 7, 0}, {2026, -1, 0}} {
		if err := d.SetDatetime(args[0], 1, 1, args[1], 0, 0, 0); err != ErrBQ32000Argument {
			t.Errorf("SetDatetime(%d, wd=%d): want ErrBQ32000Argument, got %v", args[0], args[1], err)
		}
	}
	if len(conn.writes) != 0 {
		t.Errorf("rejected SetDatetime wrote %v", conn.writes)
	}
}

func TestBQ32000OscillatorAndCentury(t *testing.T) {
	d, conn := newBQ32000Full(t)
	conn.queueRead([]byte{0xB7})
	if f, _ := d.OscillatorFailed(); !f {
		t.Error("OscillatorFailed: want true")
	}
	conn.queueRead([]byte{0xB7})
	d.ClearOscillatorFail()
	if !bytes.Equal(conn.lastWrite(), []byte{0x01, 0x37}) {
		t.Errorf("ClearOscillatorFail: got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0x42})
	d.StopOscillator()
	if !bytes.Equal(conn.lastWrite(), []byte{0x00, 0xC2}) {
		t.Errorf("StopOscillator: got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0xC2})
	d.StartOscillator()
	if !bytes.Equal(conn.lastWrite(), []byte{0x00, 0x42}) {
		t.Errorf("StartOscillator: got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0x23})
	d.SetCentury(true, 1)
	if !bytes.Equal(conn.lastWrite(), []byte{0x02, 0xE3}) {
		t.Errorf("SetCentury: got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0xE3})
	if en, c, _ := d.GetCentury(); !en || c != 1 {
		t.Errorf("GetCentury: got %v %d", en, c)
	}
}

func TestBQ32000Calibration(t *testing.T) {
	cases := []struct {
		ppm  float64
		bits uint8
	}{{12.2, 0x06}, {-20, 0x25}, {63, 0x1F}, {-126, 0x3F}, {-1, 0x00}}
	for _, c := range cases {
		if b, err := BQ32000PpmToCalibration(c.ppm); err != nil || b != c.bits {
			t.Errorf("BQ32000PpmToCalibration(%v): got 0x%02X %v, want 0x%02X", c.ppm, b, err, c.bits)
		}
	}
	for _, ppm := range []float64{64, -127} {
		if _, err := BQ32000PpmToCalibration(ppm); err != ErrBQ32000Argument {
			t.Errorf("BQ32000PpmToCalibration(%v): want ErrBQ32000Argument", ppm)
		}
	}
	if v := BQ32000CalibrationToPpm(0x1E); math.Abs(v-61.035) > 0.001 {
		t.Errorf("BQ32000CalibrationToPpm(0x1E): got %v", v)
	}
	if v := BQ32000CalibrationToPpm(0x3F); math.Abs(v+126.139) > 0.001 {
		t.Errorf("BQ32000CalibrationToPpm(0x3F): got %v", v)
	}
	if v := BQ32000CalibrationToPpm(0xC0); v != 0 {
		t.Errorf("BQ32000CalibrationToPpm(0xC0): got %v", v)
	}

	d, conn := newBQ32000Full(t)
	conn.queueRead([]byte{0x80})
	d.SetCalibration(-20)
	if !bytes.Equal(conn.lastWrite(), []byte{0x07, 0xA5}) {
		t.Errorf("SetCalibration keeps OUT: got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0xA5})
	if v, _ := d.GetCalibration(); math.Abs(v+20.345) > 0.001 {
		t.Errorf("GetCalibration: got %v", v)
	}
	conn.writes = nil
	if err := d.SetCalibration(100); err != ErrBQ32000Argument || len(conn.writes) != 0 {
		t.Errorf("SetCalibration(100): err=%v writes=%v", err, conn.writes)
	}
}

func TestBQ32000IRQAndCalibrationOutput(t *testing.T) {
	d, conn := newBQ32000Full(t)
	conn.queueRead([]byte{0xC5})
	d.SetIRQ(false)
	if !bytes.Equal(conn.lastWrite(), []byte{0x07, 0x05}) {
		t.Errorf("SetIRQ(false): got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0x05})
	d.SetIRQ(true)
	if !bytes.Equal(conn.lastWrite(), []byte{0x07, 0x85}) {
		t.Errorf("SetIRQ(true): got %v", conn.lastWrite())
	}
	for _, c := range []struct {
		out BQ32000CalibrationOutput
		ftf byte
	}{{BQ32000Calibration1Hz, 0x01}, {BQ32000Calibration512Hz, 0x00}} {
		conn.writes = nil
		conn.queueRead([]byte{0x85})
		d.SetCalibrationOutput(c.out)
		w := dataWrites(conn)
		want := [][]byte{{0x20, 0x5E}, {0x21, 0xC7}, {0x22, c.ftf}, {0x07, 0xC5}}
		if len(w) != len(want) {
			t.Fatalf("SetCalibrationOutput(%d): got %v", c.out, w)
		}
		for i := range want {
			if !bytes.Equal(w[i], want[i]) {
				t.Errorf("SetCalibrationOutput(%d) write %d: got %v want %v", c.out, i, w[i], want[i])
			}
		}
	}
	conn.queueRead([]byte{0xC5})
	d.SetCalibrationOutput(BQ32000CalibrationOff)
	if !bytes.Equal(conn.lastWrite(), []byte{0x07, 0x85}) {
		t.Errorf("SetCalibrationOutput(Off): got %v", conn.lastWrite())
	}
}

func TestBQ32000TrickleAndRawAccess(t *testing.T) {
	d, conn := newBQ32000Full(t)
	conn.queueRead([]byte{0xAA}) // CFG2 reset value
	conn.queueRead([]byte{0x90}) // TCH2 reset value
	d.EnableTrickleCharge(false)
	w := dataWrites(conn)
	if len(w) != 2 || !bytes.Equal(w[0], []byte{0x09, 0xA5}) || !bytes.Equal(w[1], []byte{0x08, 0xB0}) {
		t.Errorf("EnableTrickleCharge: got %v", w)
	}
	conn.writes = nil
	conn.queueRead([]byte{0xA5})
	conn.queueRead([]byte{0xB0})
	d.EnableTrickleCharge(true)
	if w := dataWrites(conn); len(w) != 2 || !bytes.Equal(w[0], []byte{0x09, 0xE5}) {
		t.Errorf("EnableTrickleCharge(fet): got %v", w)
	}
	conn.writes = nil
	conn.queueRead([]byte{0xE5})
	conn.queueRead([]byte{0xB0})
	d.DisableTrickleCharge()
	w = dataWrites(conn)
	if len(w) != 2 || !bytes.Equal(w[0], []byte{0x09, 0xAA}) || !bytes.Equal(w[1], []byte{0x08, 0x90}) {
		t.Errorf("DisableTrickleCharge: got %v", w)
	}

	conn.queueRead([]byte{0x90})
	d.WriteRegister(0x08, 0xFF)
	if !bytes.Equal(conn.lastWrite(), []byte{0x08, 0xB0}) {
		t.Errorf("WriteRegister(TCH2): got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0xAA})
	d.WriteRegister(0x09, 0x00)
	if !bytes.Equal(conn.lastWrite(), []byte{0x09, 0xA0}) {
		t.Errorf("WriteRegister(CFG2): got %v", conn.lastWrite())
	}
	d.WriteRegister(0x07, 0x5A)
	if !bytes.Equal(conn.lastWrite(), []byte{0x07, 0x5A}) {
		t.Errorf("WriteRegister(0x07): got %v", conn.lastWrite())
	}
	conn.queueRead([]byte{0x5A})
	if v, err := d.ReadRegister(0x07); err != nil || v != 0x5A {
		t.Errorf("ReadRegister(0x07): got 0x%02X %v", v, err)
	}
	if _, err := d.ReadRegister(0x0A); err != ErrBQ32000Argument {
		t.Errorf("ReadRegister(0x0A): want ErrBQ32000Argument, got %v", err)
	}
	if err := d.WriteRegister(0x22, 1); err != ErrBQ32000Argument {
		t.Errorf("WriteRegister(0x22): want ErrBQ32000Argument, got %v", err)
	}
}
