'use strict';

const { HX711Minimal, HX711FullBase } = require('./hx711');

// The HX710A and HX710B clock like the HX711; they differ only in what the pulse counts select.

const RATE_TO_PULSES = { 10: 25, 40: 27 };

/**
 * HX710A 24-bit ADC — minimal interface.
 *
 * Reads signed 24-bit ADC values from the single differential input
 * (INN/INP) at the chip's fixed Gain 128, 10 SPS default. No configuration
 * beyond the connection is required. The first post-power-up conversion is
 * discarded during construction.
 */
class HX710AMinimal extends HX711Minimal {}

/**
 * Shared full interface of the HX710A and HX710B: HX711FullBase plus output-rate
 * selection (10 SPS = 25 pulses, 40 SPS = 27 pulses).
 */
class HX710FullBase extends HX711FullBase {
    /**
     * Select the differential-input output rate.
     *
     * Issues one dummy read to apply the new rate before returning.
     *
     * @param {number} rate - 10 or 40 (samples per second).
     * @throws {Error} If rate is not 10 or 40.
     */
    setRate(rate) {
        this._select(RATE_TO_PULSES, rate, 'rate must be 10 or 40');
    }
}

/**
 * HX710A full interface — extends HX710AMinimal with rate selection, tare,
 * calibration, temperature, and power management.
 *
 * The HX710A has no software-selectable gain and no second input channel —
 * unlike the HX711, only the output rate (10 or 40 SPS) is selectable for
 * the differential-input reading.
 */
class HX710AFull extends HX710FullBase {
    /**
     * Block until data is ready and return the raw on-chip temperature code.
     *
     * Clocks 26 pulses (temperature channel, 40 Hz). This is **not** a
     * calibrated degrees-Celsius value — the datasheet gives only a typical
     * resolution of ~20.4 LSB/°C and states offset and gain vary
     * significantly chip-to-chip. Use for relative drift tracking, or
     * calibrate against a reference thermometer for absolute readings.
     *
     * @returns {number} Signed 24-bit raw ADC code from the temperature sensor.
     */
    readTemperatureRaw() {
        return this._conn.readRaw(26);
    }
}

module.exports = { HX710AMinimal, HX710AFull, HX710FullBase };
