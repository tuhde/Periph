// Package adcdac contains drivers for ADC and DAC converter chips.
package adcdac

import (
	"fmt"

	"github.com/tuhde/Periph/go/periph/connection"
)

// HX711 gain values accepted by SetGain.
//
// HX711Gain128 and HX711Gain64 select Channel A; HX711Gain32 selects
// Channel B (fixed gain).
const (
	HX711Gain128 uint8 = 128
	HX711Gain64  uint8 = 64
	HX711Gain32  uint8 = 32
)

// HX711 pulses-per-conversion corresponding to each gain. The HX711
// implicitly programs the next conversion's channel and gain via the
// number of extra clock pulses issued past the 24 data bits.
const (
	hx711Pulses128 uint8 = 25
	hx711Pulses64  uint8 = 27
	hx711Pulses32  uint8 = 26
)

// HX711Error is returned by HX711 operations.
type HX711Error struct {
	Op  string
	Got uint8
}

func (e *HX711Error) Error() string {
	switch e.Op {
	case "invalid_gain":
		return fmt.Sprintf("hx711: invalid gain %d (must be 128, 64, or 32)", e.Got)
	default:
		return fmt.Sprintf("hx711: %s", e.Op)
	}
}

// HX711Minimal is the HX711 24-bit ADC driver — minimal interface.
//
// Reads signed 24-bit ADC values from Channel A at Gain 128. The
// first post-power-up conversion is discarded during construction.
//
// The driver accepts a `*HX711Connection` that handles the underlying
// 2-wire bit-bang protocol; this class adds gain selection, multi-sample
// averaging, tare offset capture, scale factor calibration, and power
// management on top of the Minimal API.
type HX711Minimal struct {
	connection connection.HX711Conn
}

// NewHX711Minimal creates a new HX711Minimal bound to the given HX711
// connection. Discards the first post-power-up conversion so the next
// read returns a valid result.
func NewHX711Minimal(t connection.HX711Conn) (*HX711Minimal, error) {
	d := &HX711Minimal{connection: t}
	if _, err := d.connection.ReadRaw(int(hx711Pulses128)); err != nil {
		return nil, err
	}
	return d, nil
}

// IsReady returns true if DOUT is LOW (a conversion result is available).
//
// Non-blocking.
func (d *HX711Minimal) IsReady() (bool, error) {
	return d.connection.IsReady()
}

// ReadRaw blocks until data is ready and returns a signed 24-bit ADC
// value from Channel A at Gain 128.
func (d *HX711Minimal) ReadRaw() (int32, error) {
	return d.connection.ReadRaw(int(hx711Pulses128))
}

// hx711Core is the state and logic shared by HX711Full, HX710AFull and HX710BFull: the pulse count of the
// selected channel / gain / rate, multi-sample averaging, tare, scale calibration and power management. The
// chips differ only in what the pulse count selects; name prefixes the error messages ("hx711", "hx710a", …).
type hx711Core struct {
	conn   connection.HX711Conn
	name   string
	pulses uint8
	offset int32
	scale  float32
}

func newHX711Core(t connection.HX711Conn, name string) hx711Core {
	return hx711Core{conn: t, name: name, pulses: hx711Pulses128, scale: 1.0}
}

func (c *hx711Core) readRaw() (int32, error) {
	return c.conn.ReadRaw(int(c.pulses))
}

// setPulses stores a pulse count and applies it with one dummy read.
func (c *hx711Core) setPulses(p uint8) error {
	c.pulses = p
	_, err := c.conn.ReadRaw(int(p))
	return err
}

// ReadAverage returns the average of `times` raw ADC readings.
func (c *hx711Core) ReadAverage(times uint8) (int32, error) {
	if times == 0 {
		return 0, fmt.Errorf("%s: times must be > 0", c.name)
	}
	var total int64
	for i := uint8(0); i < times; i++ {
		v, err := c.readRaw()
		if err != nil {
			return 0, err
		}
		total += int64(v)
	}
	return int32(total / int64(times)), nil
}

// Tare captures the current average reading as the zero offset.
func (c *hx711Core) Tare(times uint8) error {
	avg, err := c.ReadAverage(times)
	if err != nil {
		return err
	}
	c.offset = avg
	return nil
}

// GetOffset returns the current tare offset.
func (c *hx711Core) GetOffset() int32 {
	return c.offset
}

// SetScale sets the calibration scale factor.
//
// Calibrate with a known weight: `factor = (read_average() - offset) / known_weight`.
func (c *hx711Core) SetScale(factor float32) {
	c.scale = factor
}

// GetScale returns the current scale factor.
func (c *hx711Core) GetScale() float32 {
	return c.scale
}

// ReadWeight returns the calibrated weight in the units defined by the
// scale factor. Computes `(read_average(times) - offset) / scale`.
func (c *hx711Core) ReadWeight(times uint8) (float32, error) {
	avg, err := c.ReadAverage(times)
	if err != nil {
		return 0, err
	}
	return float32(avg-c.offset) / c.scale, nil
}

// PowerDown holds PD_SCK HIGH for >60 µs to put the chip into
// power-down mode.
func (c *hx711Core) PowerDown() error {
	return c.conn.PowerDown()
}

// PowerUp drives PD_SCK LOW to reset the chip to its default input (HX711: Channel A, Gain 128;
// HX710A/B: differential input, 10 SPS) and discards the first post-reset conversion.
func (c *hx711Core) PowerUp() error {
	if err := c.conn.PowerUp(); err != nil {
		return err
	}
	return c.setPulses(hx711Pulses128)
}

// HX711Full is the HX711 24-bit ADC driver — full interface. Extends
// HX711Minimal with gain, multi-sample averaging, tare offset, scale
// factor, and power management.
//
// Embeds HX711Minimal to inherit IsReady and the constructor, and the shared
// full-interface logic (averaging, tare, scale, power management).
type HX711Full struct {
	*HX711Minimal
	hx711Core
}

// NewHX711Full creates a new HX711Full with default gain 128, offset 0,
// and scale 1.0. Discards the first post-power-up conversion.
func NewHX711Full(t connection.HX711Conn) (*HX711Full, error) {
	m, err := NewHX711Minimal(t)
	if err != nil {
		return nil, err
	}
	return &HX711Full{HX711Minimal: m, hx711Core: newHX711Core(t, "hx711")}, nil
}

// ReadRaw blocks until data is ready and returns a signed 24-bit ADC
// value using the currently selected channel and gain.
func (d *HX711Full) ReadRaw() (int32, error) {
	return d.readRaw()
}

// SetGain selects the input channel and gain.
//
// Gain 128 and 64 use Channel A; gain 32 uses Channel B. Issues one
// dummy read to apply the new gain before returning.
func (d *HX711Full) SetGain(gain uint8) error {
	switch gain {
	case HX711Gain128:
		return d.setPulses(hx711Pulses128)
	case HX711Gain64:
		return d.setPulses(hx711Pulses64)
	case HX711Gain32:
		return d.setPulses(hx711Pulses32)
	}
	return &HX711Error{Op: "invalid_gain", Got: gain}
}
