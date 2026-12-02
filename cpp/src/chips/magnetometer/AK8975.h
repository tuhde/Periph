#pragma once
#include <stdint.h>
#include "../../connection/RegisterConnection.h"
#include "../../connection/InputPin.h"

/** @brief AK8975 3-axis magnetometer (Asahi Kasei Microdevices) — minimal interface.
 *
 *  Hall-sensor electronic compass: 13-bit output (0.3 µT/LSB typical, ±1229 µT) in a 16-bit
 *  two's-complement register, single-measurement mode (7.3 ms typical, 9 ms maximum). I²C
 *  addresses 0x0C–0x0F (CAD1/CAD0; the CSB pin must be tied to VID).
 *
 *  init() checks WIA (0x48) and reads the sensitivity-adjustment values ASAX/Y/Z through the
 *  fuse-ROM access mode, then returns the chip to power-down. read_field() starts a single
 *  measurement on every call (the chip returns to power-down by itself).
 *
 *  Errors: methods return false and last_error() gives the reason (one of the ERR_* values).
 *
 *  @param connection RegisterConnection (I²C, one register-address byte) bound to 0x0C–0x0F.
 *  The constructor does no bus access.
 */
class AK8975Minimal {
public:
    static constexpr int ERR_BUS = -1;      ///< I²C transfer failed
    static constexpr int ERR_ID = -2;       ///< WIA is not 0x48
    static constexpr int ERR_TIMEOUT = -3;  ///< DRDY not set within 20 ms
    static constexpr int ERR_ARG = -4;      ///< argument out of range
    static constexpr int ERR_OVERFLOW = -5; ///< ST2.HOFL: magnetic sensor overflow
    static constexpr int ERR_READ = -6;     ///< ST2.DERR: data read error

    static constexpr uint8_t ADDRESS = 0x0C;  ///< default I²C address (CAD1 = CAD0 = 0)

    static constexpr uint8_t REG_WIA = 0x00;
    static constexpr uint8_t REG_INFO = 0x01;
    static constexpr uint8_t REG_ST1 = 0x02;
    static constexpr uint8_t REG_HXL = 0x03;
    static constexpr uint8_t REG_ST2 = 0x09;
    static constexpr uint8_t REG_CNTL = 0x0A;
    static constexpr uint8_t REG_ASTC = 0x0C;
    static constexpr uint8_t REG_I2CDIS = 0x0F;
    static constexpr uint8_t REG_ASAX = 0x10;

    static constexpr uint8_t WIA_VALUE = 0x48;
    static constexpr uint8_t MODE_POWER_DOWN = 0x00;
    static constexpr uint8_t MODE_SINGLE = 0x01;
    static constexpr uint8_t MODE_SELF_TEST = 0x08;
    static constexpr uint8_t MODE_FUSE_ROM = 0x0F;

    /** @brief Construct the driver (no bus access).
     *  @param connection RegisterConnection bound to 0x0C–0x0F.
     */
    explicit AK8975Minimal(RegisterConnection& connection) : _connection(connection) {}
    virtual ~AK8975Minimal() = default;

    /** @brief Check WIA and read ASAX/Y/Z through the fuse-ROM access mode.
     *  @return true on success; false on a bus error or a wrong WIA.
     */
    bool init();

    /** @brief Measure the magnetic field (single measurement, ≤ 9 ms).
     *  @param x Receives the X field in µT (sensitivity-adjusted).
     *  @param y Receives the Y field in µT.
     *  @param z Receives the Z field in µT.
     *  @return true on success; false on a bus error, timeout (20 ms), HOFL or DERR.
     */
    bool read_field(float& x, float& y, float& z);

    /** @brief Reason of the last failure (one of the ERR_* values, 0 = none). */
    int last_error() const { return _error; }

protected:
    RegisterConnection& _connection;
    int _error = 0;
    uint8_t _asa[3] = {128, 128, 128};
    uint32_t _elapsedMs = 0;

    /** @brief Wait ms milliseconds (virtual so tests can skip the waits). */
    virtual void _delay(uint32_t ms);
    void _wait(uint32_t ms) { _elapsedMs += ms; _delay(ms); }

    bool _read_reg(uint8_t reg, uint8_t* buf, size_t len);
    bool _write_reg(uint8_t reg, uint8_t value);
    bool _wait_drdy();
    bool _read_data(int16_t raw[3]);
    bool _measure_raw(uint8_t mode, int16_t raw[3]);
    float _adjust(int16_t raw, int axis) const;
    void _field(const int16_t raw[3], float out[3]) const;
};

