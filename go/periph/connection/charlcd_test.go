package connection

import (
	"fmt"
	"reflect"
	"strings"
	"testing"
	"time"
)

type recorder struct{ log []string }

func (r *recorder) sleep(d time.Duration) { r.log = append(r.log, d.String()) }

type recPin struct {
	r    *recorder
	name string
}

func (p recPin) Set(high bool) error {
	level := 0
	if high {
		level = 1
	}
	p.r.log = append(p.r.log, fmt.Sprintf("%s=%d", p.name, level))
	return nil
}

// recConn logs every I²C write as hex into the recorder.
type recConn struct {
	Connection
	r *recorder
}

func (c recConn) Write(data []byte) error {
	c.r.log = append(c.r.log, fmt.Sprintf("%x", data))
	return nil
}

func expect(t *testing.T, r *recorder, want ...string) {
	t.Helper()
	if !reflect.DeepEqual(r.log, want) {
		t.Errorf("got %q\nwant %q", r.log, want)
	}
	r.log = nil
}

func TestPCF8574CharLcd(t *testing.T) {
	r := &recorder{}
	l := NewPCF8574CharLcdConnection(recConn{r: r})
	l.sleep = r.sleep
	if l.InterfaceBits() != 4 || !l.HasBacklight() {
		t.Error("properties")
	}
	if err := l.ResetInterface(); err != nil {
		t.Fatal(err)
	}
	expect(t, r, "08", "50ms", "3c38", "5ms", "3c38", "150µs", "3c38", "150µs", "2c28", "150µs")
	l.Write(0x28, false)
	l.Write(0x41, true)
	l.Write(0x42, true)
	expect(t, r, "2c288c88", "494d491d19", "4d492d29")
	l.SetBacklight(false)
	l.Write(0x41, true)
	l.Write(0x01, false)
	expect(t, r, "01", "45411511", "0004001410")

	other := NewPCF8574CharLcdConnectionWithPins(recConn{r: r},
		PCF8574Pins{RS: 6, RW: 5, E: 4, Backlight: 7, D4: 0, D5: 1, D6: 2, D7: 3})
	other.Write(0xA5, true)
	expect(t, r, "cadacad5c5")
}

// latched returns "rs:nibble" for every falling edge of E.
func latched(log []string) []string {
	level := map[string]int{}
	var out []string
	for _, entry := range log {
		name, v, ok := strings.Cut(entry, "=")
		if !ok {
			continue
		}
		n := int(v[0] - '0')
		if name == "e" && level["e"] == 1 && n == 0 {
			out = append(out, fmt.Sprintf("%d:%X", level["rs"],
				level["d4"]|level["d5"]<<1|level["d6"]<<2|level["d7"]<<3))
		}
		level[name] = n
	}
	return out
}

func TestParallelCharLcd(t *testing.T) {
	r := &recorder{}
	pin := func(n string) recPin { return recPin{r, n} }
	l := NewParallelCharLcdConnection(pin("rs"), pin("e"), pin("d4"), pin("d5"), pin("d6"), pin("d7"), pin("bl"))
	l.sleep = r.sleep
	bare := NewParallelCharLcdConnection(pin("rs"), pin("e"), pin("d4"), pin("d5"), pin("d6"), pin("d7"), nil)
	if l.InterfaceBits() != 4 || !l.HasBacklight() || bare.HasBacklight() {
		t.Error("properties")
	}
	l.ResetInterface()
	if got := latched(r.log); !reflect.DeepEqual(got, []string{"0:3", "0:3", "0:3", "0:2"}) {
		t.Errorf("reset nibbles %q", got)
	}
	var waits []string
	for _, e := range r.log {
		if e == "50ms" || e == "5ms" || e == "150µs" {
			waits = append(waits, e)
		}
	}
	if !reflect.DeepEqual(waits, []string{"50ms", "5ms", "150µs", "150µs", "150µs"}) {
		t.Errorf("reset waits %q", waits)
	}
	r.log = nil
	l.Write(0xA5, true)
	if got := latched(r.log); !reflect.DeepEqual(got, []string{"1:A", "1:5"}) {
		t.Errorf("write %q", got)
	}
	want := []string{"rs=1", "d4=0", "d5=1", "d6=0", "d7=1", "1µs", "e=1", "1µs", "e=0"}
	if !reflect.DeepEqual(r.log[:9], want) {
		t.Errorf("nibble timing %q", r.log[:9])
	}
	r.log = nil
	l.SetBacklight(false)
	expect(t, r, "bl=0")
}

func TestI2CCharLcd(t *testing.T) {
	r := &recorder{}
	l := NewI2CCharLcdConnection(recConn{r: r})
	l.sleep = r.sleep
	l.ResetInterface()
	l.Write(0x38, false)
	l.Write(0x41, true)
	l.SetBacklight(true)
	expect(t, r, "50ms", "0038", "4041")
	if l.InterfaceBits() != 8 || l.HasBacklight() {
		t.Error("properties")
	}
}
