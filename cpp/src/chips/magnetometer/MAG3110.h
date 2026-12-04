#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/InputPin.h"

/** @brief MAG3110 3-axis magnetometer (Freescale / NXP Xtrinsic) — minimal interface.
 *
 *  ±1000 µT full scale, 16-bit signed output at 0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate
 *  with 16–128× oversampling, user offset registers, an 8-bit die temperature and a data-ready
 *  output (INT1, active high). I²C address 0x0E (the FXMS3110CD variant uses 0x0F).
 *
 *  init() checks WHO_AM_I (0xC4), enables the automatic magnetic sensor resets
 *  (CTRL_REG2 = 0x80) and starts continuous measurements at 80 Hz with OSR 16
 *  (CTRL_REG1 = 0x01); user offsets are applied (RAW = 0, offsets 0).
 *
 *  Errors: methods return false and last_error() gives the reason (one of the ERR_* values).
 *
 *  @param connection RegisterConnection (I²C, one register-address byte) bound to 0x0E.
 *  The constructor does no bus access.
 */
class MAG3110Minimal {
public:
    static constexpr int ERR_BUS = -1;      ///< I²C transfer failed
    static constexpr int ERR_ID = -2;       ///< WHO_AM_I is not 0xC4
    static constexpr int ERR_TIMEOUT = -3;  ///< ZYXDR (or Mag_RST clearing) timed out
    static constexpr int ERR_ARG = -4;      ///< argument out of range

    static constexpr uint8_t ADDRESS = 0x0E;  ///< default I²C address

    static constexpr uint8_t REG_DR_STATUS = 0x00;
    static constexpr uint8_t REG_OUT_X_MSB = 0x01;
    static constexpr uint8_t REG_WHO_AM_I = 0x07;
    static constexpr uint8_t REG_SYSMOD = 0x08;
    static constexpr uint8_t REG_OFF_X_MSB = 0x09;
    static constexpr uint8_t REG_DIE_TEMP = 0x0F;
    static constexpr uint8_t REG_CTRL_REG1 = 0x10;
    static constexpr uint8_t REG_CTRL_REG2 = 0x11;

    static constexpr uint8_t WHO_AM_I_VALUE = 0xC4;
    static constexpr uint8_t CTRL1_AC = 0x01;
    static constexpr uint8_t CTRL1_TM = 0x02;
    static constexpr uint8_t CTRL1_FR = 0x04;
    static constexpr uint8_t CTRL1_DEFAULT = 0x01;  ///< 80 Hz, OSR 16, active
    static constexpr uint8_t CTRL2_AUTO_MRST_EN = 0x80;
    static constexpr uint8_t CTRL2_RAW = 0x20;
    static constexpr uint8_t CTRL2_MAG_RST = 0x10;
    static constexpr uint8_t DR_ZYXDR = 0x08;

    /** @brief Construct the driver (no bus access).
     *  @param connection RegisterConnection bound to 0x0E.
     */
    explicit MAG3110Minimal(RegisterConnection& connection) : _connection(connection) {}
    virtual ~MAG3110Minimal() = default;

    /** @brief Check WHO_AM_I, write CTRL_REG2 = 0x80 and (through STANDBY) CTRL_REG1 = 0x01.
     *  @return true on success; false on a bus error or a wrong WHO_AM_I.
     */
    bool init();

    /** @brief Wait for new data (ZYXDR, timeout 100 ms at 80 Hz) and read the field.
     *  @param x Receives the X field in µT.
     *  @param y Receives the Y field in µT.
     *  @param z Receives the Z field in µT.
     *  @return true on success; false on a bus error or a timeout.
     */
    bool read_field(float& x, float& y, float& z);

    /** @brief Wait for new data and read the signed counts (0.10 µT each).
     *  @param x Receives the X counts.
     *  @param y Receives the Y counts.
     *  @param z Receives the Z counts.
     *  @return true on success; false on a bus error or a timeout.
     */
    bool read_raw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Reason of the last failure (one of the ERR_* values, 0 = none). */
    int last_error() const { return _error; }

protected:
    RegisterConnection& _connection;
    int _error = 0;
    bool _fast = false;
    bool _rawMode = false;
    uint32_t _timeoutMs = 100;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);

    bool _read_reg(uint8_t reg, uint8_t* buf, size_t len);
    bool _write_reg(uint8_t reg, uint8_t value);
    bool _wait_ready();
    bool _read_data(int16_t raw[3]);
    bool _read_raw(int16_t raw[3]);
    static void _to_ut(const int16_t raw[3], float out[3]);
};

/** @brief MAG3110 full interface — rate, modes, triggered measurement, fast read, raw mode,
 *  user offsets, die temperature, sensor reset, heading and the INT1 data-ready interrupt.
 *
 *  Extends MAG3110Minimal.
 *
 *  @param connection RegisterConnection (I²C) bound to 0x0E; its intPin() (INT1) is used by
 *  on_interrupt().
 */
