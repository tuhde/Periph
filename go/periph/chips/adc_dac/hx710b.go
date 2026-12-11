// Package adcdac contains drivers for ADC and DAC chips.
package adcdac

import (
	"fmt"

	"github.com/tuhde/Periph/go/periph/connection"
)

// HX710B output rate values accepted by SetRate.
//
// The HX710B has a single, fixed-gain (128) differential input — unlike
// the HX711, there is no channel or gain selection, only the output rate.
const (
	HX710BRate10SPS uint8 = 10
	HX710BRate40SPS uint8 = 40
)

// HX710B pulses-per-conversion. The HX710B implicitly programs the next
// conversion's reading type and rate via the number of extra clock pulses
// issued past the 24 data bits: 25 → differential input at 10 Hz, 26 →
// DVDD−AVDD supply-difference at 40 Hz, 27 → differential input at 40 Hz.
const (
	hx710bPulses10SPS      uint8 = 25
	hx710bPulsesSupplyDiff uint8 = 26
	hx710bPulses40SPS      uint8 = 27
)

// HX710BError is returned by HX710B operations.
type HX710BError struct {
	Op  string
	Got uint8
}

func (e *HX710BError) Error() string {
	switch e.Op {
	case "invalid_rate":
		return fmt.Sprintf("hx710b: invalid rate %d (must be 10 or 40)", e.Got)
	default:
		return fmt.Sprintf("hx710b: %s", e.Op)
	}
}

// HX710BMinimal is the HX710B 24-bit ADC driver — minimal interface (alias of HX711Minimal).
//
// Reads signed 24-bit ADC values from the single differential input at the chip's fixed Gain 128,
// 10 SPS. The HX710B clocks like the HX711 (25 pulses = differential input), so the HX711 minimal
// driver is reused; the first post-power-up conversion is discarded during construction.
type HX710BMinimal = HX711Minimal

// NewHX710BMinimal creates a new HX710BMinimal bound to the given HX711
// connection. Discards the first post-power-up conversion so the next
// read returns a valid result.
func NewHX710BMinimal(t connection.HX711Conn) (*HX710BMinimal, error) {
	return NewHX711Minimal(t)
}

// HX710BFull is the HX710B 24-bit ADC driver — full interface. Extends
// HX710BMinimal with output rate selection, multi-sample averaging, tare
// offset, scale factor, supply-difference monitoring, and power management.
//
// Embeds HX710BMinimal to inherit IsReady, and the full-interface logic it shares with the HX711
// (averaging, tare, scale, power management).
type HX710BFull struct {
	*HX710BMinimal
	hx711Core
}

// NewHX710BFull creates a new HX710BFull with default 10 SPS rate, offset
// 0, and scale 1.0. Discards the first post-power-up conversion.
func NewHX710BFull(t connection.HX711Conn) (*HX710BFull, error) {
	m, err := NewHX710BMinimal(t)
	if err != nil {
		return nil, err
	}
	return &HX710BFull{HX710BMinimal: m, hx711Core: newHX711Core(t, "hx710b")}, nil
}

// ReadRaw blocks until data is ready and returns a signed 24-bit ADC
// value using the currently selected output rate.
func (d *HX710BFull) ReadRaw() (int32, error) {
	return d.readRaw()
}

// SetRate selects the differential-input output rate.
//
// 10 or 40 samples per second. Issues one dummy read to apply the new
// rate before returning.
func (d *HX710BFull) SetRate(rate uint8) error {
	switch rate {
	case HX710BRate10SPS:
		return d.setPulses(hx710bPulses10SPS)
	case HX710BRate40SPS:
		return d.setPulses(hx710bPulses40SPS)
	}
	return &HX710BError{Op: "invalid_rate", Got: rate}
}

// ReadSupplyDiffRaw blocks until data is ready and returns the raw
// DVDD−AVDD supply-difference code (26 pulses, 40 Hz). This is not a
// calibrated volts value — the datasheet gives no LSB-to-volts scale
// factor for this reading; it is described only qualitatively as usable
// for battery-voltage detection. Use for relative drift tracking against
// a known-good baseline, or calibrate against a reference voltmeter for
// absolute readings.
func (d *HX710BFull) ReadSupplyDiffRaw() (int32, error) {
	return d.conn.ReadRaw(int(hx710bPulsesSupplyDiff))
}
