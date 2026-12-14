// Character LCD links: HD44780 register interface (RS + instruction / data byte),
// write-only. No build tag: they are built only on Connection and OutputPin and
// therefore work on Linux and TinyGo alike. See specs/transport_charlcd.md.
package connection

import "time"

// CharLcdConnection delivers one instruction byte or one data byte (selected by
// RS) to an HD44780-style character LCD controller and owns everything
// link-specific: nibble splitting, E strobes, I²C control bytes, the
// interface-width reset sequence, the backlight line and the delays. It does not
// wait for the controller to execute; that is the chip driver's job.
type CharLcdConnection interface {
	// Write sends one instruction (rs false) or data (rs true) byte.
	Write(value byte, rs bool) error
	// ResetInterface performs the power-up wait and interface-width
	// synchronisation; the driver calls it once before Function Set.
	ResetInterface() error
	// InterfaceBits is the controller interface width, 4 or 8.
	InterfaceBits() int
	// SetBacklight switches the backlight; ignored without a backlight line.
	SetBacklight(on bool) error
	// HasBacklight reports whether the link can switch a backlight.
	HasBacklight() bool
	// DelayUs blocks for at least us microseconds.
	DelayUs(us int)
	// DelayMs blocks for at least ms milliseconds.
	DelayMs(ms int)
	// Close releases what the connection itself created; injected connections
	// and pins stay with the caller.
	Close() error
}

// charLcdDelay implements the delay and Close methods shared by the links.
type charLcdDelay struct {
	sleep func(time.Duration) // nil: time.Sleep
}

func (d *charLcdDelay) wait(t time.Duration) {
	if d.sleep != nil {
		d.sleep(t)
		return
	}
	time.Sleep(t)
}

// DelayUs blocks for at least us microseconds.
func (d *charLcdDelay) DelayUs(us int) { d.wait(time.Duration(us) * time.Microsecond) }

// DelayMs blocks for at least ms milliseconds.
func (d *charLcdDelay) DelayMs(ms int) { d.wait(time.Duration(ms) * time.Millisecond) }

// Close does nothing: the links create no resources of their own.
func (d *charLcdDelay) Close() error { return nil }

// charLcd4Bit is the part of a 4-bit link the reset sequence needs.
type charLcd4Bit interface {
	idle() error
	strobe(nibble byte) error
	DelayUs(us int)
	DelayMs(ms int)
}

// reset4Bit is the "Initializing by Instruction" sequence: wait 50 ms, then
// strobe 0x3, 0x3, 0x3, 0x2 to switch the controller to 4-bit mode.
func reset4Bit(l charLcd4Bit) error {
	if err := l.idle(); err != nil {
		return err
	}
	l.DelayMs(50)
	if err := l.strobe(0x3); err != nil {
		return err
	}
	l.DelayMs(5)
	for _, nibble := range []byte{0x3, 0x3, 0x2} {
		if err := l.strobe(nibble); err != nil {
			return err
		}
		l.DelayUs(150)
	}
	return nil
}

// PCF8574Pins is the expander bit number (0..7) of each LCD signal. R/W is
// always written 0.
type PCF8574Pins struct {
	RS, RW, E, Backlight, D4, D5, D6, D7 uint8
}

// DefaultPCF8574Pins is the wiring of the common backpacks: RS, R/W, E,
// backlight, D4..D7 on P0..P7.
func DefaultPCF8574Pins() PCF8574Pins {
	return PCF8574Pins{RS: 0, RW: 1, E: 2, Backlight: 3, D4: 4, D5: 5, D6: 6, D7: 7}
}

// PCF8574CharLcdConnection is a character LCD behind a PCF8574 I²C backpack.
// Each byte written to the expander sets all eight outputs, so one instruction or
// data byte is one I²C write transaction of 4 bytes (5 when RS changes).
type PCF8574CharLcdConnection struct {
	charLcdDelay
	conn      Connection
	pins      PCF8574Pins
	rs        int8 // RS level on the expander outputs, -1 = unknown
	backlight bool
}

// NewPCF8574CharLcdConnection creates the link with the default wiring.
// conn must be addressed to the expander (0x27 PCF8574, 0x3F PCF8574A).
func NewPCF8574CharLcdConnection(conn Connection) *PCF8574CharLcdConnection {
	return NewPCF8574CharLcdConnectionWithPins(conn, DefaultPCF8574Pins())
}

// NewPCF8574CharLcdConnectionWithPins creates the link with a custom wiring.
func NewPCF8574CharLcdConnectionWithPins(conn Connection, pins PCF8574Pins) *PCF8574CharLcdConnection {
	return &PCF8574CharLcdConnection{conn: conn, pins: pins, rs: -1, backlight: true}
}

func (l *PCF8574CharLcdConnection) value(nibble byte, rs bool) byte {
	var v byte
	if rs {
		v |= 1 << l.pins.RS
	}
	if l.backlight {
		v |= 1 << l.pins.Backlight
	}
	for i, bit := range [4]uint8{l.pins.D4, l.pins.D5, l.pins.D6, l.pins.D7} {
		if nibble&(1<<i) != 0 {
			v |= 1 << bit
		}
	}
	return v
}

