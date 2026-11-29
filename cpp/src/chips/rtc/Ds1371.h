#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief DS1371 I²C 32-bit binary counter watchdog clock (Maxim Integrated) — minimal interface.
 *
 *  A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter that works as a
 *  periodic alarm (1 s tick), a watchdog (1/4096 s tick) or, when disabled, three bytes of RAM.
 *  The open-drain SQW/INT pin outputs a square wave (1 Hz, 4.096 / 8.192 / 32.768 kHz) or the
 *  alarm/watchdog interrupt. Fixed I²C address 0x68 (shared with the DS1307, DS3231 and
 *  PCF8523 — there is no identity register). The constructor reads STATUS once and writes
 *  nothing; the power-up defaults (oscillator running, 32.768 kHz square wave, counter
 *  disabled) are left as found.
 *
 *  Epoch convention: the counter is treated as Unix time (seconds since 1970-01-01 00:00:00 UTC),
 *  valid until 2106-02-07 06:28:15. Calendar conversion is done by the driver (UTC, no leap
 *  seconds). Weekday convention: ISO 8601, 1=Monday..7=Sunday.
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Ds1371Minimal {
public:
    /** @brief Fixed 7-bit I²C address. */
    static constexpr uint8_t I2C_ADDRESS = 0x68;

    /** @brief UTC calendar value. `weekday` is 1=Monday..7=Sunday; `hour` is 0–23;
     *  `year` is the full year (1970–2106). */
    struct DateTime {
        uint16_t year;
        uint8_t  month;
        uint8_t  day;
        uint8_t  weekday;
        uint8_t  hour;
        uint8_t  minute;
        uint8_t  second;
    };

    /** @brief Confirm the device answers by reading STATUS (no writes).
     *  @param connection RegisterConnection pointing at the device. */
    explicit Ds1371Minimal(RegisterConnection& connection);

    /** @brief Read the 32-bit time-of-day counter in one 4-byte burst.
     *  @return Seconds since the Unix epoch. Check oscillatorStopped() (Full) for validity. */
    uint32_t getSeconds();

    /** @brief Write the 32-bit counter in one transaction and clear OSF.
     *
     *  The write resets the divider chain; the next increment follows one second later.
     *  @param seconds Unix time, 0–4294967295. */
    void setSeconds(uint32_t seconds);

    /** @brief Read the counter and convert it to a UTC calendar date/time.
     *
     *  Does not check OSF; use oscillatorStopped() (Full) for that.
     *  @param dt Receives the date and time. */
    void getDatetime(DateTime& dt);

    /** @brief Convert a UTC calendar date/time to seconds and write the counter (clears OSF).
     *
     *  `weekday` is range-checked (1–7) but otherwise ignored.
     *  @param dt Date and time, 1970-01-01 00:00:00 .. 2106-02-07 06:28:15.
     *  @return false (and writes nothing) if any field is out of range. */
    bool setDatetime(const DateTime& dt);

    /** @brief Convert a counter value to a UTC calendar date/time.
     *  @param seconds Seconds since the Unix epoch.
     *  @param dt Receives the date and time. */
    static void secondsToDatetime(uint32_t seconds, DateTime& dt);

    /** @brief Convert a UTC calendar date/time to a counter value (weekday ignored).
     *  @param dt Date and time.
     *  @param seconds Receives seconds since the Unix epoch.
     *  @return false if a field is out of range or the result exceeds 32 bits. */
    static bool datetimeToSeconds(const DateTime& dt, uint32_t& seconds);

protected:
    static constexpr uint8_t REG_TOD0    = 0x00;
    static constexpr uint8_t REG_WDALM0  = 0x04;
    static constexpr uint8_t REG_CONTROL = 0x07;
    static constexpr uint8_t REG_STATUS  = 0x08;

    static constexpr uint8_t CTRL_EOSC  = 0x80;
    static constexpr uint8_t CTRL_WACE  = 0x40;
    static constexpr uint8_t CTRL_WDALM = 0x20;
    static constexpr uint8_t CTRL_INTCN = 0x08;
    static constexpr uint8_t CTRL_RS    = 0x06;
    static constexpr uint8_t CTRL_AIE   = 0x01;

    static constexpr uint8_t STAT_OSF = 0x80;
    static constexpr uint8_t STAT_AF  = 0x01;

    RegisterConnection& _connection;

    uint8_t _readReg(uint8_t reg);
    void _writeReg(uint8_t reg, uint8_t value);
};

