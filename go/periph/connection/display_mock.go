package connection

import "time"

// DisplayEvent is one recorded call on a DisplayConnectionMock. Kind is one
// of "reset", "command", "data", "read", "waitBusy", "delay" (Timeout holds the delay), "delayMicros" (Timeout holds the delay),
// "beginWrite" (Cmd), "endWrite" or "backlight" (On). SendPixels, SendPixels16
// and SendFill record a "data" event holding the wire bytes.
type DisplayEvent struct {
	Kind           string
	Cmd            byte
	Data           []byte
	Length         int
	BusyActiveHigh bool
	Timeout        time.Duration
	HoldCS         bool // command sent with SendCommandHoldCS
	On             bool // backlight level
}

// DisplayConnectionMock is an in-memory DisplayConn for chip unit tests — no
// hardware, no bus. Every call is appended to Events in order.
type DisplayConnectionMock struct {
	connectionBase
	WireMode WireMode
	Events   []DisplayEvent
	// Ready is the WaitBusy result; set false to simulate a timeout.
	Ready bool
	// BusyHigh is the raw level BusyLevel returns.
	BusyHigh bool
	// Backlight is the last level set with SetBacklight.
	Backlight bool
	readQ     []byte
	writing   bool
}

// NewDisplayConnectionMock returns a mock whose WaitBusy reports ready.
func NewDisplayConnectionMock(mode WireMode) *DisplayConnectionMock {
	return &DisplayConnectionMock{WireMode: mode, Ready: true}
}

// QueueRead appends bytes returned by later ReadData calls, in order.
func (m *DisplayConnectionMock) QueueRead(data ...byte) { m.readQ = append(m.readQ, data...) }

// Commands returns the SendCommand calls recorded so far.
func (m *DisplayConnectionMock) Commands() []DisplayEvent {
	var out []DisplayEvent
	for _, e := range m.Events {
		if e.Kind == "command" {
			out = append(out, e)
		}
	}
	return out
}

func (m *DisplayConnectionMock) Reset() error {
	if m.IsEnabled() {
		m.Events = append(m.Events, DisplayEvent{Kind: "reset"})
	}
	return nil
}

// Delay records the delay without waiting.
func (m *DisplayConnectionMock) Delay(d time.Duration) {
	m.Events = append(m.Events, DisplayEvent{Kind: "delay", Timeout: d})
}

// DelayMicros records the microsecond delay without waiting.
func (m *DisplayConnectionMock) DelayMicros(us int) {
	m.Events = append(m.Events, DisplayEvent{Kind: "delayMicros", Timeout: time.Duration(us) * time.Microsecond})
}

func (m *DisplayConnectionMock) BusyLevel() (bool, error) { return m.BusyHigh, nil }

func (m *DisplayConnectionMock) WaitBusy(busyActiveHigh bool, timeout time.Duration) (bool, error) {
	m.Events = append(m.Events, DisplayEvent{Kind: "waitBusy", BusyActiveHigh: busyActiveHigh, Timeout: timeout})
	return m.Ready, nil
}

func (m *DisplayConnectionMock) SendCommand(cmd byte, data []byte) error {
	if m.IsEnabled() {
		m.Events = append(m.Events, DisplayEvent{Kind: "command", Cmd: cmd, Data: append([]byte(nil), data...)})
	}
	return nil
}

// SendCommandHoldCS records the command with HoldCS set.
func (m *DisplayConnectionMock) SendCommandHoldCS(cmd byte, data []byte) error {
	if m.IsEnabled() {
		m.Events = append(m.Events, DisplayEvent{Kind: "command", Cmd: cmd, Data: append([]byte(nil), data...), HoldCS: true})
	}
	return nil
}

func (m *DisplayConnectionMock) SendData(data []byte) error {
	if m.IsEnabled() {
		m.Events = append(m.Events, DisplayEvent{Kind: "data", Data: append([]byte(nil), data...)})
	}
	return nil
}

// BeginWrite records the start of a write window.
func (m *DisplayConnectionMock) BeginWrite(cmd byte) error {
	if m.writing {
		return ErrWriteWindowOpen
	}
	if m.IsEnabled() {
		m.writing = true
		m.Events = append(m.Events, DisplayEvent{Kind: "beginWrite", Cmd: cmd})
	}
	return nil
}

// EndWrite records the end of a write window; no-op without BeginWrite.
func (m *DisplayConnectionMock) EndWrite() error {
	if m.writing {
		m.writing = false
		m.Events = append(m.Events, DisplayEvent{Kind: "endWrite"})
	}
	return nil
}

// record appends the wire bytes produced by encode as one data event.
func (m *DisplayConnectionMock) record(encode func(scratch []byte, write func([]byte) error) error) error {
	if !m.IsEnabled() {
		return nil
	}
	var wire []byte
	var scratch [displayScratchSize]byte
	err := encode(scratch[:], func(b []byte) error {
		wire = append(wire, b...)
		return nil
	})
	if err == nil && len(wire) > 0 {
		m.Events = append(m.Events, DisplayEvent{Kind: "data", Data: wire})
	}
	return err
}

// SendPixels records the wire bytes of big-endian RGB565 pixels.
func (m *DisplayConnectionMock) SendPixels(data []byte, f PixelFormat) error {
	if m.IsEnabled() && len(data)%2 != 0 {
		return ErrOddPixelLength
	}
	return m.record(func(scratch []byte, write func([]byte) error) error {
		return encodePixels(scratch, len(data)/2, f,
			func(i int) uint16 { return uint16(data[2*i])<<8 | uint16(data[2*i+1]) }, write)
	})
}

// SendPixels16 records the wire bytes of RGB565 values.
func (m *DisplayConnectionMock) SendPixels16(data []uint16, f PixelFormat) error {
	return m.record(func(scratch []byte, write func([]byte) error) error {
		return encodePixels(scratch, len(data), f, func(i int) uint16 { return data[i] }, write)
	})
}

// SendFill records the wire bytes of the fill.
func (m *DisplayConnectionMock) SendFill(color uint16, count int, f PixelFormat) error {
	return m.record(func(scratch []byte, write func([]byte) error) error {
		return encodeFill(scratch, color, count, f, write)
	})
}

// SetBacklight records the backlight level.
func (m *DisplayConnectionMock) SetBacklight(on bool) error {
	if m.IsEnabled() {
		m.Backlight = on
		m.Events = append(m.Events, DisplayEvent{Kind: "backlight", On: on})
	}
	return nil
}

func (m *DisplayConnectionMock) ReadData(n int) ([]byte, error) {
	if m.WireMode == WireModeSimplex {
		return nil, ErrReadUnavailable
	}
	out := make([]byte, n)
	if !m.IsEnabled() {
		return out, nil
	}
	m.Events = append(m.Events, DisplayEvent{Kind: "read", Length: n})
	for i := range out {
		if len(m.readQ) > 0 {
			out[i], m.readQ = m.readQ[0], m.readQ[1:]
		}
	}
	return out, nil
}

func (m *DisplayConnectionMock) Close() error { return nil }

var (
	_ DisplayConn = (*DisplayConnection)(nil)
	_ DisplayConn = (*DisplayConnectionMock)(nil)
)