// Write sends one byte as two nibbles in a single I²C transaction.
func (l *PCF8574CharLcdConnection) Write(value byte, rs bool) error {
	e := byte(1) << l.pins.E
	high := l.value(value>>4, rs)
	low := l.value(value&0x0F, rs)
	// The leading high gives RS its setup time before E rises.
	data := []byte{high, high | e, high, low | e, low}
	level := int8(0)
	if rs {
		level = 1
	}
	if level == l.rs {
		data = data[1:]
	}
	l.rs = level
	return l.conn.Write(data)
}

// ResetInterface switches the controller to 4-bit mode.
func (l *PCF8574CharLcdConnection) ResetInterface() error { return reset4Bit(l) }

// InterfaceBits returns 4.
func (l *PCF8574CharLcdConnection) InterfaceBits() int { return 4 }

// SetBacklight switches the backlight at once, keeping RS and holding E low.
func (l *PCF8574CharLcdConnection) SetBacklight(on bool) error {
	l.backlight = on
	return l.conn.Write([]byte{l.value(0, l.rs == 1)})
}

// HasBacklight returns true.
func (l *PCF8574CharLcdConnection) HasBacklight() bool { return true }

func (l *PCF8574CharLcdConnection) idle() error {
	l.rs = 0
	return l.conn.Write([]byte{l.value(0, false)})
}

func (l *PCF8574CharLcdConnection) strobe(nibble byte) error {
	v := l.value(nibble, false)
	return l.conn.Write([]byte{v | 1<<l.pins.E, v})
}

// ParallelCharLcdConnection is a character LCD on a 4-bit parallel bus of GPIOs.
// Tie R/W to GND; leave D0..D3 open.
type ParallelCharLcdConnection struct {
	charLcdDelay
	rs, e     OutputPin
	data      [4]OutputPin
	backlight OutputPin
	on        bool
}

// NewParallelCharLcdConnection creates the link. backlight may be nil; it drives
// the backlight transistor (high = on).
func NewParallelCharLcdConnection(rs, e, d4, d5, d6, d7, backlight OutputPin) *ParallelCharLcdConnection {
	return &ParallelCharLcdConnection{rs: rs, e: e, data: [4]OutputPin{d4, d5, d6, d7}, backlight: backlight, on: true}
}

// Write sends one byte, high nibble first.
func (l *ParallelCharLcdConnection) Write(value byte, rs bool) error {
	if err := l.rs.Set(rs); err != nil {
		return err
	}
	if err := l.nibble(value >> 4); err != nil {
		return err
	}
	return l.nibble(value & 0x0F)
}

// ResetInterface switches the controller to 4-bit mode.
func (l *ParallelCharLcdConnection) ResetInterface() error { return reset4Bit(l) }

// InterfaceBits returns 4.
func (l *ParallelCharLcdConnection) InterfaceBits() int { return 4 }

// SetBacklight switches the backlight pin; ignored without one.
func (l *ParallelCharLcdConnection) SetBacklight(on bool) error {
	l.on = on
	if l.backlight == nil {
		return nil
	}
	return l.backlight.Set(on)
}

// HasBacklight reports whether a backlight pin was given.
func (l *ParallelCharLcdConnection) HasBacklight() bool { return l.backlight != nil }

func (l *ParallelCharLcdConnection) nibble(nibble byte) error {
	for i, pin := range l.data {
		if err := pin.Set(nibble&(1<<i) != 0); err != nil {
			return err
		}
	}
	l.DelayUs(1)
	if err := l.e.Set(true); err != nil {
		return err
	}
	l.DelayUs(1)
	if err := l.e.Set(false); err != nil {
		return err
	}
	l.DelayUs(1)
	return nil
}

func (l *ParallelCharLcdConnection) idle() error {
	if err := l.e.Set(false); err != nil {
		return err
	}
	if err := l.rs.Set(false); err != nil {
		return err
	}
	return l.SetBacklight(l.on)
}

func (l *ParallelCharLcdConnection) strobe(nibble byte) error {
	if err := l.rs.Set(false); err != nil {
		return err
	}
	return l.nibble(nibble)
}

// I2CCharLcdConnection is a character LCD controller with a native I²C interface
// (AiP31068, RW1063, ST7032). Every byte is one I²C write of [control, value]:
// control 0x00 = instruction, 0x40 = data. No backlight line.
type I2CCharLcdConnection struct {
	charLcdDelay
	conn Connection
}

// NewI2CCharLcdConnection creates the link. conn must be addressed to the
// controller (0x3E AiP31068 / ST7032, 0x3C..0x3F RW1063), at most 400 kHz.
func NewI2CCharLcdConnection(conn Connection) *I2CCharLcdConnection {
	return &I2CCharLcdConnection{conn: conn}
}

// Write sends one instruction or data byte.
func (l *I2CCharLcdConnection) Write(value byte, rs bool) error {
	control := byte(0x00)
	if rs {
		control = 0x40
	}
	return l.conn.Write([]byte{control, value})
}

// ResetInterface waits 50 ms.
func (l *I2CCharLcdConnection) ResetInterface() error {
	l.DelayMs(50)
	return nil
}

// InterfaceBits returns 8.
func (l *I2CCharLcdConnection) InterfaceBits() int { return 8 }

// SetBacklight does nothing: there is no backlight line.
func (l *I2CCharLcdConnection) SetBacklight(bool) error { return nil }

// HasBacklight returns false.
func (l *I2CCharLcdConnection) HasBacklight() bool { return false }
