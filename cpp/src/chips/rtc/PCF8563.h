#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief PCF8563 real-time clock/calendar (NXP) — minimal interface.
 *
 *  BCD calendar clock (seconds..year, 24-hour, 2000–2099). The constructor
 *  reads the two control registers as a bus check (the chip has no identity
 *  register) and writes nothing. Fixed I²C address 0x51. The time registers
 *  are frozen during an access, so the driver always transfers 0x02–0x08 as
 *  one burst (must finish within 1 s). There is no battery switch-over.
 *
 *  Weekday convention: 0=Sunday..6=Saturday; the chip does not derive the
 *  weekday from the date — the host sets it.
 *
 *  @param connection RegisterConnection (I²C or SMBus) pointing at the device.
 */
class PCF8563Minimal {
public:
    /** @brief Fixed 7-bit I²C address — the PCF8563 has no address pins. */
    static constexpr uint8_t I2C_ADDRESS = 0x51;

    /** @brief Calendar clock value. `weekday` is 0=Sunday..6=Saturday;
     *  `hour` is 0–23; `year` is the full year (2000–2099). */
    struct DateTime {
        uint16_t year;
        uint8_t  month;
        uint8_t  day;
        uint8_t  weekday;
        uint8_t  hour;
        uint8_t  minute;
        uint8_t  second;
    };

    /** @brief Confirm the device answers (reads Control_status_1/2); no writes. */
    explicit PCF8563Minimal(RegisterConnection& connection);

    /** @brief Read the current calendar clock value (one 7-byte burst from
     *  0x02). The century bit is ignored. */
    void getDatetime(DateTime& dt);

    /** @brief Write the calendar clock in one transaction (0x02–0x08), with
     *  VL=0 (clock integrity guaranteed) and the century bit C=0.
     *  @return false (and writes nothing) if `dt.year` is outside 2000–2099. */
    bool setDatetime(const DateTime& dt);

protected:
    static constexpr uint8_t REG_CONTROL_STATUS_1 = 0x00;
    static constexpr uint8_t REG_CONTROL_STATUS_2 = 0x01;
    static constexpr uint8_t REG_VL_SECONDS       = 0x02;
    static constexpr uint8_t REG_MINUTES          = 0x03;
    static constexpr uint8_t REG_HOURS            = 0x04;
    static constexpr uint8_t REG_DAYS             = 0x05;
    static constexpr uint8_t REG_WEEKDAYS         = 0x06;
    static constexpr uint8_t REG_CENTURY_MONTHS   = 0x07;
    static constexpr uint8_t REG_YEARS            = 0x08;
    static constexpr uint8_t REG_MINUTE_ALARM     = 0x09;
    static constexpr uint8_t REG_HOUR_ALARM       = 0x0A;
    static constexpr uint8_t REG_DAY_ALARM        = 0x0B;
    static constexpr uint8_t REG_WEEKDAY_ALARM    = 0x0C;
    static constexpr uint8_t REG_CLKOUT_CONTROL   = 0x0D;
    static constexpr uint8_t REG_TIMER_CONTROL    = 0x0E;
    static constexpr uint8_t REG_TIMER            = 0x0F;

    RegisterConnection& _connection;

    void _writeReg(uint8_t reg, uint8_t value);
    uint8_t _readReg(uint8_t reg);
    void _writeRegs(uint8_t startReg, const uint8_t* data, size_t len);
    void _readRegs(uint8_t startReg, uint8_t* buf, size_t len);

    static uint8_t _bcdToInt(uint8_t bcd);
    static uint8_t _intToBcd(uint8_t value);
};

/** @brief PCF8563 full interface — extends Minimal with the voltage-low
 *  flag, clock stop/start, the minute/hour/day/weekday alarm, the countdown
 *  timer, programmable CLKOUT, the century bit, the alarm/timer flags and the
 *  interrupt API.
 *
 *  The `INT` pin is open-drain and active-low; CLKOUT is a separate pin.
 *
 *  @param connection RegisterConnection (I²C or SMBus) pointing at the device.
 */
class PCF8563Full : public PCF8563Minimal {
public:
    /** @brief Interrupt source bit — all enabled alarm fields matched (AF). */
    static constexpr uint8_t SOURCE_ALARM = 0x08;
    /** @brief Interrupt source bit — countdown period ended (TF). */
    static constexpr uint8_t SOURCE_TIMER = 0x04;

    /** @brief Alarm field value meaning "field disabled / ignored in the match". */
    static constexpr uint8_t ALARM_DISABLED = 0xFF;

    /** @brief Timer source clock (TD encoding). */
    enum class SourceClock : uint8_t {
        Hz4096 = 0x00,  ///< 4.096 kHz — 244 µs … 62.256 ms
        Hz64   = 0x01,  ///< 64 Hz — 15.625 ms … 3.984 s
        Hz1    = 0x02,  ///< 1 Hz — 1 s … 255 s
        Hz1_60 = 0x03,  ///< 1/60 Hz — 1 min … 4 h 15 min
    };

    /** @brief Alarm configuration; a field set to ALARM_DISABLED is ignored. */
    struct Alarm {
        uint8_t minute;
        uint8_t hour;
        uint8_t day;
        uint8_t weekday;
    };

    explicit PCF8563Full(RegisterConnection& connection);

