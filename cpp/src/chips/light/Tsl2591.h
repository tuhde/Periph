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

    /** @brief Interrupt source: STATUS.AINT, channel 0 outside AILT/AIHT for the persistence count. */
    static constexpr uint8_t SOURCE_ALS = 0x10;
    /** @brief Interrupt source: STATUS.NPINTR, channel 0 outside NPAILT/NPAIHT after one integration. */
    static constexpr uint8_t SOURCE_NO_PERSIST = 0x20;

    /** @brief Default lower channel-0 limit of autoGain(). */
    static constexpr uint16_t AUTO_GAIN_MIN_COUNT = 100;
    /** @brief Default upper channel-0 limit of autoGain(). */
    static constexpr uint16_t AUTO_GAIN_MAX_COUNT = 30000;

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
    static constexpr uint8_t ENABLE_AIEN = 0x10;
    static constexpr uint8_t ENABLE_SAI = 0x40;
    static constexpr uint8_t ENABLE_NPIEN = 0x80;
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

/** @brief TSL2591 full interface — extends Minimal with raw counts, gain and integration time,
 *  auto-gain, power control, the persist and no-persist threshold windows, persistence,
 *  sleep-after-interrupt, special-function interrupt commands, status, reset and interrupt delivery.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Tsl2591Full : public Tsl2591Minimal {
public:
    /** @brief Decoded STATUS register. */
    struct Status {
        /** @brief AVALID: an integration completed since the ALS was enabled. */
        bool avalid;
        /** @brief AINT: ALS (persist) interrupt pending. */
        bool aint;
        /** @brief NPINTR: no-persist interrupt pending. */
        bool npintr;
    };

    /** @brief Construct the driver; call init() before use.
     *  @param connection RegisterConnection pointing at the device. */
    explicit Tsl2591Full(RegisterConnection& connection) : Tsl2591Minimal(connection) {}

    /** @brief Read both ADC channels in one block read (waits for AVALID).
     *  @param ch0 Receives the channel 0 count (visible + IR).
     *  @param ch1 Receives the channel 1 count (IR).
     *  @return false on a bus error or AVALID timeout. */
    bool readRaw(uint16_t& ch0, uint16_t& ch1);

    /** @brief Read the illuminance; same as read(). */
    float readLux() { return read(); }

    /** @brief Set the ADC gain (CONFIG.AGAIN); while the ALS is enabled the integration restarts.
     *  @param gain GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX.
     *  @return false with ERR_ARG on other values, or on a bus error. */
    bool setGain(uint8_t gain);

    /** @brief Current ADC gain (GAIN_LOW … GAIN_MAX). */
    uint8_t getGain() const { return _gain; }

    /** @brief Set the integration time (CONFIG.ATIME); while the ALS is enabled the integration restarts.
     *  @param atime ATIME_100MS … ATIME_600MS (0–5).
     *  @return false with ERR_ARG on other values, or on a bus error. */
    bool setIntegrationTime(uint8_t atime);

    /** @brief Current integration time setting (ATIME_100MS … ATIME_600MS). */
    uint8_t getIntegrationTime() const { return _atime; }

    /** @brief Current integration time in s, (ATIME + 1) × 0.1. */
    float integrationTime() const { return (float)(_atime + 1) * 0.1f; }

    /** @brief Raise or lower the gain until channel 0 lies within the limits.
     *
     *  Steps one gain up while channel 0 is below minCount and one gain down while it is above
     *  maxCount or a channel saturates, waiting for a fresh integration after every change; stops at
     *  the end of the gain range. The integration time is not changed.
     *  @param minCount Lower channel-0 limit in counts.
     *  @param maxCount Upper channel-0 limit in counts.
     *  @return The selected gain, or -1 on a bus error / timeout. */
    int autoGain(uint16_t minCount = AUTO_GAIN_MIN_COUNT, uint16_t maxCount = AUTO_GAIN_MAX_COUNT);

    /** @brief Power up and enable the ALS (ENABLE.PON | AEN); keeps the interrupt enables. */
    bool enable();

    /** @brief Power down (ENABLE.PON = AEN = 0); keeps the interrupt enables. */
    bool disable();

    /** @brief STATUS.AVALID (false also on a bus error). */
    bool dataValid();

    /** @brief Set a channel-0 interrupt window (one 4-byte auto-increment write).
     *  @param low Low threshold in channel-0 counts.
     *  @param high High threshold in channel-0 counts.
     *  @param noPersist false for AILT/AIHT (persist filter), true for NPAILT/NPAIHT. */
    bool setThresholds(uint16_t low, uint16_t high, bool noPersist = false);

    /** @brief Set the persist filter (PERSIST.APERS).
     *  @param cycles 0–60 consecutive out-of-range cycles, rounded to the nearest valid value
     *  (0, 1, 2, 3, 5, 10, 15, …, 60; ties go down).
     *  @return false with ERR_ARG above 60, or on a bus error. */
    bool setPersistence(uint8_t cycles);

    /** @brief Set ENABLE.SAI: power down at the end of the ALS cycle that raised an interrupt.
     *  @param enabled true to sleep after an interrupt. */
    bool setSleepAfterInterrupt(bool enabled);

    /** @brief Force AINT and NPINTR (special function 0xE4). */
    bool forceInterrupt();

    /** @brief Clear interrupts with a special function: 0xE6 (ALS), 0xEA (no-persist) or 0xE7 (both).
     *  @param noPersist Clear the no-persist interrupt instead of the ALS one.
     *  @param both Clear both; overrides noPersist. */
    bool clearInterrupt(bool noPersist = false, bool both = false);

    /** @brief Read and decode STATUS (all false on a bus error, see lastError()). */
    Status status();

    /** @brief Read the ID register (0x50).
     *  @return ID byte, or -1 on a bus error. */
    int deviceId();

    /** @brief Reset (CONFIG.SRESET, a missing acknowledge is ignored) and re-apply the Minimal
     *  defaults: medium gain, 100 ms, ALS enabled, interrupts off; waits for AVALID. */
    bool reset();

    /** @brief Compute lux from raw counts (no bus access); see calculateLux(). */
    float luxFromRaw(uint16_t ch0, uint16_t ch1, uint8_t gain, uint8_t atime) const {
        return calculateLux(ch0, ch1, gain, atime);
    }

    /** @brief Enable interrupt sources on INT.
     *  @param source SOURCE_ALS (ENABLE.AIEN), SOURCE_NO_PERSIST (ENABLE.NPIEN) or both or-ed. */
    bool enableInterrupt(uint8_t source);

    /** @brief Disable interrupt sources.
     *  @param source SOURCE_ALS, SOURCE_NO_PERSIST or both or-ed. */
    bool disableInterrupt(uint8_t source);

    /** @brief Read STATUS and clear the reported interrupts with the matching special function.
     *  @return Pending sources (SOURCE_ALS | SOURCE_NO_PERSIST), 0 if none or on a bus error. */
    uint8_t pollInterrupt();

    /** @brief Subscribe to INT (falling edge).
     *
     *  With a pin (intPin, else connection.intPin()) the edge handler calls pollInterrupt() and
     *  passes the pending sources to `callback(status)`. Without a pin call service() periodically.
     *  @param callback Called with the pending sources.
     *  @param intPin Optional InputPin overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint8_t status), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Polling delivery without a pin: calls the callback if pollInterrupt() reports a source. */
    void service();

protected:
    static constexpr uint8_t CMD_FORCE_INT = 0xE4;
    static constexpr uint8_t CMD_CLEAR_ALS = 0xE6;
    static constexpr uint8_t CMD_CLEAR_BOTH = 0xE7;
    static constexpr uint8_t CMD_CLEAR_NP = 0xEA;
    static constexpr uint8_t REG_AILTL = 0x04;
    static constexpr uint8_t REG_NPAILTL = 0x08;
    static constexpr uint8_t REG_PERSIST = 0x0C;
    static constexpr uint8_t CONFIG_SRESET = 0x80;

    void (*_callback)(uint8_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;

    bool _writeEnable() { return _writeByte(REG_ENABLE, _enable); }
    bool _writeConfig();
    bool _command(uint8_t cmd);
    void _handleEdge();

    static Tsl2591Full* _activeInstance;
    static void _edgeTrampoline();
};
