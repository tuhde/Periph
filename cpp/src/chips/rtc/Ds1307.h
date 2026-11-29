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

/** @brief DS1307 full interface — extends Minimal with clock halt/start, partial time and date
 *  access, 12/24-hour mode, the square-wave / static output on SQW/OUT and the 56-byte
 *  battery-backed RAM.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Ds1307Full : public Ds1307Minimal {
public:
    /** @brief Size of the battery-backed SRAM in bytes (registers 0x08–0x3F). */
    static constexpr uint8_t RAM_SIZE = 56;

    /** @brief Construct the driver (same presence check as Minimal).
     *  @param connection RegisterConnection pointing at the device. */
    explicit Ds1307Full(RegisterConnection& connection) : Ds1307Minimal(connection) {}

    /** @brief Report whether the oscillator runs.
     *  @return true when SECONDS.CH = 0. */
    bool isRunning();

    /** @brief Stop the oscillator (CH = 1, keeping the seconds value); minimises the backup current. */
    void halt();

    /** @brief Start the oscillator (CH = 0, keeping the seconds value). */
    void start();

    /** @brief Report whether the clock holds a valid time.
     *
     *  CH = 1 after the first power-up or a lost backup supply; the chip gives no other sign of
     *  an earlier power loss.
     *  @return true when CH = 0. */
    bool valid();

    /** @brief Read the time registers (0x00–0x02).
     *  @param hour Receives 0–23.
     *  @param minute Receives 0–59.
     *  @param second Receives 0–59. */
    void getTime(uint8_t& hour, uint8_t& minute, uint8_t& second);

    /** @brief Read the date registers (0x03–0x06).
     *  @param year Receives 2000–2099.
     *  @param month Receives 1–12.
     *  @param day Receives 1–31.
     *  @param weekday Receives 1=Monday..7=Sunday. */
    void getDate(uint16_t& year, uint8_t& month, uint8_t& day, uint8_t& weekday);

    /** @brief Write SECONDS, MINUTES and HOURS in one transaction, keeping CH and the 12/24-hour mode.
     *  @param hour 0–23.
     *  @param minute 0–59.
     *  @param second 0–59.
     *  @return false (and writes nothing) if any field is out of range. */
    bool setTime(uint8_t hour, uint8_t minute, uint8_t second);

    /** @brief Write DAY, DATE, MONTH and YEAR in one transaction.
     *  @param year 2000–2099.
     *  @param month 1–12.
     *  @param day 1–31.
     *  @param weekday 1=Monday..7=Sunday.
     *  @return false (and writes nothing) if any field is out of range. */
    bool setDate(uint16_t year, uint8_t month, uint8_t day, uint8_t weekday);

    /** @brief Switch between 12- and 24-hour mode, re-entering the current hour.
     *
     *  getDatetime() and getTime() return 0–23 either way.
     *  @param hour12 true selects 12-hour (AM/PM) mode, false 24-hour mode. */
    void setHourMode(bool hour12);

    /** @brief Enable the square wave on SQW/OUT, or turn it off.
     *  @param frequencyHz 1, 4096, 8192 or 32768; 0 clears SQWE (the pin then follows OUT).
     *  @return false (and writes nothing) for any other frequency. */
    bool setSquareWave(uint32_t frequencyHz);

    /** @brief Drive SQW/OUT as a static level (SQWE = 0, OUT = level).
     *  @param level true releases the open-drain pin (high via the pull-up), false pulls it low. */
    void setOutput(bool level);

    /** @brief Read the CONTROL register.
     *  @return Raw CONTROL byte (OUT bit 7, SQWE bit 4, RS bits 1:0). */
    uint8_t getControl();

    /** @brief Read battery-backed SRAM (register 0x08 + address).
     *  @param address RAM offset 0–55.
     *  @param buf Receives the data.
     *  @param length 1..56 − address bytes (no wrap past offset 55).
     *  @return false (and reads nothing) if the range is outside the RAM. */
    bool readRam(uint8_t address, uint8_t* buf, size_t length);

    /** @brief Write battery-backed SRAM in one transaction (register 0x08 + address).
     *  @param address RAM offset 0–55.
     *  @param data Bytes to write.
     *  @param length 1..56 − address bytes (no wrap past offset 55).
     *  @return false (and writes nothing) if the range is outside the RAM. */
    bool writeRam(uint8_t address, const uint8_t* data, size_t length);

protected:
    static constexpr uint8_t CONTROL_OUT  = 0x80;
    static constexpr uint8_t CONTROL_SQWE = 0x10;
    static constexpr uint8_t CONTROL_RS   = 0x03;

    void _writeReg(uint8_t reg, uint8_t value);
    uint8_t _readReg(uint8_t reg);
    static bool _ramRange(uint8_t address, size_t length);
};
