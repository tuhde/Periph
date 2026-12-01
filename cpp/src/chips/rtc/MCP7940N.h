#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief MCP7940N battery-backed I²C real-time clock/calendar with SRAM (Microchip) — minimal interface.
 *
 *  A BCD calendar clock (years 2000–2099) with two alarms, a multifunction pin (MFP: square wave,
 *  alarm interrupt or general-purpose output), digital trimming, an automatic VBAT switch-over with
 *  a power-fail time-stamp and 64 bytes of battery-backed SRAM. Fixed I²C address 0x6F.
 *
 *  The oscillator is off after power-up; setDatetime() starts it (ST = 1). The constructor only
 *  reads RTCSEC and RTCWKDAY to confirm the chip answers (valid()). Writing RTCWKDAY always clears
 *  PWRFAIL and the power-fail time-stamps.
 *
 *  Weekday convention: 0=Sunday..6=Saturday (stored as weekday + 1 in the chip's 1–7 counter).
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class MCP7940NMinimal {
public:
    /** @brief Fixed 7-bit I²C address. */
    static constexpr uint8_t I2C_ADDRESS = 0x6F;

    /** @brief Calendar value. `weekday` is 0=Sunday..6=Saturday; `hour` is 0–23;
     *  `year` is the full year (2000–2099). */
    struct DateTime {
        uint16_t year;
        uint8_t  month;
        uint8_t  day;
        uint8_t  weekday;
        uint8_t  hour;
        uint8_t  minute;
        uint8_t  second;
    };

    /** @brief Read RTCSEC and RTCWKDAY once; no writes.
     *  @param connection RegisterConnection pointing at the device. */
    explicit MCP7940NMinimal(RegisterConnection& connection);
    virtual ~MCP7940NMinimal() = default;

    /** @brief True if the constructor's reads were acknowledged. */
    bool valid() const { return _valid; }

    /** @brief Read the clock in one burst (0x00–0x06); a 12-hour setting is converted to 0–23.
     *  @param dt Receives the date and time. */
    void getDatetime(DateTime& dt);

    /** @brief Write 0x00–0x06 in one transaction in 24-hour mode and start the oscillator (ST = 1).
     *
     *  Keeps VBATEN; writing RTCWKDAY clears PWRFAIL and the power-fail time-stamps.
     *  @param dt Date and time (year 2000–2099, weekday 0–6).
     *  @return false (nothing written) if a field is out of range. */
    bool setDatetime(const DateTime& dt);

protected:
    static constexpr uint8_t REG_RTCSEC   = 0x00;
    static constexpr uint8_t REG_RTCWKDAY = 0x03;
    static constexpr uint8_t REG_RTCMTH   = 0x05;
    static constexpr uint8_t REG_CONTROL  = 0x07;
    static constexpr uint8_t REG_OSCTRIM  = 0x08;
    static constexpr uint8_t REG_ALM0     = 0x0A;
    static constexpr uint8_t REG_ALM1     = 0x11;
    static constexpr uint8_t REG_PWRDN    = 0x18;
    static constexpr uint8_t REG_SRAM     = 0x20;

    static constexpr uint8_t BIT_ST      = 0x80;
    static constexpr uint8_t BIT_OSCRUN  = 0x20;
    static constexpr uint8_t BIT_PWRFAIL = 0x10;
    static constexpr uint8_t BIT_VBATEN  = 0x08;
    static constexpr uint8_t BIT_LPYR    = 0x20;

    RegisterConnection& _connection;
    bool _valid = false;

    uint8_t _readReg(uint8_t reg);
    void _writeReg(uint8_t reg, uint8_t value);
    void _updateReg(uint8_t reg, uint8_t clear, uint8_t set);
};

/** @brief MCP7940N full interface — extends Minimal with the oscillator and battery control, the
 *  power-fail time-stamps, both alarms, the MFP modes (square wave, general-purpose output),
 *  trimming, the external clock input, the SRAM and the interrupt API.
 *  @param connection RegisterConnection pointing at the device. */
class MCP7940NFull : public MCP7940NMinimal {
public:
    /** @brief Interrupt source: alarm 0 match (ALM0IF). */
    static constexpr uint8_t SOURCE_ALARM0 = 0x01;
    /** @brief Interrupt source: alarm 1 match (ALM1IF). */
    static constexpr uint8_t SOURCE_ALARM1 = 0x02;
    /** @brief Size of the battery-backed SRAM in bytes. */
    static constexpr uint8_t SRAM_SIZE = 64;

    /** @brief Alarm match (ALMxMSK): seconds. */
    static constexpr uint8_t MATCH_SECONDS = 0;
    /** @brief Alarm match: minutes. */
    static constexpr uint8_t MATCH_MINUTES = 1;
    /** @brief Alarm match: hours. */
    static constexpr uint8_t MATCH_HOURS = 2;
    /** @brief Alarm match: day of week. */
    static constexpr uint8_t MATCH_WEEKDAY = 3;
    /** @brief Alarm match: date. */
    static constexpr uint8_t MATCH_DATE = 4;
    /** @brief Alarm match: seconds, minutes, hours, weekday, date and month. */
    static constexpr uint8_t MATCH_ALL = 7;

    /** @brief Fine trim step in ppm (2 clocks per minute of 32768 Hz). */
    static constexpr float TRIM_FINE_PPM = 2.0f / (60.0f * 32768.0f) * 1e6f;
    /** @brief Coarse trim step in ppm (2 clocks 128 times per second). */
    static constexpr float TRIM_COARSE_PPM = 2.0f * 128.0f / 32768.0f * 1e6f;

    /** @brief Alarm settings. All time fields are written (only the ones selected by `match` are
     *  compared): second/minute 0–59, hour 0–23, weekday 0=Sunday..6, date 1–31, month 1–12.
     *  `flag` and `enabled` are filled by getAlarm() and ignored by setAlarm(). */
    struct Alarm {
        uint8_t second;
        uint8_t minute;
        uint8_t hour;
        uint8_t weekday;
        uint8_t date;
        uint8_t month;
        uint8_t match;
        bool activeHigh;
        bool flag;
        bool enabled;
    };

    /** @brief One power-fail time-stamp (minute resolution). */
    struct PowerFailTime {
        uint8_t month;
        uint8_t day;
        uint8_t hour;
        uint8_t minute;
    };

    /** @brief Read RTCSEC and RTCWKDAY once; no writes.
     *  @param connection RegisterConnection pointing at the device. */
    explicit MCP7940NFull(RegisterConnection& connection) : MCP7940NMinimal(connection) {}

    /** @brief Report OSCRUN.
     *  @return true if the oscillator is enabled and running. */
    bool oscillatorRunning();

    /** @brief Start the oscillator (ST = 1); the seconds are kept. */
    void startOscillator();

    /** @brief Stop the oscillator (ST = 0); the clock stops counting. */
    void stopOscillator();

    /** @brief Enable or disable the VBAT backup input (VBATEN); keeps WKDAY, clears PWRFAIL.
     *  @param on true to switch to VBAT when VCC fails. */
    void enableBattery(bool on);

    /** @brief Report PWRFAIL.
     *  @return true if primary power was lost and the time-stamps were logged. */
    bool powerFailed();

    /** @brief Read the power-down and power-up time-stamps (0x18–0x1F); all zero when PWRFAIL is clear.
     *  @param powerDown Receives the power-down stamp.
     *  @param powerUp Receives the power-up stamp. */
    void readPowerFailTimes(PowerFailTime& powerDown, PowerFailTime& powerUp);

    /** @brief Clear PWRFAIL, which also resets the time-stamps to 0. */
    void clearPowerFail();

    /** @brief Report LPYR.
     *  @return true if the current year is a leap year. */
    bool isLeapYear();

    /** @brief Program an alarm, clear its flag and enable it (ALMxEN = 1, SQWEN = 0).
     *
     *  The polarity ALMPOL is shared by both alarms (stored in alarm 0's weekday register).
     *  @param index 0 or 1.
     *  @param alarm Fields, match (MATCH_*) and polarity.
     *  @return false (nothing written) on a bad index, match or field. */
    bool setAlarm(uint8_t index, const Alarm& alarm);

    /** @brief Decode an alarm, its flag and its enable bit.
     *  @param index 0 or 1.
     *  @param alarm Receives the settings (`match` holds the raw ALMxMSK code).
     *  @return false on a bad index. */
    bool getAlarm(uint8_t index, Alarm& alarm);

    /** @brief Disable an alarm (ALMxEN = 0).
     *  @param index 0 or 1.
     *  @return false on a bad index. */
    bool disableAlarm(uint8_t index);

    /** @brief Report an alarm flag ALMxIF (not cleared).
     *  @param index 0 or 1.
     *  @return true if the alarm matched since the flag was cleared (false on a bad index). */
    bool alarmFlag(uint8_t index);

    /** @brief Clear an alarm flag (ALMxIF = 0, other bits kept); it sets again while the match persists.
     *  @param index 0 or 1.
     *  @return false on a bad index. */
    bool clearAlarmFlag(uint8_t index);

    /** @brief Output a square wave on MFP, or switch it off.
     *
     *  Enabling clears both alarm enables; 64 Hz is the coarse-trim output (CRSTRIM = 1), the
     *  other rates clear CRSTRIM.
     *  @param frequencyHz 1, 4096, 8192, 32768 or 64; 0 sets SQWEN = 0.
     *  @return false for an unsupported rate. */
    bool setSquareWave(uint32_t frequencyHz);

    /** @brief Set the MFP general-purpose output level (OUT); only effective with the square wave
     *  and both alarms disabled.
     *  @param level true = high, false = low. */
    void setOutput(bool level);

    /** @brief Set digital trimming to the nearest achievable correction (positive = add clocks, SIGN = 1).
     *  @param ppm Up to 127 steps of TRIM_FINE_PPM (≈ 129 ppm) or TRIM_COARSE_PPM; 0 disables trimming.
     *  @param coarse Coarse mode (CRSTRIM = 1).
     *  @return false (nothing written) if ppm needs more than 127 steps. */
    bool setTrim(float ppm, bool coarse = false);

    /** @brief Read the trim correction using the CRSTRIM mode.
     *  @return ppm (positive = clocks added). */
    float getTrim();

    /** @brief Select an external 32.768 kHz clock on X1 (EXTOSC).
     *  @param on true = external clock, false = crystal. */
    void useExternalClock(bool on);

    /** @brief Read SRAM bytes in one burst.
     *  @param address 0–63.
     *  @param data Receives @p length bytes.
     *  @param length 1..64 − address.
     *  @return false if the range leaves the SRAM. */
    bool readSram(uint8_t address, uint8_t* data, uint8_t length);

    /** @brief Write SRAM bytes in one transaction.
     *  @param address 0–63.
     *  @param data Bytes to write.
     *  @param length 1..64 − address.
     *  @return false if the range leaves the SRAM. */
    bool writeSram(uint8_t address, const uint8_t* data, uint8_t length);

    /** @brief Subscribe to alarm interrupts on MFP (rising edge when ALMPOL = 1, falling otherwise).
     *
     *  Uses @p intPin, else connection.intPin(); without a pin, call pollInterrupt() periodically.
     *  @param callback Called with the SOURCE_* bitmask of the alarms that fired (flags cleared).
     *  @param intPin Optional InputPin wired to MFP. */
    void onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Read both alarm flags and clear the ones that are set.
     *  @return SOURCE_ALARM0 | SOURCE_ALARM1 bitmask of the set flags. */
    uint8_t pollInterrupt();

    /** @brief Enable alarm interrupts on MFP (ALMxEN = 1, SQWEN = 0).
     *  @param source Bitwise OR of SOURCE_ALARM0 / SOURCE_ALARM1.
     *  @return false if source is empty or has unknown bits. */
    bool enableInterrupt(uint8_t source);

    /** @brief Disable alarm interrupts (ALMxEN = 0, SQWEN = 0).
     *  @param source Bitwise OR of SOURCE_ALARM0 / SOURCE_ALARM1.
     *  @return false if source is empty or has unknown bits. */
    bool disableInterrupt(uint8_t source);

protected:
    void (*_callback)(uint8_t flags) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static MCP7940NFull* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
};
