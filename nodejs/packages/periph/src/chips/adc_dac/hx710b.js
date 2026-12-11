'use strict';

const { HX711Minimal } = require('./hx711');
const { HX710FullBase } = require('./hx710a');

/**
 * HX710B 24-bit ADC — minimal interface.
 *
 * Reads signed 24-bit ADC values from the single differential input
 * (INN/INP) at the chip's fixed Gain 128, 10 SPS default. No configuration
 * beyond the connection is required. The first post-power-up conversion is
 * discarded during construction.
 */
class HX710BMinimal extends HX711Minimal {}

/**
 * HX710B full interface — extends HX710BMinimal with rate selection, tare,
 * calibration, supply-difference monitoring, and power management.
 *
 * The HX710B has no software-selectable gain and no second input channel —
 * unlike the HX711, only the output rate (10 or 40 SPS) is selectable for
 * the differential-input reading. Pulse count 26 reads the DVDD−AVDD
 * supply-voltage difference for battery-monitoring applications.
 */
class HX710BFull extends HX710FullBase {
    /**
     * Block until data is ready and return the raw DVDD−AVDD code.
     *
     * Clocks 26 pulses (DVDD−AVDD channel, 40 Hz). This is **not** a
     * calibrated volts value — the datasheet gives no LSB-to-volts scale
     * factor for this reading; it is described only qualitatively as
     * usable for battery-voltage detection. Use for relative drift
     * tracking against a known-good baseline, or calibrate against a
     * reference voltmeter for absolute readings.
     *
     * @returns {number} Signed 24-bit raw ADC code from the supply-difference channel.
     */
    readSupplyDiffRaw() {
        return this._conn.readRaw(26);
    }
}

module.exports = { HX710BMinimal, HX710BFull };
