package connection

import "fmt"

// CharLcdMock is an in-memory CharLcdConnection for unit tests. Events records
// every call in order: "reset", "I xx" (instruction), "D xx" (data),
// "backlight true|false", "us n", "ms n". Delays return at once.
type CharLcdMock struct {
	Events []string
	// Err, when set, is returned by every Write.
	Err       error
	bits      int
	backlight bool
}

// NewCharLcdMock returns a mock reporting the interface width (4 or 8) and
// whether it has a backlight.
func NewCharLcdMock(interfaceBits int, hasBacklight bool) *CharLcdMock {
	return &CharLcdMock{bits: interfaceBits, backlight: hasBacklight}
}

func (m *CharLcdMock) log(format string, args ...any) {
	m.Events = append(m.Events, fmt.Sprintf(format, args...))
}

// Write records an instruction or data byte.
func (m *CharLcdMock) Write(value byte, rs bool) error {
	if rs {
		m.log("D %02X", value)
	} else {
		m.log("I %02X", value)
	}
	return m.Err
}

// ResetInterface records a reset.
func (m *CharLcdMock) ResetInterface() error {
	m.log("reset")
	return nil
}

// InterfaceBits returns the configured width.
func (m *CharLcdMock) InterfaceBits() int { return m.bits }

// SetBacklight records the call.
func (m *CharLcdMock) SetBacklight(on bool) error {
	m.log("backlight %t", on)
	return nil
}

// HasBacklight returns the configured capability.
func (m *CharLcdMock) HasBacklight() bool { return m.backlight }

// DelayUs records the delay.
func (m *CharLcdMock) DelayUs(us int) { m.log("us %d", us) }

// DelayMs records the delay.
func (m *CharLcdMock) DelayMs(ms int) { m.log("ms %d", ms) }

// Close does nothing.
func (m *CharLcdMock) Close() error { return nil }
