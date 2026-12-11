package adcdac

import (
	"fmt"

	"github.com/tuhde/Periph/go/periph/connection"
)

// HX710A output rate values accepted by SetRate.
//
// The HX710A has a single, fixed-gain (128) differential input — unlike
// the HX711, there is no channel or gain selection, only the output rate.
const (
	HX710ARate10SPS uint8 = 10
	HX710ARate40SPS uint8 = 40
)

// HX710A pulses-per-conversion. The HX710A implicitly programs the next
// conversion's reading type and rate via the number of extra clock pulses
// issued past the 24 data bits: 25 → differential input at 10 Hz, 26 →
// temperature at 40 Hz, 27 → differential input at 40 Hz.
const (
	hx710aPulses10SPS uint8 = 25
	hx710aPulsesTemp  uint8 = 26
	hx710aPulses40SPS uint8 = 27
)

// HX710AError is returned by HX710A operations.
type HX710AError struct {
	Op  string
	Got uint8
}

func (e *HX710AError) Error() string {
	switch e.Op {
	case "invalid_rate":
		return fmt.Sprintf("hx710a: invalid rate %d (must be 10 or 40)", e.Got)
	default:
		return fmt.Sprintf("hx710a: %s", e.Op)
	}
}

// HX710AMinimal is the HX710A 24-bit ADC driver — minimal interface (alias of HX711Minimal).
//
// Reads signed 24-bit ADC values from the single differential input at the chip's fixed Gain 128,
// 10 SPS. The HX710A clocks like the HX711 (25 pulses = differential input), so the HX711 minimal
// driver is reused; the first post-power-up conversion is discarded during construction.
type HX710AMinimal = HX711Minimal

// NewHX710AMinimal creates a new HX710AMinimal bound to the given HX711
// connection. Discards the first post-power-up conversion so the next
// read returns a valid result.
func NewHX710AMinimal(t connection.HX711Conn) (*HX710AMinimal, error) {
	return NewHX711Minimal(t)
}

// HX710AFull is the HX710A 24-bit ADC driver — full interface. Extends
// HX710AMinimal with output rate selection, multi-sample averaging, tare
// offset, scale factor, temperature, and power management.
//
// Embeds HX710AMinimal to inherit IsReady, and the full-interface logic it shares with the HX711
// (averaging, tare, scale, power management).
type HX710AFull struct {
	*HX710AMinimal
	hx711Core
}

// NewHX710AFull creates a new HX710AFull with default 10 SPS rate, offset
// 0, and scale 1.0. Discards the first post-power-up conversion.
func NewHX710AFull(t connection.HX711Conn) (*HX710AFull, error) {
	m, err := NewHX710AMinimal(t)
	if err != nil {
		return nil, err
	}
	return &HX710AFull{HX710AMinimal: m, hx711Core: newHX711Core(t, "hx710a")}, nil
}

// ReadRaw blocks until data is ready and returns a signed 24-bit ADC
// value using the currently selected output rate.
func (d *HX710AFull) ReadRaw() (int32, error) {
	return d.readRaw()
}

// SetRate selects the differential-input output rate.
//
// 10 or 40 samples per second. Issues one dummy read to apply the new
// rate before returning.
func (d *HX710AFull) SetRate(rate uint8) error {
	switch rate {
	case HX710ARate10SPS:
		return d.setPulses(hx710aPulses10SPS)
	case HX710ARate40SPS:
		return d.setPulses(hx710aPulses40SPS)
	}
	return &HX710AError{Op: "invalid_rate", Got: rate}
}

// ReadTemperatureRaw blocks until data is ready and returns the raw
// on-chip temperature code (26 pulses, 40 Hz). This is not a calibrated
// degrees-Celsius value — the datasheet gives only a typical resolution
// of ~20.4 LSB/°C and states offset and gain vary significantly
// chip-to-chip. Use for relative drift tracking, or calibrate against a
// reference thermometer for absolute readings.
func (d *HX710AFull) ReadTemperatureRaw() (int32, error) {
	return d.conn.ReadRaw(int(hx710aPulsesTemp))
}
