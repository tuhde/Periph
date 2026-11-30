package light

import (
	"errors"
	"sync"

	"github.com/tuhde/Periph/go/periph/connection"
)

// VEML6070 I²C addresses.
const (
	// VEML6070Address is the command write and LSB read address.
	VEML6070Address = 0x38
	// VEML6070AddressMSB is the MSB read address (never written).
	VEML6070AddressMSB = 0x39
	// VEML6070AddressARA is the SMBus Alert Response Address.
	VEML6070AddressARA = 0x18
)

const (
	veml6070CmdDefault  = 0x06 // IT = 1T, reserved bit 1 = 1, SD = 0, ACK = 0
	veml6070CmdReserved = 0x02
	veml6070BitSD       = 0x01
	veml6070BitAckThd   = 0x10
	veml6070BitAck      = 0x20
	veml6070ITShift     = 2
	veml6070ITMask      = 0x0C
)

var veml6070IntegrationTimes = [4]float32{0.5, 1, 2, 4}

// ErrVEML6070InvalidArgument is returned for an integration time other than 0.5, 1, 2, 4, a
// threshold other than 102 or 145 steps, or a non-positive RSET.
var ErrVEML6070InvalidArgument = errors.New("veml6070: invalid argument")

// ErrVEML6070Unsupported is returned by PollInterrupt when no ARA connection was given.
var ErrVEML6070Unsupported = errors.New("veml6070: no ARA connection (address 0x18)")

// VEML6070Minimal is the minimal interface of the VEML6070 UVA light sensor (Vishay).
//
// The chip has no register pointer: one 8-bit command byte is written to address 0x38, and the
// 16-bit UV value is read as two single bytes, the MSB from address 0x39 and the LSB from
// address 0x38. The driver therefore takes two plain connections on the same bus.
//
// Init writes the command 0x06 (integration time 1T, running, ACK output off). ReadUva does not
// block: the caller waits at least the refresh time (125 ms at 1T with RSET = 300 kΩ) between
// samples. The constructor does no bus access.
type VEML6070Minimal struct {
	conn    connection.Connection
	connMSB connection.Connection
	command byte
}

// NewVEML6070Minimal creates a VEML6070Minimal on conn (address 0x38) and connMSB (address 0x39).
// No bus access.
func NewVEML6070Minimal(conn, connMSB connection.Connection) *VEML6070Minimal {
	return &VEML6070Minimal{conn: conn, connMSB: connMSB, command: veml6070CmdDefault}
}

func (d *VEML6070Minimal) writeCommand(cmd byte) error {
	cmd = (cmd & 0x3D) | veml6070CmdReserved // bits 7:6 = 0, bit 1 = 1
	if err := d.conn.Write([]byte{cmd}); err != nil {
		return err
	}
	d.command = cmd
	return nil
}

// Init writes the default command 0x06 (1T, running, ACK off) to address 0x38.
func (d *VEML6070Minimal) Init() error {
	return d.writeCommand(veml6070CmdDefault)
}

// ReadUva reads the 16-bit UVA value in steps (MSB from 0x39, then LSB from 0x38).
func (d *VEML6070Minimal) ReadUva() (uint16, error) {
	msb, err := d.connMSB.Read(1)
	if err != nil {
		return 0, err
	}
	lsb, err := d.conn.Read(1)
	if err != nil {
		return 0, err
	}
	return uint16(msb[0])<<8 | uint16(lsb[0]), nil
}

// VEML6070Full is the full interface: integration time, shutdown, ACK output, irradiance and the
// ARA-based interrupt API. It embeds VEML6070Minimal. The command register cannot be read back;
// the driver keeps a shadow copy (Command).
type VEML6070Full struct {
	*VEML6070Minimal
	ara         connection.Connection
	mu          sync.Mutex
	callback    func(uint8)
	unsubscribe func()
	pollPin     *connection.PollingInputPin
}

// NewVEML6070Full creates a VEML6070Full. ara is an optional connection at the Alert Response
// Address 0x18 (nil if the host cannot address it); PollInterrupt needs it. No bus access.
func NewVEML6070Full(conn, connMSB, ara connection.Connection) *VEML6070Full {
	return &VEML6070Full{VEML6070Minimal: NewVEML6070Minimal(conn, connMSB), ara: ara}
}

// Init clears a pending ACK (one ARA read, if an ARA connection was given; a NACK is ignored),
// then writes 0x06.
func (d *VEML6070Full) Init() error {
	if d.ara != nil {
		_, _ = d.ara.Read(1)
	}
	return d.VEML6070Minimal.Init()
}

// RefreshTime returns the refresh time in seconds for the current integration time and an RSET
// value in kΩ (1T = RSET / 2.4 ms: 300 kΩ -> 0.125 s).
func (d *VEML6070Full) RefreshTime(rsetKohm float32) (float32, error) {
	if !(rsetKohm > 0) {
		return 0, ErrVEML6070InvalidArgument
	}
	return rsetKohm / 2.4 * d.GetIntegrationTime() / 1000, nil
}

