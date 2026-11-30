#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief MAX31341 low-current I²C real-time clock (Maxim / Analog Devices) — minimal interface.
 *
 *  A BCD calendar clock (24-hour only, century bit, years 2000–2199) with two alarms, an 8-bit
 *  countdown timer, 64 bytes of RAM, a square-wave output, an external-clock input, an analog
 *  comparator / backup-battery input with trickle charger and a 5 nA data-retention mode. Fixed
 *  I²C address 0x69.
 *
 *  The chip powers up with its digital block in reset and the oscillator off. The constructor
 *  reads RevID_reg (upper nibble must be 0x1, otherwise valid() stays false and nothing is
 *  written), then writes SWRSTN = 1 / OSCONZ = 0 only if the chip is still in that state (a
 *  running clock is never reset) and keeps Rd_RTC = 1.
 *
 *  Weekday convention: 1=Monday..7=Sunday (the chip's Day register has no fixed meaning).
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Max31341Minimal {
public:
    /** @brief Fixed 7-bit I²C address. */
    static constexpr uint8_t I2C_ADDRESS = 0x69;

    /** @brief Calendar value. `weekday` is 1=Monday..7=Sunday; `hour` is 0–23;
     *  `year` is the full year (2000–2199). */
    struct DateTime {
        uint16_t year;
        uint8_t  month;
        uint8_t  day;
        uint8_t  weekday;
        uint8_t  hour;
        uint8_t  minute;
        uint8_t  second;
    };

    /** @brief Check the revision and start the chip if it is still in its power-up state.
     *  @param connection RegisterConnection pointing at the device. */
    explicit Max31341Minimal(RegisterConnection& connection);
    virtual ~Max31341Minimal() = default;

    /** @brief Whether the constructor found a MAX31341 (REVID = 0x1).
     *  @return true if the revision matched. */
    bool valid() const { return _valid; }

    /** @brief Read the running clock in one burst (0x06–0x0C).
     *  @param dt Receives the date and time (the century bit adds 100 years). */
    void getDatetime(DateTime& dt);

    /** @brief Write the time registers in one transaction and load them into the clock.
     *
     *  Pulses Set_RTC (1, wait 10 ms, 0); the new time starts counting one second later.
     *  @param dt Date and time, year 2000–2199, day 1–31, weekday 1–7.
     *  @return false (and writes nothing) if any field is out of range. */
    bool setDatetime(const DateTime& dt);

protected:
    static constexpr uint8_t REG_CONFIG1       = 0x00;
    static constexpr uint8_t REG_CONFIG2       = 0x01;
    static constexpr uint8_t REG_INT_POLARITY  = 0x02;
    static constexpr uint8_t REG_TIMER_CONFIG  = 0x03;
    static constexpr uint8_t REG_INT_EN        = 0x04;
    static constexpr uint8_t REG_INT_STATUS    = 0x05;
    static constexpr uint8_t REG_SECONDS       = 0x06;
    static constexpr uint8_t REG_ALM1_SEC      = 0x0D;
    static constexpr uint8_t REG_ALM2_MIN      = 0x11;
    static constexpr uint8_t REG_TIMER_COUNT   = 0x14;
    static constexpr uint8_t REG_TIMER_INIT    = 0x15;
    static constexpr uint8_t REG_RAM           = 0x16;
    static constexpr uint8_t REG_PWR_MGMT      = 0x56;
    static constexpr uint8_t REG_TRICKLE       = 0x57;
    static constexpr uint8_t REG_CLOCK_SYNC    = 0x58;
    static constexpr uint8_t REG_REVID         = 0x59;

    static constexpr uint8_t CFG1_ECLK   = 0x80;
    static constexpr uint8_t CFG1_INTCN  = 0x40;
    static constexpr uint8_t CFG1_CLKSEL = 0x30;
    static constexpr uint8_t CFG1_OSCONZ = 0x08;
    static constexpr uint8_t CFG1_RS     = 0x06;
    static constexpr uint8_t CFG1_SWRSTN = 0x01;

    static constexpr uint8_t CFG2_DATA_RETEN  = 0x40;
    static constexpr uint8_t CFG2_BREF        = 0x30;
    static constexpr uint8_t CFG2_I2C_TIMEOUT = 0x08;
    static constexpr uint8_t CFG2_RD_RTC      = 0x04;
    static constexpr uint8_t CFG2_SET_RTC     = 0x02;

    RegisterConnection& _connection;
    bool _valid = false;

    uint8_t _readReg(uint8_t reg);
    void _writeReg(uint8_t reg, uint8_t value);
    void _updateReg(uint8_t reg, uint8_t clear, uint8_t set);
    /** @brief Wait ms milliseconds (virtual so tests can skip the wait). */
    virtual void _delay(uint32_t ms);
};

/** @brief MAX31341 full interface — extends Minimal with the oscillator flag and control, both
 *  alarms, the countdown timer, square wave and external clock, the comparator / power
 *  management / trickle charger, the D1 input, the bus timeout, data retention, the RAM and the
 *  Level-3 interrupt API.
 *
 *  Int_status_reg clears all flags on a read; the driver keeps flags it has read but not yet
 *  reported, so oscillatorStopped(), alarmFlag() and pollInterrupt()/clearFlags() never lose a
 *  flag to one another.
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class Max31341Full : public Max31341Minimal {
public:
    /** @brief Interrupt source — alarm 1 match. */
    static constexpr uint8_t SOURCE_ALARM1 = 0x01;
    /** @brief Interrupt source — alarm 2 match. */
    static constexpr uint8_t SOURCE_ALARM2 = 0x02;
    /** @brief Interrupt source — countdown timer reached zero. */
    static constexpr uint8_t SOURCE_TIMER = 0x04;
    /** @brief Interrupt source — edge on D1. */
    static constexpr uint8_t SOURCE_DIGITAL = 0x10;
    /** @brief Interrupt source — AIN crossed the threshold (power-fail flag in power-management mode). */
    static constexpr uint8_t SOURCE_ANALOG = 0x20;
    /** @brief Status bit 7 — external clock out of range. */
    static constexpr uint8_t STATUS_LOSS_OF_SIGNAL = 0x80;
    /** @brief Status bit 6 — oscillator stopped. */
    static constexpr uint8_t STATUS_OSC_STOP = 0x40;
    /** @brief Size of the RAM in bytes. */
    static constexpr uint8_t RAM_SIZE = 64;
    /** @brief Alarm field value meaning "don't care" (masked). */
    static constexpr int8_t ANY = -1;
    /** @brief setPowerManagement(): automatic supply selection. */
    static constexpr int8_t SUPPLY_AUTO = -1;
    /** @brief setPowerManagement(): run from VCC (manual). */
    static constexpr int8_t SUPPLY_VCC = 0;
    /** @brief setPowerManagement(): run from AIN, the backup supply (manual). */
    static constexpr int8_t SUPPLY_BACKUP = 1;

    /** @brief Alarm fields; ANY (-1) masks a field. `day` (weekday 1–7) and `date` (1–31) are
     *  exclusive; alarm 2 has no `second`. */
    struct Alarm {
        int8_t second;
        int8_t minute;
        int8_t hour;
        int8_t day;
        int8_t date;
    };

    /** @brief Construct the driver (same init as Minimal).
     *  @param connection RegisterConnection pointing at the device. */
    explicit Max31341Full(RegisterConnection& connection) : Max31341Minimal(connection) {}

    /** @brief Report (and consume) the oscillator stop flag OSF.
     *  @return true if the oscillator stopped since the flag was last reported. */
    bool oscillatorStopped();

    /** @brief Start the oscillator (OSCONZ = 0). */
    void startOscillator();

    /** @brief Stop the oscillator (OSCONZ = 1); the clock stops counting. */
    void stopOscillator();

    /** @brief Reset the digital block (SWRSTN 0 → 1), keeping Config_reg1. */
    void softReset();

    /** @brief Program alarm 1 or 2 and enable its flag/interrupt (A1IE/A2IE = 1).
     *
     *  Only the datasheet's rate-table combinations are accepted: the given fields must be a
     *  contiguous run from the lowest one (second for alarm 1, minute for alarm 2); all ANY =
     *  every second (alarm 1) / every minute (alarm 2).
     *  @param index 1 or 2.
     *  @param alarm Fields; ANY masks a field.
     *  @return false (and writes nothing) on a bad index, range or combination. */
    bool setAlarm(uint8_t index, const Alarm& alarm);

    /** @brief Decode the alarm registers.
     *  @param index 1 or 2.
     *  @param alarm Receives the fields; masked fields (and alarm 2's second) are ANY.
     *  @return false for a bad index. */
    bool getAlarm(uint8_t index, Alarm& alarm);

    /** @brief Disable an alarm's interrupt and flag (A1IE/A2IE = 0).
     *  @param index 1 or 2.
     *  @return false for a bad index. */
    bool disableAlarm(uint8_t index);

    /** @brief Report (and consume) an alarm flag A1F/A2F.
     *  @param index 1 or 2.
     *  @return true if the alarm matched since the flag was last reported (false for a bad index). */
    bool alarmFlag(uint8_t index);

    /** @brief Read Int_status_reg (clearing it) and drop all kept flags.
     *  @return Every flag set since the flags were last reported (SOURCE_* / STATUS_* bits). */
    uint8_t clearFlags();

    /** @brief Output a square wave on INTB/CLKOUT, or switch it to interrupt output.
     *  @param frequencyHz 1, 4096, 8192 or 32768 (INTCN = 0); 0 sets INTCN = 1.
     *  @return false (and writes nothing) for any other frequency. */
    bool setSquareWave(uint32_t frequencyHz);

    /** @brief Synchronise to a reference on INTA/CLKIN, or use the crystal.
     *  @param frequencyHz 1, 50, 60 or 32768 (ECLK = 1, CLKSEL, Clock_sync_reg); 0 returns to the
     *  internal oscillator.
     *  @return false (and writes nothing) for any other frequency. */
    bool setExternalClock(uint32_t frequencyHz);

    /** @brief Start the countdown: TIF is set after count / frequencyHz seconds.
     *  @param count 1–255.
     *  @param frequencyHz 1024, 256, 64 or 16.
     *  @param repeat Reload Timer_Init at zero and keep counting.
     *  @return false (and writes nothing) if an argument is out of range. */
    bool setTimer(uint8_t count, uint16_t frequencyHz, bool repeat = false);

    /** @brief Pause the running countdown (TPAUSE = 1). */
    void pauseTimer();

    /** @brief Resume a paused countdown (TPAUSE = 0). */
    void resumeTimer();

    /** @brief Stop and reset the countdown (TE = 0, TPAUSE = 0). */
    void stopTimer();

    /** @brief Read the current countdown value.
     *  @return Timer_Count, 0–255. */
    uint8_t readTimer();

    /** @brief Use AIN as a threshold comparator (D_MODE = 00).
     *  @param thresholdV 1.3, 1.7, 2.0 or 2.2 V (BREF).
     *  @param rising Flag on a rising (true) or falling (false) crossing (AIP).
     *  @return false (and writes nothing) for another threshold. */
    bool setComparator(float thresholdV, bool rising = false);

    /** @brief Use AIN as backup supply with power management (D_MODE = 01).
     *  @param supply SUPPLY_AUTO, SUPPLY_VCC or SUPPLY_BACKUP.
     *  @return false (and writes nothing) for another value. */
    bool setPowerManagement(int8_t supply = SUPPLY_AUTO);

    /** @brief Configure the trickle charger from VCC to AIN (power-management mode only).
     *  @param resistorKohm 3, 6 or 11; 0 turns the charger off.
     *  @param diode Add a series diode to the Schottky diode.
     *  @return false (and writes nothing) for another resistor value. */
    bool setTrickleCharger(uint8_t resistorKohm, bool diode = false);

    /** @brief Select the D1 edge that sets EIF1 (EIP1).
     *  @param rising true = rising edge, false = falling edge. */
    void setDigitalInterruptPolarity(bool rising);

    /** @brief Enable or disable the I²C bus timeout (I2C_TIMEOUT_EN).
     *  @param enabled true keeps the timeout (power-up default). */
    void setTimeout(bool enabled);

    /** @brief Enter the 5 nA data-retention mode (DATA_RETEN = 1, then OSCONZ = 1). */
    void enterDataRetention();

    /** @brief Leave data-retention mode (DATA_RETEN = 0, then OSCONZ = 0). */
    void exitDataRetention();

    /** @brief Read RAM bytes in one burst.
     *  @param address 0–63.
     *  @param data Receives @p length bytes.
     *  @param length 1..64 - address.
     *  @return false (and reads nothing) if the range leaves the RAM. */
    bool readRam(uint8_t address, uint8_t* data, uint8_t length);

    /** @brief Write RAM bytes in one transaction.
     *  @param address 0–63.
     *  @param data @p length bytes.
     *  @param length 1..64 - address.
     *  @return false (and writes nothing) if the range leaves the RAM. */
    bool writeRam(uint8_t address, const uint8_t* data, uint8_t length);

    /** @brief Read the chip revision.
     *  @return REVID (RevID_reg bits 7:4), 0x1 for the MAX31341B/C. */
    uint8_t revision();

    /** @brief Subscribe to interrupts (falling edge on INTA or INTB).
     *  @param callback Called with the Int_status_reg flags when any is set.
     *  @param intPin Optional InputPin for this call, overriding connection.intPin(). */
    void onInterrupt(void (*callback)(uint8_t status), InputPin* intPin = nullptr);

    /** @brief Unsubscribe and stop delivery. */
    void offInterrupt();

    /** @brief Read (and thereby clear) Int_status_reg.
     *  @return Every flag set since the flags were last reported (SOURCE_* / STATUS_* bits). */
    uint8_t pollInterrupt();

    /** @brief Enable interrupt sources (Int_en_reg) and set INTCN = 1.
     *  @param source Bitwise OR of SOURCE_* constants.
     *  @return false (and writes nothing) if empty or unknown bits are set. */
    bool enableInterrupt(uint8_t source);

    /** @brief Disable interrupt sources (clear their Int_en_reg bits).
     *  @param source Bitwise OR of SOURCE_* constants.
     *  @return false (and writes nothing) if empty or unknown bits are set. */
    bool disableInterrupt(uint8_t source);

protected:
    uint8_t _pending = 0;
    void (*_callback)(uint8_t status) = nullptr;
    InputPin* _intPinUsed = nullptr;

    static Max31341Full* _activeInstance;
    static void _edgeTrampoline();
    void _handleEdge();
    uint8_t _readStatus();
    bool _takeFlag(uint8_t mask);
};
