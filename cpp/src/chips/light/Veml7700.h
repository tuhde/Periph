#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief VEML7700 high-accuracy ambient light sensor (Vishay) — minimal interface.
 *
 * A 16-bit ALS channel (0 lx to about 140 000 lx, down to 0.0042 lx per count)
 * plus a 16-bit WHITE channel, gain ×1/8 … ×2, integration time 25–800 ms.
 * Fixed I²C address 0x10; every command code selects a 16-bit register
 * transferred low byte first. The chip powers up shut down.
 *
 * Conversion (linear): resolution = 0.0042 · (800 / itMs) · (2 / gain) lx per
 * count, lux = raw · resolution. The application note's non-linear correction
 * above about 1000 lx is not applied.
 *
 * init() checks the ID (low byte 0x81), writes ALS_CONF_0 = 0x0000 (gain ×1,
 * 100 ms, persistence 1, flags off, powered on), turns power saving off and
 * waits two integration times. Errors are reported through lastError().
 */
class Veml7700Minimal {
public:
    static constexpr uint8_t I2C_ADDRESS = 0x10;  ///< Fixed 7-bit I²C address.
    static constexpr uint8_t DEVICE_ID = 0x81;    ///< Expected low byte of the ID register.

    static constexpr int ERR_NONE = 0;  ///< No error.
    static constexpr int ERR_BUS = 1;   ///< I²C transfer failed.
    static constexpr int ERR_ID = 2;    ///< ID register mismatch.
    static constexpr int ERR_ARG = 3;   ///< Argument out of range.

    /** @brief Percentage applied to every wait (100 = real time); unit tests set 0. */
    static unsigned waitPercent;

    /**
     * @brief Resolution for a gain and integration time.
     * @param gain 0.125, 0.25, 1 or 2.
     * @param itMs 25, 50, 100, 200, 400 or 800.
     * @return lx per ALS count (0.0042 at ×2 / 800 ms).
     */
    static float resolutionFor(float gain, uint16_t itMs) { return 0.0042f * (800.0f / itMs) * (2.0f / gain); }

    /** @brief Construct the driver; no bus access until init(). @param connection RegisterConnection at 0x10. */
    explicit Veml7700Minimal(RegisterConnection& connection) : _connection(connection) {}

    /**
     * @brief Check the ID, power the sensor on with the defaults and wait two integration times.
     * @return true on success; false with lastError() ERR_ID or ERR_BUS.
     */
    bool init();

    /**
     * @brief Read the illuminance (ALS count × resolution, linear; 0.0672 lx per
     * count at the defaults, full scale about 4400 lx).
     * @return Illuminance in lux; NAN on error.
     */
    float readLux();

    /** @brief Last error code (ERR_*). */
    int lastError() const { return _error; }

protected:
    static constexpr uint8_t REG_ALS_CONF_0 = 0x00;
    static constexpr uint8_t REG_ALS_WH = 0x01;
    static constexpr uint8_t REG_ALS_WL = 0x02;
    static constexpr uint8_t REG_POWER_SAVING = 0x03;
    static constexpr uint8_t REG_ALS = 0x04;
    static constexpr uint8_t REG_WHITE = 0x05;
    static constexpr uint8_t REG_ALS_INT = 0x06;
    static constexpr uint8_t REG_ID = 0x07;

    RegisterConnection& _connection;
    float _gain = 1.0f;
    uint16_t _itMs = 100;
    uint16_t _conf = 0x0000;
    int _error = ERR_NONE;

    static void _delayMs(unsigned ms);
    static void _wait(unsigned ms);
    static unsigned _integrationWaitMs(uint16_t itMs) { return itMs + itMs / 10; }
    bool _fail(int err) { _error = err; return false; }
    bool _readWord(uint8_t cmd, uint16_t& value);
    bool _writeWord(uint8_t cmd, uint16_t value);
};

/**
 * @brief VEML7700 full interface — extends Minimal with the raw and WHITE
 * channels, gain, integration time, persistence, the threshold window and its
 * flags, power saving, shutdown/wake, the device ID and auto-ranging.
 *
 * Configuration writes go through a shadow of ALS_CONF_0 so unrelated fields
 * are preserved. Methods returning bool report false with lastError() ERR_ARG
 * or ERR_BUS.
 */
