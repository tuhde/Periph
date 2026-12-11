#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief VCNL4200 long-distance proximity and ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a long-distance proximity sensor (12- or 16-bit output, external
 * 940 nm IRED on the 50–200 mA current sink), a 16-bit ambient-light sensor
 * (0.003–0.024 lx/count) and a white channel. Fixed I²C address 0x51; every command code selects a 16-bit
 * register transferred low byte first.
 *
 * init() checks the ID (0x1058, mask 0xF0FF), powers on the ALS (50 ms,
 * 0.024 lx/count) and the PS (16 bit, duty 1/160, 1T, 50 mA) and waits for the
 * first ALS result. Errors are reported through lastError().
 */
class Vcnl4200Minimal {
public:
    static constexpr uint8_t I2C_ADDRESS = 0x51;   ///< Fixed 7-bit I²C address.
    static constexpr uint16_t DEVICE_ID = 0x1058;       ///< Expected ID register value (after DEVICE_ID_MASK).
    static constexpr uint16_t DEVICE_ID_MASK = 0xF0FF;  ///< Masks out the version code.

    static constexpr uint8_t SOURCE_PS_AWAY = 0x01;   ///< PS dropped below PS_THDL.
    static constexpr uint8_t SOURCE_PS_CLOSE = 0x02;  ///< PS rose above PS_THDH.
    static constexpr uint8_t SOURCE_ALS_HIGH = 0x10;  ///< ALS above ALS_THDH.
    static constexpr uint8_t SOURCE_ALS_LOW = 0x20;   ///< ALS below ALS_THDL.
    static constexpr uint8_t FLAG_SUNLIGHT_PROTECT = 0x40;  ///< PS entered sunlight protection.
    static constexpr uint8_t FLAG_PS_SATURATED = 0x80;      ///< PS code saturated.

    static constexpr int ERR_NONE = 0;  ///< No error.
    static constexpr int ERR_BUS = 1;   ///< I²C transfer failed.
    static constexpr int ERR_ID = 2;    ///< ID register mismatch.
    static constexpr int ERR_ARG = 3;   ///< Argument out of range.
    static constexpr int ERR_MODE = 4;  ///< ALS interrupt requested in logic-output mode.

    /** @brief Percentage applied to every wait (100 = real time); unit tests set 0. */
    static unsigned waitPercent;

    /** @brief Construct the driver; no bus access until init(). @param connection RegisterConnection at 0x51. */
    explicit Vcnl4200Minimal(RegisterConnection& connection) : Vcnl4200Minimal(connection, CHIP) {}

    /**
     * @brief Check the ID and power on ALS and PS with the Minimal defaults.
     * @return true on success; false with lastError() ERR_ID or ERR_BUS.
     */
    bool init();

    /** @brief Read PS_DATA. @return Proximity counts (0–65535, 0–4095 at 12 bit); larger = closer; 0 on error. */
    uint16_t readProximity();

    /** @brief Read the ambient light. @return ALS_DATA × the sensitivity of the current integration time, in lx; NAN on error. */
    float readLux();

    /** @brief Last error code (ERR_*). */
    int lastError() const { return _error; }

    /**
     * @brief ALS resolution of an integration time.
     * @param milliseconds 50, 100, 200 or 400.
     * @return lx per count (0.024, 0.012, 0.006, 0.003); NAN for an invalid time.
     */
    static float alsSensitivity(uint16_t milliseconds);

    /**
     * @brief Maximum ALS detection range of an integration time.
     * @param milliseconds 50, 100, 200 or 400.
     * @return Datasheet range in lx (1573, 786, 393, 197); NAN for an invalid time.
     */
    static float alsMaxRange(uint16_t milliseconds);

protected:
    static constexpr uint8_t REG_ALS_CONF = 0x00;
    static constexpr uint8_t REG_ALS_THDH = 0x01;
    static constexpr uint8_t REG_ALS_THDL = 0x02;
    static constexpr uint8_t REG_PS_CONF12 = 0x03;
    static constexpr uint8_t REG_PS_CONF3_MS = 0x04;
    static constexpr uint8_t REG_PS_CANC = 0x05;
    static constexpr uint8_t REG_PS_THDL = 0x06;
    static constexpr uint8_t REG_PS_THDH = 0x07;
    static constexpr uint8_t REG_PS_DATA = 0x08;
    static constexpr uint8_t REG_ALS_DATA = 0x09;
    static constexpr uint8_t REG_WHITE_DATA = 0x0A;


