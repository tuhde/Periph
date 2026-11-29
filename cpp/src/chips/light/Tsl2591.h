#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief TSL2591 very-high-sensitivity ambient light sensor (ams OSRAM) — minimal interface.
 *
 *  Channel 0 responds to visible and infrared light, channel 1 to infrared; the two 16-bit
 *  integrating ADC counts are combined with the ams DN40 formula into lux (dynamic range about
 *  600 000 000 : 1). The I²C address is fixed at 0x29.
 *
 *  Every register access starts with the command byte `0xA0 | register`; the driver passes the
 *  command byte as the RegisterConnection register and reads both channels in one 4-byte block read
 *  (`0xB4`) so the pair belongs to one integration.
 *
 *  init() checks ID = 0x50, selects medium gain (≈ 25×) and 100 ms, enables the ALS and waits for
 *  STATUS.AVALID. Methods that read report failures through lastError() and return NAN / false.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Tsl2591Minimal {
public:
    /** @brief 7-bit I²C address (fixed). */
    static constexpr uint8_t I2C_ADDRESS = 0x29;
    /** @brief Value of the ID register. */
    static constexpr uint8_t DEVICE_ID = 0x50;

    /** @brief Low gain (1×), CONFIG.AGAIN = 00. */
    static constexpr uint8_t GAIN_LOW = 0x00;
    /** @brief Medium gain (≈ 25×), CONFIG.AGAIN = 01. */
    static constexpr uint8_t GAIN_MEDIUM = 0x10;
    /** @brief High gain (≈ 428×), CONFIG.AGAIN = 10. */
    static constexpr uint8_t GAIN_HIGH = 0x20;
    /** @brief Maximum gain (≈ 9876×), CONFIG.AGAIN = 11. */
    static constexpr uint8_t GAIN_MAX = 0x30;

    /** @brief 100 ms integration (full scale 36863). */
    static constexpr uint8_t ATIME_100MS = 0;
    /** @brief 200 ms integration. */
    static constexpr uint8_t ATIME_200MS = 1;
    /** @brief 300 ms integration. */
    static constexpr uint8_t ATIME_300MS = 2;
    /** @brief 400 ms integration. */
    static constexpr uint8_t ATIME_400MS = 3;
    /** @brief 500 ms integration. */
    static constexpr uint8_t ATIME_500MS = 4;
    /** @brief 600 ms integration. */
    static constexpr uint8_t ATIME_600MS = 5;

    /** @brief Error codes reported by lastError(). */
    static constexpr int ERR_NONE = 0;
    /** @brief A bus transfer was not acknowledged. */
    static constexpr int ERR_BUS = 1;
    /** @brief The ID register did not read 0x50 during init(). */
    static constexpr int ERR_ID = 2;
    /** @brief A channel count is at or above the full-scale count of the integration time. */
    static constexpr int ERR_SATURATED = 3;
    /** @brief An argument was out of range. */
    static constexpr int ERR_ARG = 4;
    /** @brief STATUS.AVALID did not come up within one integration time. */
    static constexpr int ERR_TIMEOUT = 5;

    /** @brief Scale for every wait in percent (default 100; tests set 0 to skip sleeps). */
    static unsigned waitPercent;

    /** @brief Construct the driver; no bus traffic until init().
     *  @param connection RegisterConnection pointing at the device. */
    explicit Tsl2591Minimal(RegisterConnection& connection) : _connection(connection) {}

    /** @brief Run the initialization sequence: check ID = 0x50, CONFIG ← 0x10 (medium gain, 100 ms),
     *  ENABLE ← 0x03 (PON | AEN), wait for STATUS.AVALID.
     *  @return true on success; false with lastError() = ERR_BUS, ERR_ID or ERR_TIMEOUT. */
    bool init();

    /** @brief Read the illuminance: waits for AVALID, block-reads both channels, applies the ams formula.
     *  @return Lux; 0 when channel 0 reads 0; NAN with lastError() = ERR_SATURATED on a saturated
     *  channel, ERR_TIMEOUT or ERR_BUS. */
    float read();

    /** @brief Error of the most recent operation (ERR_NONE on success). */
    int lastError() const { return _error; }

    /** @brief Full-scale ADC count of an integration time.
     *  @param atime ATIME_100MS … ATIME_600MS.
     *  @return 36863 for 100 ms, 65535 for 200 ms and longer. */
    static uint16_t saturationCount(uint8_t atime) { return atime == ATIME_100MS ? 36863 : 65535; }

    /** @brief Convert raw counts into lux with the ams DN40 formula
     *  (cpl = atime_ms × again / 408, lux = (ch0 − ch1)(1 − ch1/ch0) / cpl, again = 1/25/428/9876).
     *  @param ch0 Channel 0 count (visible + IR).
     *  @param ch1 Channel 1 count (IR).
     *  @param gain GAIN_LOW … GAIN_MAX.
     *  @param atime ATIME_100MS … ATIME_600MS.
     *  @return Lux; 0 for ch0 = 0; NAN for an invalid gain or atime. */
    static float calculateLux(uint16_t ch0, uint16_t ch1, uint8_t gain, uint8_t atime);

protected:
    static constexpr uint8_t CMD = 0xA0;
    static constexpr uint8_t REG_ENABLE = 0x00;
    static constexpr uint8_t REG_CONFIG = 0x01;
    static constexpr uint8_t REG_ID = 0x12;
    static constexpr uint8_t REG_STATUS = 0x13;
    static constexpr uint8_t REG_C0DATAL = 0x14;
    static constexpr uint8_t ENABLE_PON = 0x01;
    static constexpr uint8_t ENABLE_AEN = 0x02;
    static constexpr uint8_t STATUS_AVALID = 0x01;
    static constexpr unsigned POLL_MS = 5;

    RegisterConnection& _connection;
    uint8_t _gain = GAIN_MEDIUM;
    uint8_t _atime = ATIME_100MS;
    uint8_t _enable = ENABLE_PON | ENABLE_AEN;
    int _error = ERR_NONE;

    static void _delayMs(unsigned ms);
    static void _wait(unsigned ms);
    bool _fail(int err) { _error = err; return false; }
    bool _readByte(uint8_t reg, uint8_t& value);
    bool _writeByte(uint8_t reg, uint8_t value);
    bool _applyDefaults();
    bool _waitValid();
    bool _readChannels(uint16_t& ch0, uint16_t& ch1);
    float _luxFrom(uint16_t ch0, uint16_t ch1);
};