// ReadIrradiance reads the UVA value and converts it to irradiance in W/m²: 5 µW/cm² per step
// (0.05 W/m²) at RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with the refresh time
// (inferred from the datasheet; needs confirmation on hardware).
func (d *VEML6070Full) ReadIrradiance(rsetKohm float32) (float32, error) {
	t, err := d.RefreshTime(rsetKohm)
	if err != nil {
		return 0, err
	}
	steps, err := d.ReadUva()
	if err != nil {
		return 0, err
	}
	return float32(steps) * 0.05 * (100 / (t * 1000)), nil
}

// SetIntegrationTime sets the IT bits; factor is 0.5, 1, 2 or 4.
func (d *VEML6070Full) SetIntegrationTime(factor float32) error {
	for code, f := range veml6070IntegrationTimes {
		if f == factor {
			return d.writeCommand((d.command &^ veml6070ITMask) | byte(code)<<veml6070ITShift)
		}
	}
	return ErrVEML6070InvalidArgument
}

// GetIntegrationTime returns the integration time factor (0.5, 1, 2 or 4) from the shadow command.
func (d *VEML6070Full) GetIntegrationTime() float32 {
	return veml6070IntegrationTimes[(d.command&veml6070ITMask)>>veml6070ITShift]
}

// Shutdown enters the 1 µA shutdown mode (SD = 1).
func (d *VEML6070Full) Shutdown() error {
	return d.writeCommand(d.command | veml6070BitSD)
}

// Wake leaves shutdown (SD = 0); wait one refresh time before reading.
func (d *VEML6070Full) Wake() error {
	return d.writeCommand(d.command &^ veml6070BitSD)
}

// SetAck configures the ACK (alert) output; thresholdSteps is 102 or 145 (ACK_THD).
func (d *VEML6070Full) SetAck(enabled bool, thresholdSteps int) error {
	if thresholdSteps != 102 && thresholdSteps != 145 {
		return ErrVEML6070InvalidArgument
	}
	cmd := d.command &^ (veml6070BitAck | veml6070BitAckThd)
	if enabled {
		cmd |= veml6070BitAck
	}
	if thresholdSteps == 145 {
		cmd |= veml6070BitAckThd
	}
	return d.writeCommand(cmd)
}

// Command returns the last written command byte (the chip has no read-back; 0x06 after Init).
func (d *VEML6070Full) Command() byte {
	return d.command
}

// OnInterrupt subscribes to ACK assertions (falling edge on the ACK line). Uses the connection's
// IntPin if wired, otherwise a polling goroutine that reads the ARA. On an edge the ARA is read
// (when available) to release the line; the callback receives 1 when the sensor answered.
// Returns ErrVEML6070Unsupported if there is neither an IntPin nor an ARA connection.
func (d *VEML6070Full) OnInterrupt(callback func(uint8)) error {
	pin := d.conn.IntPin()
	if pin == nil && d.ara == nil {
		return ErrVEML6070Unsupported
	}
	_ = d.OffInterrupt()
	d.mu.Lock()
	d.callback = callback
	if pin == nil {
		poll := connection.NewDefaultPollingInputPin()
		d.pollPin = poll
		pin = poll
	}
	d.mu.Unlock()

	unsub := pin.OnEdge(connection.Falling, func() { d.handleEdge() })
	d.mu.Lock()
	d.unsubscribe = unsub
	d.mu.Unlock()
	return nil
}

// OffInterrupt unsubscribes and stops delivery.
func (d *VEML6070Full) OffInterrupt() error {
	d.mu.Lock()
	unsub := d.unsubscribe
	d.unsubscribe = nil
	d.callback = nil
	poll := d.pollPin
	d.pollPin = nil
	d.mu.Unlock()

	if unsub != nil {
		unsub()
	}
	if poll != nil {
		return poll.Close()
	}
	return nil
}

// PollInterrupt reads the Alert Response Address once, which releases ACK. Returns 1 if a device
// acknowledged the read (the VEML6070 was alerting), 0 otherwise, or ErrVEML6070Unsupported
// without an ARA connection.
func (d *VEML6070Full) PollInterrupt() (uint8, error) {
	if d.ara == nil {
		return 0, ErrVEML6070Unsupported
	}
	if _, err := d.ara.Read(1); err != nil {
		return 0, nil
	}
	return 1, nil
}

// EnableInterrupt enables the ACK output with a threshold (SetAck(true, thresholdSteps)).
func (d *VEML6070Full) EnableInterrupt(thresholdSteps int) error {
	return d.SetAck(true, thresholdSteps)
}

// DisableInterrupt disables the ACK output (ACK = 0; the threshold bit is kept).
func (d *VEML6070Full) DisableInterrupt() error {
	return d.writeCommand(d.command &^ veml6070BitAck)
}

func (d *VEML6070Full) handleEdge() {
	var status uint8 = 1
	if d.ara != nil {
		s, err := d.PollInterrupt()
		if err != nil {
			return
		}
		status = s
	}
	d.mu.Lock()
	cb := d.callback
	d.mu.Unlock()
	if status != 0 && cb != nil {
		cb(status)
	}
}