    /// Per-chip register addresses, value tables and defaults; Vcnl4040Minimal passes its own.
    struct Chip {
        uint8_t regIntFlag;            ///< INT_FLAG command code.
        uint8_t regId;                 ///< ID command code.
        uint16_t deviceId;             ///< Expected ID (after deviceIdMask).
        uint16_t deviceIdMask;         ///< ID bits compared with deviceId.
        uint16_t defaultAlsConf;       ///< Minimal default of ALS_CONF.
        uint16_t defaultPsConf12;      ///< Minimal default of PS_CONF1/2.
        uint16_t defaultPsConf3Ms;     ///< Minimal default of PS_CONF3/PS_MS.
        const uint16_t* alsItMs;       ///< ALS_IT code -> ms (4 entries).
        const uint16_t* psDuty;        ///< PS_DUTY code -> 1/ratio (4 entries).
        const float* psIt;             ///< PS_IT code -> T.
        uint8_t psItCount;             ///< Entries in psIt.
        uint16_t psMs;                 ///< PS_MS (logic-output) bit.
        unsigned initWaitMs;           ///< Wait for the first ALS result.
        unsigned triggerWaitMs;        ///< Wait for one active-force PS cycle.
        float (*alsSensitivity)(uint16_t milliseconds);  ///< lx per count.
    };
    static const Chip CHIP;

    Vcnl4200Minimal(RegisterConnection& connection, const Chip& chip) : _connection(connection), _chip(chip) {}

    RegisterConnection& _connection;
    const Chip& _chip;
    uint16_t _alsItMs = 50;
    uint8_t _psBits = 16;
    int _error = ERR_NONE;

    static void _delayMs(unsigned ms);
    static void _wait(unsigned ms);
    bool _fail(int err) { _error = err; return false; }
    bool _readWord(uint8_t cmd, uint16_t& value);
    bool _writeWord(uint8_t cmd, uint16_t value);
};

/**
 * @brief Full interface shared by the VCNL4200 and the VCNL4040 (Vcnl4040.h), which differ
 * only in register addresses, value tables and defaults. Use Vcnl4200Full or Vcnl4040Full.
 */
class Vcnl4x00Full : public Vcnl4200Minimal {
public:
    /** @brief Read ALS_DATA. @return Raw ALS counts (0–65535); 0 on error. */
    uint16_t readAls();

    /** @brief Read WHITE_DATA. @return Raw white counts; 0 on error. */
    uint16_t readWhite();

    /** @brief Set ALS_IT. @param milliseconds 50, 100, 200 or 400. @return true on success. */
    bool setAlsIntegrationTime(uint16_t milliseconds);

    /** @brief Read ALS_IT. @return 50, 100, 200 or 400 ms; 0 on error. */
    uint16_t getAlsIntegrationTime();

    /** @brief Set ALS_PERS. @param count 1, 2, 4 or 8 consecutive results. @return true on success. */
    bool setAlsPersistence(uint8_t count);

    /** @brief Power on the ALS (ALS_SD = 0). @return true on success. */
    bool alsEnable();

    /** @brief Shut down the ALS (ALS_SD = 1). @return true on success. */
    bool alsDisable();

    /** @brief Set the ALS interrupt window. @param low ALS_THDL counts. @param high ALS_THDH counts. @return true on success. */
    bool setAlsThresholds(uint16_t low, uint16_t high);

    /** @brief Read the ALS interrupt window. @param low ALS_THDL out. @param high ALS_THDH out. @return true on success. */
    bool getAlsThresholds(uint16_t& low, uint16_t& high);

    /** @brief Power on the PS (PS_SD = 0). @return true on success. */
    bool psEnable();

    /** @brief Shut down the PS (PS_SD = 1). @return true on success. */
    bool psDisable();

    /** @brief Select the PS output width (PS_HD); set before the thresholds. @param bits 12 or 16. @return true on success. */
    bool setPsResolution(uint8_t bits);

    /** @brief Set the IRED duty ratio to 1/ratio (PS_DUTY). @param ratio 160, 320, 640 or 1280. @return true on success. */
    bool setPsDuty(uint16_t ratio);

    /** @brief Set PS_IT in units of T. @param t 1, 1.5, 2, 4, 8 or 9. @return true on success. */
    bool setPsIntegrationTime(float t);

    /** @brief Set PS_PERS. @param count 1–4 consecutive hits. @return true on success. */
    bool setPsPersistence(uint8_t count);

    /** @brief Set PS_MPS. @param count 1, 2, 4 or 8 IRED pulses. @return true on success. */
    bool setPsMultiPulse(uint8_t count);

    /** @brief Set LED_I. @param milliamperes 50, 75, 100, 120, 140, 160, 180 or 200. @return true on success. */
    bool setLedCurrent(uint8_t milliamperes);

    /**
     * @brief Set the PS interrupt window.
     * @param low PS_THDL (away) counts. @param high PS_THDH (close) counts.
     * @return true on success; ERR_ARG if a value exceeds 4095 at 12 bit.
     */
    bool setPsThresholds(uint16_t low, uint16_t high);

    /** @brief Read the PS interrupt window. @param low PS_THDL out. @param high PS_THDH out. @return true on success. */
    bool getPsThresholds(uint16_t& low, uint16_t& high);

    /** @brief Set PS_CANC, subtracted from every PS result. @param level 0–65535 counts. @return true on success. */
    bool setPsCancellation(uint16_t level);

    /** @brief Enable or disable smart persistence (PS_SMART_PERS). @param on true enables. @return true on success. */
    bool setPsSmartPersistence(bool on);

    /** @brief Enable or disable active-force mode (PS_AF). @param on true enables. @return true on success. */
    bool setPsActiveForce(bool on);