class MAG3110Full : public MAG3110Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection RegisterConnection bound to 0x0E.
     */
    explicit MAG3110Full(RegisterConnection& connection) : MAG3110Minimal(connection) {}

    /** @brief Select the DR code whose ODR (80 / 2^(DR+OS) Hz) is nearest to odrHz. The chip
     *  passes through STANDBY and its mode is restored.
     *  @param odrHz Requested output data rate in Hz (> 0).
     *  @param oversampling 16, 32, 64 or 128.
     *  @return true on success; false (ERR_ARG) on an invalid argument.
     */
    bool set_rate(float odrHz, uint8_t oversampling = 16);

    /** @brief Read the output data rate and oversampling ratio from CTRL_REG1.
     *  @param odrHz Receives the ODR in Hz.
     *  @param oversampling Receives the oversampling ratio (16–128).
     *  @return true on success.
     */
    bool get_rate(float& odrHz, uint8_t& oversampling);

    /** @brief Enter STANDBY (AC ← 0).
     *  @return true on success.
     */
    bool standby();

    /** @brief Enter ACTIVE: continuous measurements at the programmed ODR (AC ← 1).
     *  @return true on success.
     */
    bool active();

    /** @brief Triggered single measurement from STANDBY (TM ← 1); the chip stays in STANDBY.
     *  @param x Receives X in µT.
     *  @param y Receives Y in µT.
     *  @param z Receives Z in µT.
     *  @return true on success; false on a bus error or a timeout.
     */
    bool trigger(float& x, float& y, float& z);

    /** @brief Enable or disable Fast Read (FR): only the MSB registers are read, so the
     *  resolution is 256 counts (25.6 µT). The chip passes through STANDBY.
     *  @param on true for 8-bit reads.
     *  @return true on success.
     */
    bool set_fast_read(bool on);

    /** @brief Select raw data (no user offset; the factory calibration stays applied).
     *  @param raw true sets the RAW bit.
     *  @return true on success.
     */
    bool set_raw_mode(bool raw);

    /** @brief Write the user offset registers (applied when RAW = 0).
     *  @param x X offset in counts (±10000).
     *  @param y Y offset in counts (±10000).
     *  @param z Z offset in counts (±10000).
     *  @return true on success; false (ERR_ARG) when an offset is out of range.
     */
    bool set_offsets(int16_t x, int16_t y, int16_t z);

    /** @brief Read the user offset registers.
     *  @param x Receives the X offset in counts.
     *  @param y Receives the Y offset in counts.
     *  @param z Receives the Z offset in counts.
     *  @return true on success.
     */
    bool get_offsets(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Hard-iron calibration: rotate the board through all orientations while it
     *  samples raw readings (RAW = 1); (max + min) / 2 per axis is stored in the offset
     *  registers and the previous RAW setting restored.
     *  @param samples Number of readings (at 80 Hz, 100 samples take 1.25 s).
     *  @param x Receives the stored X offset in counts.
     *  @param y Receives the stored Y offset in counts.
     *  @param z Receives the stored Z offset in counts.
     *  @return true on success; false (ERR_ARG) when samples is 0.
     */
    bool calibrate_offsets(uint16_t samples, int16_t& x, int16_t& y, int16_t& z);

    /** @brief Read the die temperature (1 °C/LSB, offset not trimmed).
     *  @param celsius Receives the temperature in °C.
     *  @return true on success.
     */
    bool read_temperature(float& celsius);

    /** @brief Read DR_STATUS (ZYXOW … XDR flags).
     *  @param status Receives DR_STATUS.
     *  @return true on success.
     */
    bool read_status(uint8_t& status);

    /** @brief One-shot magnetic sensor reset (Mag_RST); waits until it self-clears (100 ms).
     *  @return true on success; false on a bus error or a timeout.
     */
    bool sensor_reset();

    /** @brief Read the device ID (WHO_AM_I, 0xC4).
     *  @param id Receives WHO_AM_I.
     *  @return true on success.
     */
    bool who_am_i(uint8_t& id);

    /** @brief Compass heading from atan2(y, x) of a fresh reading (board level, no tilt
     *  compensation).
     *  @param heading Receives the heading in degrees, 0–360.
     *  @return true on success.
     */
    bool heading(float& heading);

    /** @brief Report whether ZYXDR is set (reads DR_STATUS only; does not clear INT1).
     *  @return true when new data is available.
     */
    bool poll_interrupt();

    /** @brief Subscribe to INT1 (rising edge); callback(x, y, z) receives the field in µT for
     *  every new sample (the driver reads the data, which clears INT1). Without a pin nothing
     *  is delivered (use poll_interrupt()).
     *  @param callback Called from the edge handler.
     *  @param intPin Optional InputPin on INT1, else connection.intPin().
     */
    void on_interrupt(void (*callback)(float x, float y, float z), InputPin* intPin = nullptr);

    /** @brief Unsubscribe from INT1. */
    void off_interrupt();

private:
    void (*_callback)(float, float, float) = nullptr;
    InputPin* _intPinUsed = nullptr;
    static MAG3110Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
    bool _write_ctrl1(uint8_t value);
    bool _write_ctrl2(uint8_t extra);
    bool _set_offsets(const int32_t off[3]);
};
