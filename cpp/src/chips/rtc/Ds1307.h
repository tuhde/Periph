#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief DS1307 64 x 8 serial I²C real-time clock (Maxim Integrated) — minimal interface.
 *
 *  BCD calendar clock (seconds..year, 12- or 24-hour mode, leap years up to 2100) for a
 *  32.768 kHz crystal, with 56 bytes of battery-backed SRAM and an open-drain SQW/OUT pin
 *  (square wave 1 Hz / 4.096 / 8.192 / 32.768 kHz, or a static level). No alarms, no
 *  interrupts, no calibration. Fixed I²C address 0x68 (shared with the DS3231, PCF8523 and
 *  others — there is no identity register), standard mode (100 kHz) only. The constructor
 *  reads SECONDS once and writes nothing.
 *
 *  Weekday convention: ISO 8601, 1=Monday..7=Sunday (stored as is in DAY).
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Ds1307Minimal {
public:
    /** @brief Fixed 7-bit I²C address. */
    static constexpr uint8_t I2C_ADDRESS = 0x68;

    /** @brief Calendar clock value. `weekday` is 1=Monday..7=Sunday; `hour` is 0–23;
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

    /** @brief Confirm the device answers by reading SECONDS (no writes).
     *  @param connection RegisterConnection pointing at the device. */
    explicit Ds1307Minimal(RegisterConnection& connection);

    /** @brief Read the current calendar clock value (one 7-byte burst from 0x00).
     *
     *  12-hour data is converted to 0–23. Check valid() (Full) to know whether the clock runs.
     *  @param dt Receives the date and time. */
    void getDatetime(DateTime& dt);

    /** @brief Write the calendar clock in one 7-byte transaction starting at 0x00.
     *
     *  Writes CH = 0 (starts the oscillator) and 24-hour mode.
     *  @param dt Date and time.
     *  @return false (and writes nothing) if any field is out of range. */
    bool setDatetime(const DateTime& dt);

protected:
    static constexpr uint8_t REG_SECONDS = 0x00;
    static constexpr uint8_t REG_HOURS   = 0x02;
    static constexpr uint8_t REG_DAY     = 0x03;
    static constexpr uint8_t REG_CONTROL = 0x07;
    static constexpr uint8_t REG_RAM     = 0x08;

    static constexpr uint8_t SECONDS_CH = 0x80;
    static constexpr uint8_t HOURS_12   = 0x40;
    static constexpr uint8_t HOURS_PM   = 0x20;

    RegisterConnection& _connection;

    static uint8_t _bcdToInt(uint8_t bcd);
    static uint8_t _intToBcd(uint8_t value);
    static uint8_t _decodeHour(uint8_t raw);
    static uint8_t _encodeHour(uint8_t hour, bool hour12);
    static bool _timeValid(uint8_t hour, uint8_t minute, uint8_t second);
    static bool _dateValid(uint16_t year, uint8_t month, uint8_t day, uint8_t weekday);
    static void _encodeDate(uint8_t* buf, uint16_t year, uint8_t month, uint8_t day, uint8_t weekday);
};
