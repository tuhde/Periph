#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/OutputPin.h"

/** @brief IST8310 3-axis AMR magnetometer (iSentek) — minimal interface.
 *
 *  16-bit output at 3.3 LSB/µT (0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, on-chip
 *  set/reset, 1–200 Hz output data rate. I²C addresses 0x0C–0x0F (CAD0/CAD1; floating pins
 *  give 0x0E). The register map comes from open-source drivers (the public datasheet has
 *  none) and is unverified on hardware.
 *
 *  init() checks WAI (0x10) and applies 16-sample averaging (AVGCNTL = 0x24) and the normal
 *  pulse duration (PDCNTL = 0xC0). read_field() starts a single measurement on every call.
 *
 *  Errors: methods return false and last_error() gives the reason (one of the ERR_* values).
 *
 *  @param connection RegisterConnection (I²C, one register-address byte) bound to 0x0C–0x0F.
 *  The constructor does no bus access.
 */
class IST8310Minimal {
public:
    static constexpr int ERR_BUS = -1;      ///< I²C transfer failed
    static constexpr int ERR_ID = -2;       ///< WAI is not 0x10
    static constexpr int ERR_TIMEOUT = -3;  ///< DRDY not set within 50 ms
    static constexpr int ERR_ARG = -4;      ///< argument out of range
    static constexpr int ERR_NO_PIN = -5;   ///< reset_pin() without an RSTN pin

    static constexpr uint8_t ADDRESS = 0x0E;  ///< default I²C address (CAD0/CAD1 floating)

    static constexpr uint8_t REG_WAI = 0x00;
    static constexpr uint8_t REG_STAT1 = 0x02;
    static constexpr uint8_t REG_DATAX_L = 0x03;
    static constexpr uint8_t REG_CNTL1 = 0x0A;
    static constexpr uint8_t REG_CNTL2 = 0x0B;
    static constexpr uint8_t REG_AVGCNTL = 0x41;
    static constexpr uint8_t REG_PDCNTL = 0x42;

    static constexpr uint8_t WAI_VALUE = 0x10;
    static constexpr uint8_t CNTL1_SINGLE = 0x01;
    static constexpr uint8_t CNTL2_SRST = 0x01;
    static constexpr uint8_t AVGCNTL_DEFAULT = 0x24;
    static constexpr uint8_t PDCNTL_NORMAL = 0xC0;

    /** @brief Construct the driver (no bus access).
     *  @param connection RegisterConnection bound to 0x0C–0x0F.
     */
    explicit IST8310Minimal(RegisterConnection& connection) : _connection(connection) {}
    virtual ~IST8310Minimal() = default;

    /** @brief Check WAI and apply the AVGCNTL / PDCNTL defaults.
     *  @return true on success; false on a bus error or a wrong WAI.
     */
    bool init();

    /** @brief Measure the magnetic field (single measurement).
     *  @param x Receives the X field in µT.
     *  @param y Receives the Y field in µT.
     *  @param z Receives the Z field in µT.
     *  @return true on success; false on a bus error or a timeout (50 ms).
     */
    bool read_field(float& x, float& y, float& z);

    /** @brief Reason of the last failure (one of the ERR_* values, 0 = none). */
    int last_error() const { return _error; }

protected:
    RegisterConnection& _connection;
    int _error = 0;
    uint32_t _elapsedMs = 0;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);
    void _wait(uint32_t ms) { _elapsedMs += ms; _delay(ms); }

    bool _read_reg(uint8_t reg, uint8_t* buf, size_t len);
    bool _write_reg(uint8_t reg, uint8_t value);
    bool _apply_defaults();
    bool _measure_raw(int16_t raw[3]);
    static void _to_ut(const int16_t raw[3], float out[3]);
};

/** @brief IST8310 full interface — raw data, status, averaging, resets, offset and heading.
 *
 *  Extends IST8310Minimal.
 *
 *  @param connection RegisterConnection (I²C) bound to 0x0C–0x0F.
 *  @param rstPin Optional OutputPin driving RSTN (active low), used by reset_pin().
 */
