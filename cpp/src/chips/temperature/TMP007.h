#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/InputPin.h"

/** @brief TMP007 contactless infrared thermopile temperature sensor (Texas Instruments) — minimal interface.
 *
 *  Measures the thermopile voltage and its own die temperature and computes
 *  the object temperature on chip with factory calibration coefficients.
 *  Object and die temperature are 14-bit values with 0.03125 °C/LSB (range
 *  ±256 °C). All registers are 16-bit big-endian words behind a 1-byte
 *  pointer. Eight addresses (0x40–0x47) via ADR1/ADR0.
 *
 *  init() verifies the device ID (0x0078) and leaves the power-on
 *  configuration untouched (conversion on, 4 averages, transient correction
 *  on, ALERT enabled with no flag enabled). The first temperature read after
 *  init() waits for the first conversion.
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class TMP007Minimal {
public:
    /** @brief Default 7-bit I²C address (ADR1 = ADR0 = GND). Valid range 0x40–0x47. */
    static constexpr uint8_t I2C_ADDRESS = 0x40;

    explicit TMP007Minimal(RegisterConnection& connection);

    /** @brief Read DEVICE_ID and check it.
     *  @return true if the device ID is 0x0078. */
    bool init();

    /** @brief Read the object temperature (waits for the first conversion on the first call).
     *  @return Object temperature in °C (0.03125 °C resolution), or NAN if the
     *          result is flagged invalid (nDV). */
    float objectTemperature();

    /** @brief Read the die (sensor package) temperature.
     *  @return Die temperature in °C (0.03125 °C resolution). */
    float dieTemperature();

protected:
    static constexpr uint8_t REG_SENSOR_VOLTAGE = 0x00;
    static constexpr uint8_t REG_TDIE           = 0x01;
    static constexpr uint8_t REG_CONFIG         = 0x02;
    static constexpr uint8_t REG_TOBJ           = 0x03;
    static constexpr uint8_t REG_STATUS         = 0x04;
    static constexpr uint8_t REG_STATUS_MASK    = 0x05;
    static constexpr uint8_t REG_TOBJ_HIGH      = 0x06;
    static constexpr uint8_t REG_TOBJ_LOW       = 0x07;
    static constexpr uint8_t REG_TDIE_HIGH      = 0x08;
    static constexpr uint8_t REG_TDIE_LOW       = 0x09;
    static constexpr uint8_t REG_DEVICE_ID      = 0x1F;

    RegisterConnection& _connection;
    bool _ready = false;

    uint16_t _readWord(uint8_t reg);
    void _writeWord(uint8_t reg, uint16_t value);
    void _waitReady();
};

