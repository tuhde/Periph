#pragma once
#include <stdint.h>
#include "HX711.h"

// The HX710A and HX710B clock like the HX711 (same transport and pulse protocol); they differ in what
// the pulse counts select. HX710AMinimal reuses HX711Minimal; the full classes share HX711FullBase plus
// the rate selection of HX710FullBase below.

/** @brief HX710A 24-bit ADC — minimal interface.
 *
 * Reads signed 24-bit ADC values from the single differential input
 * (INN/INP) at the chip's fixed Gain 128, 10 SPS default. No configuration
 * beyond the connection is required. The first post-power-up conversion is
 * discarded during construction.
 *
 * @tparam Connection HX711 connection type (HX711Connection, HX711ConnectionLinux,
 *                   or HX711ConnectionZephyr) — the HX710A reuses the HX711 transport.
 */
template<typename Connection>
class HX710AMinimal : public HX711Minimal<Connection> {
public:
    /** @brief Initialize and discard the first post-power-up conversion.
     *  @param connection Reference to a configured HX711 connection.
     */
    explicit HX710AMinimal(Connection& connection) : HX711Minimal<Connection>(connection) {}
};

/** @brief Shared full interface of the HX710A and HX710B: HX711FullBase plus output-rate selection
 *  (10 SPS = 25 pulses, 40 SPS = 27 pulses).
 *
 * @tparam Connection HX711 connection type.
 */
template<typename Connection>
class HX710FullBase : public HX711FullBase<Connection> {
public:
    explicit HX710FullBase(Connection& connection) : HX711FullBase<Connection>(connection) {}

    /** @brief Select the differential-input output rate.
     *
     *  Issues one dummy read to apply the new rate before returning.
     *
     *  @param rate 10 or 40 (samples per second); ignored if neither.
     */
    void set_rate(uint8_t rate) {
        if      (rate == 10) this->_select(25);
        else if (rate == 40) this->_select(27);
    }
};

/** @brief HX710A full interface — extends HX710AMinimal with rate selection,
 *  tare, calibration, temperature, and power management.
 *
 * The HX710A has no software-selectable gain and no second input channel —
 * unlike the HX711, only the output rate (10 or 40 SPS) is selectable for
 * the differential-input reading.
 *
 * @tparam Connection HX711 connection type.
 */
template<typename Connection>
class HX710AFull : public HX710FullBase<Connection> {
public:
    /** @brief Initialize with default 10 SPS rate, offset 0, and scale 1.0.
     *  @param connection Reference to a configured HX711 connection.
     */
    explicit HX710AFull(Connection& connection) : HX710FullBase<Connection>(connection) {}

    /** @brief Block until data is ready and return the raw on-chip temperature code.
     *
     *  Clocks 26 pulses (temperature channel, 40 Hz). This is **not** a
     *  calibrated degrees-Celsius value — the datasheet gives only a typical
     *  resolution of ~20.4 LSB/°C and states offset and gain vary
     *  significantly chip-to-chip. Use for relative drift tracking, or
     *  calibrate against a reference thermometer for absolute readings.
     *
     *  @return Signed 24-bit raw ADC code from the temperature sensor.
     */
    int32_t read_temperature_raw() { return this->_connection.read_raw(26); }
};
