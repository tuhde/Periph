#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief PCF8573 clock/calendar with power-fail detector (NXP / Philips) —
 *  minimal interface.
 *  BCD time counter with minutes, hours, days and months only (no seconds,
 *  weekday or year register). Every transfer starts with a mode-pointer byte
 *  `0 C2 C1 C0 0 B2 B1 B0`, passed as the register argument of the
 *  RegisterConnection; only control 000 (execute address) takes data bytes.
 *  The constructor does no bus access. I²C address 0x68–0x6B (A1, A0).
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class PCF8573Minimal {
public:
    /** @brief Default 7-bit I²C address (A1 = A0 = 0); 0x68–0x6B selectable. */
    static constexpr uint8_t I2C_ADDRESS = 0x68;

    /** @brief Time counter or alarm value: month 1–12, day 1–31, hour 0–23, minute 0–59. */
    struct Time {
        uint8_t month;
        uint8_t day;
        uint8_t hour;
        uint8_t minute;
    };

    /** @brief Store the connection; no bus access. */
    explicit PCF8573Minimal(RegisterConnection& connection);

    /** @brief Read the time counter (mode pointer 0x00, one 4-byte read). */
    void getTime(Time& time);

    /** @brief Write the time counter (execute address 0x00, also clears POWF)
     *  and reset the prescaler (0x20) so the seconds restart at 0.
     *  @return false (and writes nothing) if a field is out of range. */
    bool setTime(const Time& time);

protected:
    static constexpr uint8_t MP_TIME             = 0x00;
    static constexpr uint8_t MP_TIME_DAYS        = 0x02;
    static constexpr uint8_t MP_ALARM            = 0x04;
    static constexpr uint8_t MP_FLAGS            = 0x10;
    static constexpr uint8_t MP_RESET_PRESCALER  = 0x20;
    static constexpr uint8_t MP_TIME_ADJUST      = 0x30;
    static constexpr uint8_t MP_RESET_NODA       = 0x40;
    static constexpr uint8_t MP_SET_NODA         = 0x50;
    static constexpr uint8_t MP_RESET_COMP       = 0x60;

    RegisterConnection& _connection;

    void _command(uint8_t modePointer);
    void _readTime(uint8_t modePointer, Time& time);
    bool _writeTime(uint8_t modePointer, const Time& time);

    static bool _valid(const Time& time);
    static uint8_t _bcdToInt(uint8_t bcd);
    static uint8_t _intToBcd(uint8_t value);
};

/** @brief PCF8573 full interface — extends Minimal with the power-fail flag,
 *  the flags byte, the alarm register, NODA, the COMP flag, time adjust,
 *  prescaler reset, the leap-day write and the interrupt API.
 *  The COMP output is high while the COMP flag is set.
 *  @param connection RegisterConnection (I²C) pointing at the device.
 */
class PCF8573Full : public PCF8573Minimal {
public:
    /** @brief Flags byte bit — power failure (latched). */
    static constexpr uint8_t FLAG_POWF = 0x01;
    /** @brief Flags byte bit — alarm matched (COMP, latched). */
    static constexpr uint8_t FLAG_COMP = 0x02;
    /** @brief Flags byte bit — alarm compares hours and minutes only. */
    static constexpr uint8_t FLAG_NODA = 0x04;
    /** @brief Flags byte bit — level of the SEC output. */
    static constexpr uint8_t FLAG_SEC  = 0x08;
    /** @brief Flags byte bit — level of the MIN output. */
    static constexpr uint8_t FLAG_MIN  = 0x10;

    /** @brief Decoded flags byte. */
    struct Flags {
        bool noda;
        bool comp;
        bool powf;
        bool secLevel;
        bool minLevel;
    };

    explicit PCF8573Full(RegisterConnection& connection);

    /** @brief Read POWF — true after a power failure (the counters are then undefined). */
    bool powerFailed();
    /** @brief Clear POWF by rewriting the current time counter unchanged. */
    void clearPowerFailed();
    /** @brief Read and decode the flags byte (mode pointer 0x10). */
    void readFlags(Flags& flags);

    /** @brief Write the alarm register (0x04–0x07, auto-increment).
     *  @return false (and writes nothing) if a field is out of range. */
    bool setAlarm(const Time& alarm);
    /** @brief Read the alarm register. */
    void getAlarm(Time& alarm);
    /** @brief Select whether the alarm compares the date: true resets NODA
     *  (0x40, month/day/hour/minute compared), false sets NODA (0x50, hours
     *  and minutes only, every day). */
    void setCompareDate(bool compareDate);
    /** @brief Read the alarm flag COMP. */
    bool alarmFlag();
    /** @brief Clear COMP (control 0x60); the COMP output goes low. */
    void clearAlarmFlag();

    /** @brief Round to the nearest minute (control 0x30): seconds < 30 reset
     *  without carry, ≥ 30 carry into the minutes. */
    void adjustTime();
    /** @brief Restart the seconds count from 0 without a minute carry (control 0x20). */
    void resetPrescaler();
    /** @brief Write only the days counter (execute address 0x02), e.g. 29
     *  February in a leap year.
     *  @return false (and writes nothing) if `day` is outside 1–31. */
    bool setDay(uint8_t day);

    /** @brief Subscribe to alarm events on the COMP output (rising edge).
     *  Without a pin, call pollInterrupt() periodically instead.
     *  @param callback Called with the flags byte read when COMP was set.
     *  @param intPin Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin = nullptr);
    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();
    /** @brief Read the flags; if COMP is set, clear it and return true. */
    bool pollInterrupt();

protected:
    void (*_callback)(uint8_t flags) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static PCF8573Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();

    uint8_t _readFlagsByte();
    uint8_t _pollFlags();
};