/** @brief TMP007 full interface — extends Minimal with the conversion rate,
 *  transient correction, power-down and reset, raw counts, thermopile voltage,
 *  status flags, the four temperature limits, the alert mode, the (volatile)
 *  calibration coefficients and the ALERT interrupt API.
 *
 *  Every configuration change is a read-modify-write on the chip's CONFIG or
 *  STATUS_MASK register. The nonvolatile memory store command is deliberately
 *  not supported.
 *
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class TMP007Full : public TMP007Minimal {
public:
    /** @brief Interrupt sources: bit positions in STATUS and STATUS_MASK. */
    static constexpr uint16_t SOURCE_CONVERSION_READY = 0x4000;
    static constexpr uint16_t SOURCE_OBJECT_HIGH      = 0x2000;
    static constexpr uint16_t SOURCE_OBJECT_LOW       = 0x1000;
    static constexpr uint16_t SOURCE_DIE_HIGH         = 0x0800;
    static constexpr uint16_t SOURCE_DIE_LOW          = 0x0400;
    static constexpr uint16_t SOURCE_DATA_INVALID     = 0x0200;
    static constexpr uint16_t SOURCE_MEMORY_CORRUPT   = 0x0100;

    /** @brief Calibration coefficients of the on-chip math engine. */
    struct Coefficients {
        float s0, a1, a2, b0, b1, b2, c2, tc0, tc1;
    };

    /** @brief Index of one coefficient for setCoefficient(). */
    enum Coefficient : uint8_t {
        COEFF_S0, COEFF_A1, COEFF_A2, COEFF_B0, COEFF_B1, COEFF_B2, COEFF_C2, COEFF_TC0, COEFF_TC1
    };

    explicit TMP007Full(RegisterConnection& connection);

    /** @brief Set the conversion rate / averaging (CR) and restart the conversion.
     *  @param rate 0..7 — 0: 1 avg 0.26 s, 1: 2 avg 0.51 s, 2: 4 avg 1.01 s (default),
     *              3: 8 avg 2.01 s, 4: 16 avg 4.01 s, 5: 1 avg per 1 s, 6: 2 avg per 4 s,
     *              7: 4 avg per 4 s.
     *  @return true if written, false for a rate above 7 (no write). */
    bool setConversionRate(uint8_t rate);

    /** @brief Seconds per result for the configured conversion rate (reads CONFIG).
     *  @return 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0 s. */
    float conversionTime();

    /** @brief Enable or disable the transient correction and output filter (TC).
     *  @param enable true to enable (default). */
    void setTransientCorrection(bool enable);

    /** @brief Enter power-down (MOD = 0); the registers keep their values. */
    void powerDown();

    /** @brief Resume conversions (MOD = 1); the first result follows after one conversion time. */
    void powerUp();

    /** @brief Software reset (RST): restores the power-on registers, then re-checks the device ID.
     *  @return true if the device ID is 0x0078 afterwards. */
    bool reset();

    /** @brief Read the thermopile voltage.
     *  @return Sensor voltage in V (156.25 nV/LSB, ±5.12 mV). */
    float sensorVoltage();

    /** @brief Read the raw object temperature count.
     *  @return Signed 14-bit count (0.03125 °C/LSB). */
    int16_t objectTemperatureRaw();

    /** @brief Read the raw die temperature count.
     *  @return Signed 14-bit count (0.03125 °C/LSB). */
    int16_t dieTemperatureRaw();

    /** @brief Report a finished conversion (CRTF); reading STATUS clears it.
     *  @return true if a new result is available. */
    bool dataReady();

    /** @brief Report whether the object temperature is valid (TOBJ bit 0, nDV = 0).
     *  @return true if valid. */
    bool dataValid();

    /** @brief Read the STATUS register (clears latched interrupt-mode flags).
     *  @return Register value (ALRTF, CRTF, OHF, OLF, LHF, LLF, nDVF, MCRPT, DOF in bits 15..7). */
    uint16_t readStatus();

    /** @brief Set the object temperature limits (OLF / OHF sources).
     *  @param low  Low limit in °C.
     *  @param high High limit in °C; both rounded to 0.5 °C and clamped to −256…+255.5 °C. */
    void setObjectLimits(float low, float high);
    /** @brief Read the object temperature limits.
     *  @param low  Receives the low limit in °C.
     *  @param high Receives the high limit in °C. */
    void getObjectLimits(float& low, float& high);

    /** @brief Set the die temperature limits (LLF / LHF sources).
     *  @param low  Low limit in °C.
     *  @param high High limit in °C; both rounded to 0.5 °C and clamped to −256…+255.5 °C. */
    void setDieLimits(float low, float high);
    /** @brief Read the die temperature limits.
     *  @param low  Receives the low limit in °C.
     *  @param high Receives the high limit in °C. */
    void getDieLimits(float& low, float& high);

    /** @brief Select the alert mode (INT/COMP).
     *  @param comparator true for comparator mode, false for interrupt mode (latched flags). */
    void setAlertMode(bool comparator);

    /** @brief Read the device ID register.
     *  @return 0x0078. */
    uint16_t deviceId();

    /** @brief Read the calibration coefficients.
     *  @param out Receives S0, A1, A2, B0, B1, B2, C2, TC0, TC1. */
    void getCoefficients(Coefficients& out);

    /** @brief Write one calibration coefficient to its volatile register
     *  (lost at reset; the nonvolatile store is not supported).
     *  @param which Coefficient index.
     *  @param value New value (rounded and clamped to the register range).
     *  @return false for an unknown index (no write). */
    bool setCoefficient(Coefficient which, float value);

    /** @brief Write all nine calibration coefficients to the volatile registers.
     *  @param coeffs Values for S0, A1, A2, B0, B1, B2, C2, TC0, TC1. */
    void setCoefficients(const Coefficients& coeffs);

    /** @brief Enable interrupt sources in STATUS_MASK and the ALERT pin (ALRTEN).
     *  @param source One or more SOURCE_* constants (bit-or).
     *  @return false if @p source holds other bits (no write). */
    bool enableInterrupt(uint16_t source);

    /** @brief Disable interrupt sources in STATUS_MASK.
     *  @param source One or more SOURCE_* constants (bit-or).
     *  @return false if @p source holds other bits (no write). */
    bool disableInterrupt(uint16_t source);

    /** @brief Read STATUS (clears latched interrupt-mode flags).
     *  @return The STATUS word; test it against the SOURCE_* masks. */
    uint16_t pollInterrupt();

    /** @brief Subscribe to ALERT edges (falling: the pin is active low).
     *
     *  Enable the wanted sources first with enableInterrupt(). Requires an
     *  InputPin — either @p intPin or connection.intPin().
     *
     *  @param callback Called with the STATUS word on every ALERT edge.
     *  @param intPin   Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint16_t status), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

protected:
    void _updateConfig(uint16_t clear, uint16_t set);
    float _getLimit(uint8_t reg);
    static uint16_t _encodeLimit(float celsius);

    void (*_callback)(uint16_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static TMP007Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
};