/** @brief AK8975 full interface — raw data, status, self-test, offset, heading, DRDY interrupt.
 *
 *  Extends AK8975Minimal.
 *
 *  @param connection RegisterConnection (I²C) bound to 0x0C–0x0F; an optional intPin() on DRDY
 *  is used by on_interrupt().
 */
class AK8975Full : public AK8975Minimal {
public:
    /** @brief Construct the driver (no bus access).
     *  @param connection RegisterConnection bound to 0x0C–0x0F.
     */
    explicit AK8975Full(RegisterConnection& connection) : AK8975Minimal(connection) {}

    /** @brief Measure the field with the software offset subtracted.
     *  @param x Receives X in µT.
     *  @param y Receives Y in µT.
     *  @param z Receives Z in µT.
     *  @return true on success.
     */
    bool read_field(float& x, float& y, float& z);

    /** @brief Measure and return the raw signed counts (no sensitivity adjustment).
     *  @param x Receives the X counts (−4096…+4095).
     *  @param y Receives the Y counts.
     *  @param z Receives the Z counts.
     *  @return true on success.
     */
    bool read_raw(int16_t& x, int16_t& y, int16_t& z);

    /** @brief Decode ST1 and ST2 (reading ST2 clears DRDY).
     *  @param drdy Receives ST1.DRDY.
     *  @param hofl Receives ST2.HOFL.
     *  @param derr Receives ST2.DERR.
     *  @return true on success.
     */
    bool read_status(bool& drdy, bool& hofl, bool& derr);

    /** @brief The fuse-ROM sensitivity-adjustment values read by init().
     *  @param asax Receives ASAX.
     *  @param asay Receives ASAY.
     *  @param asaz Receives ASAZ.
     */
    void read_sensitivity(uint8_t& asax, uint8_t& asay, uint8_t& asaz) const;

    /** @brief Compass heading from a fresh measurement (board flat).
     *  @param heading Receives the heading in degrees, 0–360.
     *  @param declinationDeg Magnetic declination added to the heading.
     *  @return true on success.
     */
    bool heading(float& heading, float declinationDeg = 0.0f);

    /** @brief Self-test with the internal magnetic source.
     *  @param passed Receives true if −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and −1000 ≤ Z ≤ −300.
     *  @param x Receives the sensitivity-adjusted X counts.
     *  @param y Receives the Y counts.
     *  @param z Receives the Z counts.
     *  @return true if the measurement completed (the verdict is in @p passed).
     */
    bool self_test(bool& passed, float& x, float& y, float& z);

    /** @brief Set power-down mode (CNTL = 0x00).
     *  @return true on success.
     */
    bool power_down();

    /** @brief Read the device ID (WIA, 0x48).
     *  @param id Receives WIA.
     *  @return true on success.
     */
    bool who_am_i(uint8_t& id);

    /** @brief Read the AKM device information register.
     *  @param info Receives INFO.
     *  @return true on success.
     */
    bool info(uint8_t& info);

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

    /** @brief Disable the I²C interface (writes 0x1B to I2CDIS; irreversible until power cycle).
     *  @param confirm Must be true.
     *  @return true on success; false (ERR_ARG) if @p confirm is false.
     */
    bool disable_i2c(bool confirm);

    /** @brief Report whether DRDY is set (reads ST1, does not clear it).
     *  @return true when a measurement has finished.
     */
    bool poll_interrupt();

    /** @brief Subscribe to DRDY (rising edge). Starts a single measurement now and another
     *  after every delivery; callback(x, y, z) receives the offset-corrected field in µT
     *  (the driver reads the data, which clears DRDY). Without a pin nothing is delivered
     *  (use poll_interrupt()).
     *  @param callback Called from the edge handler.
     *  @param intPin Optional InputPin on DRDY, else connection.intPin().
     */
    void on_interrupt(void (*callback)(float x, float y, float z), InputPin* intPin = nullptr);

    /** @brief Unsubscribe, stop delivery and enter power-down. */
    void off_interrupt();

private:
    float _offset[3] = {0.0f, 0.0f, 0.0f};
    void (*_callback)(float, float, float) = nullptr;
    InputPin* _intPinUsed = nullptr;
    static AK8975Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
};