class Veml7700Full : public Veml7700Minimal {
public:
    static constexpr uint16_t FLAG_LOW = 0x8000;   ///< ALS_INT: low threshold exceeded.
    static constexpr uint16_t FLAG_HIGH = 0x4000;  ///< ALS_INT: high threshold exceeded.
    static constexpr uint16_t AUTO_LOW = 1000;     ///< autoRange() lower count limit.
    static constexpr uint16_t AUTO_HIGH = 30000;   ///< autoRange() upper count limit.

    /** @brief Construct the driver; call init() before use. @param connection RegisterConnection at 0x10. */
    explicit Veml7700Full(RegisterConnection& connection) : Veml7700Minimal(connection) {}

    /** @brief Read the ALS count. @return 0–65535; -1 on error. */
    int32_t readRaw();

    /** @brief Read the WHITE channel (no lux conversion specified). @return 0–65535; -1 on error. */
    int32_t readWhite();

    /** @brief Resolution for the current gain and integration time. @return lx per ALS count. */
    float resolution() const { return resolutionFor(_gain, _itMs); }

    /**
     * @brief Set ALS_GAIN and wait two integration times.
     * @param gain 0.125 (×1/8), 0.25 (×1/4), 1 or 2.
     * @return true on success; false with ERR_ARG for another value.
     */
    bool setGain(float gain);

    /** @brief Current ALS gain. @return 0.125, 0.25, 1 or 2. */
    float getGain() const { return _gain; }

    /**
     * @brief Set ALS_IT and wait two integration times.
     * @param ms 25, 50, 100, 200, 400 or 800.
     * @return true on success; false with ERR_ARG for another value.
     */
    bool setIntegrationTime(uint16_t ms);

    /** @brief Current integration time. @return 25, 50, 100, 200, 400 or 800 ms. */
    uint16_t getIntegrationTime() const { return _itMs; }

    /**
     * @brief Set how many consecutive crossings set a threshold flag (ALS_PERS).
     * @param count 1, 2, 4 or 8.
     * @return true on success; false with ERR_ARG for another value.
     */
    bool setPersistence(uint8_t count);

    /**
     * @brief Set the threshold window (ALS_WL / ALS_WH) in raw counts.
     * @param low Low threshold.
     * @param high High threshold.
     * @return true on success.
     */
    bool setThresholds(uint16_t low, uint16_t high);

    /**
     * @brief Read the threshold window.
     * @param low Receives the low threshold.
     * @param high Receives the high threshold.
     * @return true on success.
     */
    bool getThresholds(uint16_t& low, uint16_t& high);

    /** @brief Enable or disable the threshold flags (ALS_INT_EN). @param enable True to set flags on crossings. @return true on success. */
    bool enableThresholdFlags(bool enable);

    /** @brief Read ALS_INT. @return FLAG_LOW (0x8000) and/or FLAG_HIGH (0x4000); -1 on error. */
    int32_t readInterruptFlags();

    /**
     * @brief Configure power saving (POWER_SAVING); modes 1–4 lengthen the
     * refresh time (600–4100 ms at 100 ms integration time).
     * @param mode 1, 2, 3 or 4.
     * @param enable True to enable power saving.
     * @return true on success; false with ERR_ARG for a mode outside 1–4.
     */
    bool setPowerSaving(uint8_t mode, bool enable = true);

    /** @brief Shut down (ALS_SD = 1, 0.5 µA); the last data stays readable. @return true on success. */
    bool shutdown();

    /** @brief Power on (ALS_SD = 0) and wait one integration time. @return true on success. */
    bool wake();

    /** @brief Read the ID register. @return 0xC481 for the 0x10 part; -1 on error. */
    int32_t readId();

    /**
     * @brief Pick a gain/integration time that keeps the count in 1000–30000.
     *
     * Reads at the current setting; if the count is outside the window, steps
     * along the ladder ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms, ×2 @ 25 … 800 ms
     * (waiting two integration times per step) until the count fits or the end
     * of the ladder is reached.
     * @return Illuminance in lux at the final setting; NAN on error.
     */
    float autoRange();

protected:
    static constexpr uint8_t GAIN_SHIFT = 11;
    static constexpr uint16_t GAIN_MASK = 0x1800;
    static constexpr uint8_t IT_SHIFT = 6;
    static constexpr uint16_t IT_MASK = 0x03C0;
    static constexpr uint8_t PERS_SHIFT = 4;
    static constexpr uint16_t PERS_MASK = 0x0030;
    static constexpr uint16_t INT_EN = 0x0002;
    static constexpr uint16_t SD = 0x0001;

    bool _updateConf(uint16_t mask, uint16_t value);
    bool _apply(float gain, uint16_t itMs);
};