/** @brief DS1371 full interface — extends Minimal with oscillator control, the square wave,
 *  the periodic alarm, the watchdog, the 3-byte RAM and the Level-2 interrupt API.
 *
 *  SQW/INT is either the square wave (INTCN = 0) or the interrupt (INTCN = 1); setSquareWave()
 *  and setAlarm()/setWatchdog()/enableInterrupt() switch it, whichever call happens last wins.
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Ds1371Full : public Ds1371Minimal {
public:
    /** @brief Interrupt source — periodic alarm (WD/ALM = 0, one-second tick). */
    static constexpr uint8_t SOURCE_ALARM = 0x01;
    /** @brief Interrupt source — watchdog timeout (WD/ALM = 1, 1/4096 s tick, 250 ms pulse). */
    static constexpr uint8_t SOURCE_WATCHDOG = 0x02;
    /** @brief STATUS bit 7 — oscillator stop flag. */
    static constexpr uint8_t STATUS_OSC_STOP = 0x80;
    /** @brief STATUS bit 0 — alarm/watchdog flag. */
    static constexpr uint8_t STATUS_ALARM = 0x01;
    /** @brief Largest value of the 24-bit watchdog/alarm counter. */
    static constexpr uint32_t COUNTER_MAX = 0xFFFFFF;
    /** @brief Size of the counter RAM in bytes. */
    static constexpr uint8_t RAM_SIZE = 3;

    /** @brief Construct the driver (same presence check as Minimal).
     *  @param connection RegisterConnection pointing at the device. */
    explicit Ds1371Full(RegisterConnection& connection) : Ds1371Minimal(connection) {}

    /** @brief Report the oscillator stop flag.
     *  @return true if the oscillator is or was stopped since OSF was last cleared (the counter
     *  value is then not valid). */
    bool oscillatorStopped();

    /** @brief Clear OSF (AF is left unchanged). */
    void clearOscillatorFlag();

    /** @brief Start the oscillator (EOSC = 0). */
    void startOscillator();

    /** @brief Stop the oscillator (EOSC = 1) for low-power standby; the counter halts, OSF is set. */
    void stopOscillator();

    /** @brief Output a square wave on SQW/INT, or turn it off.
     *  @param frequencyHz 1, 4096, 8192 or 32768 (INTCN = 0, RS2:RS1); 0 selects the interrupt
     *  mode with AIE = 0 so the pin stays high impedance.
     *  @return false (and writes nothing) for any other frequency. */
    bool setSquareWave(uint32_t frequencyHz);

    /** @brief Start the periodic alarm: AF is set every @p seconds seconds.
     *
     *  Clears WACE and WD/ALM, writes the 24-bit value, then sets WACE = 1. With
     *  @p enableInterrupt also sets INTCN = AIE = 1 (SQW/INT low until AF is cleared),
     *  otherwise AIE = 0.
     *  @param seconds Alarm period, 1–16777215.
     *  @param enableInterrupt Drive SQW/INT on the alarm.
     *  @return false (and writes nothing) if @p seconds is out of range. */
    bool setAlarm(uint32_t seconds, bool enableInterrupt = true);

    /** @brief Arm the watchdog: timeout = @p ticks / 4096 s.
     *
     *  Clears WACE, sets WD/ALM, writes the 24-bit value (WDS must be low meanwhile), then
     *  toggles WACE 0 → 1 with INTCN = AIE = 1. On timeout AF is set and SQW/INT pulses low
     *  for 250 ms. Keep it alive with feedWatchdog() or a rising edge on WDS.
     *  @param ticks Timeout in 1/4096 s ticks, 1–16777215.
     *  @return false (and writes nothing) if @p ticks is out of range. */
    bool setWatchdog(uint32_t ticks);

    /** @brief Reload and restart the watchdog by reading one counter byte. */
    void feedWatchdog();

    /** @brief Read the 24-bit watchdog/alarm counter seed (also feeds the watchdog).
     *  @return Counter value (seconds in alarm mode, 1/4096 s ticks in watchdog mode). */
    uint32_t getWatchdog();

    /** @brief Stop the alarm or watchdog (WACE = 0, AIE = 0). */
    void disableAlarm();

    /** @brief Report the alarm/watchdog flag.
     *  @return true when the counter reached zero (AF = 1). */
    bool alarmFlag();

    /** @brief Clear AF (OSF is written back unchanged); a watchdog pulse is not shortened. */
    void clearAlarmFlag();

    /** @brief Read the three watchdog/alarm bytes as RAM (only while WACE = 0).
     *  @param data Receives RAM_SIZE (3) bytes. */
    void readRam(uint8_t* data);

    /** @brief Write the three watchdog/alarm bytes as RAM in one transaction (only while WACE = 0).
     *  @param data RAM_SIZE (3) bytes. */
    void writeRam(const uint8_t* data);

    /** @brief Read the CONTROL register.
     *  @return Raw CONTROL byte (EOSC bit 7, WACE 6, WD/ALM 5, INTCN 3, RS2:RS1 2:1, AIE 0). */
    uint8_t getControl();

    /** @brief Subscribe to alarm/watchdog interrupts (falling edge on SQW/INT).
     *  @param callback Called with the pre-clear STATUS byte when AF was set.
     *  @param intPin Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint8_t status), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Read STATUS and clear AF if it is set.
     *  @return Pre-clear STATUS byte — mask with STATUS_ALARM / STATUS_OSC_STOP. */
    uint8_t pollInterrupt();

    /** @brief Select the counter mode for @p source, set INTCN = AIE = 1 and toggle WACE 0 → 1.
     *  @param source SOURCE_ALARM or SOURCE_WATCHDOG.
     *  @return false (and writes nothing) for any other value. */
    bool enableInterrupt(uint8_t source);

    /** @brief Disable the alarm/watchdog interrupt (AIE = WACE = INTCN = 0); SQW/INT returns to
     *  the square wave.
     *  @param source SOURCE_ALARM or SOURCE_WATCHDOG.
     *  @return false (and writes nothing) for any other value. */
    bool disableInterrupt(uint8_t source);

protected:
    void (*_callback)(uint8_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static Ds1371Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
    void _writeCounter(uint32_t value);
};