class IST8310Full : public IST8310Minimal {
public:
    /** @brief Construct the driver (no bus access; drives RSTN high when given).
     *  @param connection RegisterConnection bound to 0x0C–0x0F.
     *  @param rstPin Optional OutputPin on RSTN (nullptr = not wired).
     */
    explicit IST8310Full(RegisterConnection& connection, OutputPin* rstPin = nullptr)
        : IST8310Minimal(connection), _rstPin(rstPin) {
        if (_rstPin) _rstPin->set(true);
    }

    /** @brief Measure the field with the software offset subtracted.
     *  @param x Receives X in µT.
     *  @param y Receives Y in µT.
     *  @param z Receives Z in µT.
     *  @return true on success.
     */
    bool read_field(float& x, float& y, float& z);

    /** @brief Measure and return the raw signed counts (3.3 LSB/µT).
     *  @param x Receives the X counts.
     *  @param y Receives the Y counts.
     *  @param z Receives the Z counts.
     *  @return true on success.
     */
    bool read_raw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Compass heading from a fresh measurement (sensor plane level).
     *  @param heading Receives the heading in degrees, 0–360.
     *  @param declinationDeg Magnetic declination added to the heading.
     *  @return true on success.
     */
    bool heading(float& heading, float declinationDeg = 0.0f);

    /** @brief Report whether a measurement is ready (STAT1 bit 0).
     *  @param ready Receives DRDY.
     *  @return true on success.
     */
    bool data_ready(bool& ready);

    /** @brief Report whether data was overwritten before being read (STAT1 bit 1).
     *  @param overrun Receives DOR.
     *  @return true on success.
     */
    bool data_overrun(bool& overrun);

    /** @brief Set the samples averaged per measurement (AVGCNTL).
     *  @param xzSamples Samples on X and Z: 1, 2, 4, 8 or 16.
     *  @param ySamples Samples on Y: 1, 2, 4, 8 or 16.
     *  @return true on success; false (ERR_ARG) on any other count.
     */
    bool set_averaging(uint8_t xzSamples, uint8_t ySamples);

    /** @brief Software reset (CNTL2 SRST), wait 50 ms, re-apply the Minimal defaults.
     *  @return true on success.
     */
    bool soft_reset();

    /** @brief Pulse RSTN low, wait 50 ms, re-apply the Minimal defaults.
     *  @return true on success; false (ERR_NO_PIN) without an RSTN pin.
     */
    bool reset_pin();

    /** @brief Read the device ID (WAI, 0x10).
     *  @param id Receives WAI.
     *  @return true on success.
     */
    bool who_am_i(uint8_t& id);

    /** @brief Set the software hard-iron offset subtracted by read_field().
     *  @param x X offset in µT.
     *  @param y Y offset in µT.
     *  @param z Z offset in µT.
     */
    void set_offset(float x, float y, float z) { _offset[0] = x; _offset[1] = y; _offset[2] = z; }

    /** @brief Get the software hard-iron offset.
     *  @param x Receives X in µT.
     *  @param y Receives Y in µT.
     *  @param z Receives Z in µT.
     */
    void get_offset(float& x, float& y, float& z) const { x = _offset[0]; y = _offset[1]; z = _offset[2]; }

    /** @brief Min/max hard-iron calibration; rotate the board while it runs. The offset (the
     *  midpoint of the range per axis) is stored and applied by read_field().
     *  @param seconds Duration of the calibration.
     *  @param x Receives the stored X offset in µT.
     *  @param y Receives the stored Y offset in µT.
     *  @param z Receives the stored Z offset in µT.
     *  @return true if at least one sample was valid.
     */
    bool calibrate(float seconds, float& x, float& y, float& z);

private:
    OutputPin* _rstPin;
    float _offset[3] = {0.0f, 0.0f, 0.0f};
};
