#pragma once
#include <stdint.h>
#include "HX710A.h"

// See HX710A.h: the HX710B shares HX711Minimal and HX710FullBase; only its 26-pulse reading
// (DVDD−AVDD instead of temperature) differs.

/** @brief HX710B 24-bit ADC — minimal interface.
 *
 * Reads signed 24-bit ADC values from the single differential input
 * (INN/INP) at the chip's fixed Gain 128, 10 SPS default. No configuration
 * beyond the connection is required. The first post-power-up conversion is
 * discarded during construction.
 *
 * @tparam Connection HX711 connection type (HX711Connection, HX711ConnectionLinux,
 *                   or HX711ConnectionZephyr) — the HX710B reuses the HX711 transport.
 */
template<typename Connection>
class HX710BMinimal : public HX711Minimal<Connection> {
public:
    /** @brief Initialize and discard the first post-power-up conversion.
     *  @param connection Reference to a configured HX711 connection.
     */
    explicit HX710BMinimal(Connection& connection) : HX711Minimal<Connection>(connection) {}
};

/** @brief HX710B full interface — extends HX710BMinimal with rate selection,
 *  tare, calibration, supply-difference monitoring, and power management.
 *
 * The HX710B has no software-selectable gain and no second input channel —
 * unlike the HX711, only the output rate (10 or 40 SPS) is selectable for
 * the differential-input reading. Pulse count 26 reads the DVDD−AVDD
 * supply-voltage difference for battery-monitoring applications.
 *
 * @tparam Connection HX711 connection type.
 */
template<typename Connection>
class HX710BFull : public HX710FullBase<Connection> {
public:
    /** @brief Initialize with default 10 SPS rate, offset 0, and scale 1.0.
     *  @param connection Reference to a configured HX711 connection.
     */
    explicit HX710BFull(Connection& connection) : HX710FullBase<Connection>(connection) {}

    /** @brief Block until data is ready and return the raw DVDD−AVDD code.
     *
     *  Clocks 26 pulses (DVDD−AVDD channel, 40 Hz). This is **not** a
     *  calibrated volts value — the datasheet gives no LSB-to-volts scale
     *  factor for this reading; it is described only qualitatively as
     *  usable for battery-voltage detection. Use for relative drift
     *  tracking against a known-good baseline, or calibrate against a
     *  reference voltmeter for absolute readings.
     *
     *  @return Signed 24-bit raw ADC code from the supply-difference channel.
     */
    int32_t read_supply_diff_raw() { return this->_connection.read_raw(26); }
};