    /** @brief Trigger one PS measurement (PS_TRIG), wait for it and read PS_DATA. @return Proximity counts; 0 on error. */
    uint16_t triggerPs();

    /** @brief Make INT a close/away logic output (PS_MS). @param on true selects logic-output mode. @return true on success. */
    bool setPsLogicOutput(bool on);

    /** @brief Read the ID register. @return ID word (0x1058; bits 11:8 hold the version code); 0 on error. */
    uint16_t deviceId();

    /** @brief Read and clear INT_FLAG. @return High byte: SOURCE_* and FLAG_* bits; 0 on error. */
    uint8_t status();

    /**
     * @brief Enable interrupt sources.
     * @param source OR of SOURCE_*; either ALS source sets ALS_INT_EN (both).
     * @return true on success; ERR_ARG for unknown bits, ERR_MODE for ALS sources in logic-output mode.
     */
    bool enableInterrupt(uint8_t source);

    /** @brief Disable interrupt sources; either ALS source clears ALS_INT_EN. @param source OR of SOURCE_*. @return true on success. */
    bool disableInterrupt(uint8_t source);

    /** @brief Read and clear INT_FLAG. @return Pending SOURCE_* / FLAG_* bits (0 if none). */
    uint8_t pollInterrupt() { return status(); }

    /**
     * @brief Subscribe to INT (falling edge); the callback receives the INT_FLAG byte.
     * @param callback Called with the flags read by pollInterrupt().
     * @param intPin Optional pin overriding connection.intPin(); without one call service().
     */
    void onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Polling delivery without a pin: calls the callback if pollInterrupt() reports flags. */
    void service();

protected:
    explicit Vcnl4x00Full(RegisterConnection& connection, const Chip& chip = CHIP) : Vcnl4200Minimal(connection, chip) {}

    static constexpr uint16_t ALS_IT_MASK = 0x00C0;
    static constexpr uint16_t ALS_PERS_MASK = 0x000C;
    static constexpr uint16_t ALS_INT_EN = 0x0002;
    static constexpr uint16_t ALS_SD = 0x0001;
    static constexpr uint16_t PS_DUTY_MASK = 0x00C0;
    static constexpr uint16_t PS_PERS_MASK = 0x0030;
    static constexpr uint16_t PS_IT_MASK = 0x000E;
    static constexpr uint16_t PS_SD = 0x0001;
    static constexpr uint16_t PS_HD = 0x0800;
    static constexpr uint16_t PS_INT_CLOSE = 0x0100;
    static constexpr uint16_t PS_INT_AWAY = 0x0200;
    static constexpr uint16_t PS_MPS_MASK = 0x0060;
    static constexpr uint16_t PS_SMART_PERS = 0x0010;
    static constexpr uint16_t PS_AF = 0x0008;
    static constexpr uint16_t PS_TRIG = 0x0004;
    static constexpr uint16_t PS_SC_EN = 0x0001;
    static constexpr uint16_t LED_I_MASK = 0x0700;

    bool _logicOutput = false;
    void (*_callback)(uint8_t flags) = nullptr;
    InputPin* _intPinUsed = nullptr;

    bool _update(uint8_t cmd, uint16_t mask, uint16_t value);
    bool _setBit(uint8_t cmd, uint16_t bit, bool on) { return _update(cmd, bit, on ? bit : 0); }
    bool _setSources(uint8_t source, bool on);
    void _handleEdge();

    static Vcnl4x00Full* _activeInstance;
    static void _edgeTrampoline();
};

/**
 * @brief VCNL4200 full interface — extends Minimal with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force
 * and logic-output modes, power control and interrupts.
 *
 * Fields sharing a word (0x00, 0x03, 0x04) are changed by read-modify-write;
 * the reserved high byte of 0x00 stays at 0x01.
 * Methods returning bool report false with lastError() ERR_ARG, ERR_BUS or ERR_MODE.
 */
class Vcnl4200Full : public Vcnl4x00Full {
public:
    /** @brief Construct the driver; call init() before use. @param connection RegisterConnection at 0x51. */
    explicit Vcnl4200Full(RegisterConnection& connection) : Vcnl4x00Full(connection) {}

    /** @brief Select the ALS interrupt channel (ALS_INT_SWITCH). @param white true = white channel, false = ALS channel. @return true on success. */
    bool setAlsInterruptChannel(bool white);

    /**
     * @brief Configure sunlight cancellation and protection in one write.
     * @param cancel PS_SC_EN, sunlight cancellation.
     * @param doubleImmunity PS_SC_ADV, 2 × typical sunlight immunity.
     * @param capability1_5x PS_SP, 1.5 × typical sunlight capability.
     * @param outputFF PS_SPO, PS output 0xFF (instead of 0x00) in sunlight protection.
     * @return true on success.
     */
    bool setPsSunlight(bool cancel, bool doubleImmunity = false, bool capability1_5x = false, bool outputFF = false);

protected:
    static constexpr uint16_t ALS_INT_SWITCH = 0x0020;
    static constexpr uint16_t PS_SC_ADV = 0x0002;
    static constexpr uint16_t PS_SP = 0x1000;
    static constexpr uint16_t PS_SPO = 0x0800;
};