    /** @brief Read the voltage-low flag — true if clock integrity is
     *  guaranteed (VL=0); false after power-up, a brown-out or an oscillator stop. */
    bool clockValid();
    /** @brief Clear VL without changing the time (the seconds value is rewritten unchanged). */
    void clearVl();
    /** @brief Stop the RTC divider chain (STOP=1); CLKOUT at 32.768 kHz stays available. */
    void stop();
    /** @brief Release the RTC divider chain (STOP=0); the first increment
     *  follows within one 8.192 kHz cycle. */
    void start();

    /** @brief Write the alarm registers (0x09–0x0C) and clear AF. Fields set
     *  to ALARM_DISABLED are ignored (AE_x=1); the alarm fires when every
     *  enabled field matches (minute resolution). */
    void setAlarm(const Alarm& alarm);
    /** @brief Decode the alarm registers (0x09–0x0C); disabled fields read
     *  as ALARM_DISABLED. */
    void getAlarm(Alarm& alarm);
    /** @brief Disable all four alarm fields (AE_x=1) and the alarm interrupt (AIE=0). */
    void disableAlarm();

    /** @brief Configure and start the countdown timer: stops it, loads the
     *  value, then sets the source clock and TE. TF is set at the end of every
     *  period (value / source clock). Does not set TIE — use enableInterrupt(SOURCE_TIMER).
     *  @param value Countdown value, 1–255.
     *  @param sourceClock Timer tick frequency.
     *  @param pulsed INT pulses per period (TI_TP=1) instead of following TF.
     *  @return false (and writes nothing) if `value` is 0. */
    bool configureTimer(uint8_t value, SourceClock sourceClock, bool pulsed = false);
    /** @brief Stop the timer (TE=0) and select the 1/60 Hz source for power saving. */
    void disableTimer();
    /** @brief Read the live countdown value (read until two consecutive reads agree). */
    uint8_t readTimer();

    /** @brief Drive CLKOUT, or disable it.
     *  @param frequencyHz 32768, 1024, 32 or 1 Hz; 0 disables CLKOUT (high impedance).
     *  @return false (and writes nothing) for any other frequency. */
    bool setClockOutput(uint32_t frequencyHz);

    /** @brief Write the century bit C (bit 7 of Century_months); the chip
     *  toggles it at the 99 → 00 rollover.
     *  @param value 0 or 1. */
    void setCentury(uint8_t value);

    /** @brief Read the alarm flag AF. */
    bool alarmFlag();
    /** @brief Read the timer flag TF. */
    bool timerFlag();
    /** @brief Clear AF (written 0; TF is written 1 and stays unchanged). */
    void clearAlarmFlag();
    /** @brief Clear TF (written 0; AF is written 1 and stays unchanged). */
    void clearTimerFlag();

    /** @brief Subscribe to interrupts on the INT pin (falling edge).
     *  Without a pin, call pollInterrupt() periodically instead.
     *  @param callback Called with the AF/TF bitmask (SOURCE_ALARM / SOURCE_TIMER).
     *  @param intPin Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin = nullptr);
    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();
    /** @brief Read Control_status_2, clear the reported AF/TF flags (TI_TP,
     *  AIE and TIE preserved) and return them — SOURCE_ALARM and/or SOURCE_TIMER. */
    uint8_t pollInterrupt();
    /** @brief Enable one or more interrupt sources (AIE / TIE).
     *  @param source Bitwise OR of SOURCE_ALARM and SOURCE_TIMER. */
    void enableInterrupt(uint8_t source);
    /** @brief Disable one or more interrupt sources (AIE / TIE).
     *  @param source Bitwise OR of SOURCE_ALARM and SOURCE_TIMER. */
    void disableInterrupt(uint8_t source);

protected:
    // Control_status_1 (0x00) bits.
    static constexpr uint8_t CS1_STOP  = 0x20;
    static constexpr uint8_t CS1_TESTC = 0x08;

    // Control_status_2 (0x01) bits; bits 7:5 must be written 0.
    static constexpr uint8_t CS2_TI_TP  = 0x10;
    static constexpr uint8_t CS2_AF     = 0x08;
    static constexpr uint8_t CS2_TF     = 0x04;
    static constexpr uint8_t CS2_AIE    = 0x02;
    static constexpr uint8_t CS2_TIE    = 0x01;
    static constexpr uint8_t CS2_FLAGS  = 0x0C;  // AF|TF: write 0 clears, 1 keeps
    static constexpr uint8_t CS2_CONFIG = 0x13;  // TI_TP|AIE|TIE

    static constexpr uint8_t VL         = 0x80;
    static constexpr uint8_t CENTURY    = 0x80;
    static constexpr uint8_t ALARM_AE   = 0x80;
    static constexpr uint8_t CLKOUT_FE  = 0x80;
    static constexpr uint8_t TIMER_TE   = 0x80;
    static constexpr uint8_t TIMER_TD_1_60HZ = 0x03;

    void (*_callback)(uint8_t flags) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static PCF8563Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();

    void _updateControl1(uint8_t clearMask, uint8_t setBits);
    void _updateControl2(uint8_t clearMask, uint8_t setBits, uint8_t clearFlags = 0);
    static uint8_t _enableBits(uint8_t source);
};
