#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/RegisterConnection.h"

/** @brief BQ32000 real-time clock with trickle charger and backup switchover (TI) — minimal interface.
 *
 *  Calendar clock (seconds..year, BCD, 24-hour only) for a 32.768 kHz crystal with an
 *  oscillator-fail flag, a STOP bit, a century bit, a −126…+63 ppm calibration, an automatic
 *  VCC/VBACK backup switchover and a trickle charger for supercaps. Fixed I²C address 0x68
 *  (shared with the DS3231, PCF8523 and others — there is no identity register). The constructor
 *  reads the seven clock registers once and writes nothing.
 *
 *  Weekday convention: 0=Sunday..6=Saturday (the chip stores 1..7). Registers 0x00–0x09 cannot
 *  be accessed while the chip runs from VBACK.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class BQ32000Minimal {
public:
    /** @brief Fixed 7-bit I²C address. */
    static constexpr uint8_t I2C_ADDRESS = 0x68;

    /** @brief Calendar clock value. `weekday` is 0=Sunday..6=Saturday; `hour` is 0–23;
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

    /** @brief Confirm the device answers by reading the clock registers (no writes).
     *  @param connection RegisterConnection pointing at the device. */
    explicit BQ32000Minimal(RegisterConnection& connection);

    /** @brief Read the current calendar clock value (one 7-byte burst from 0x00).
     *
     *  The registers are returned as read (century bit ignored); check oscillatorFailed() (Full)
     *  to know whether the time is valid.
     *  @param dt Receives the date and time. */
    void getDatetime(DateTime& dt);

    /** @brief Write the calendar clock in one 7-byte transaction starting at 0x00.
     *
     *  Writes STOP = 0, OF = 0 (clears the oscillator-fail flag) and CENT_EN = CENT = 0.
     *  @param dt Date and time; weekday 0–6 is stored as 1–7.
     *  @return false (and writes nothing) if `dt.year` is outside 2000–2099 or `dt.weekday` > 6. */
    bool setDatetime(const DateTime& dt);

protected:
    static constexpr uint8_t REG_SECONDS    = 0x00;
    static constexpr uint8_t REG_MINUTES    = 0x01;
    static constexpr uint8_t REG_CENT_HOURS = 0x02;
    static constexpr uint8_t REG_CAL_CFG1   = 0x07;
    static constexpr uint8_t REG_TCH2       = 0x08;
    static constexpr uint8_t REG_CFG2       = 0x09;
    static constexpr uint8_t REG_SF_KEY1    = 0x20;
    static constexpr uint8_t REG_SF_KEY2    = 0x21;
    static constexpr uint8_t REG_SFR        = 0x22;

    RegisterConnection& _connection;

    void _writeReg(uint8_t reg, uint8_t value);
    uint8_t _readReg(uint8_t reg);
    void _update(uint8_t reg, uint8_t clearMask, uint8_t setBits);

    static uint8_t _bcdToInt(uint8_t bcd);
    static uint8_t _intToBcd(uint8_t value);
};

/** @brief BQ32000 full interface — extends Minimal with the oscillator-fail flag, oscillator
 *  stop/start, the century bits, ppm calibration, the IRQ level and calibration test signal,
 *  the trickle charger and raw register access.
 *
 *  IRQ is an open-drain output, not an interrupt: the chip has no alarms or timers. Its pull-up
 *  must go to VCC.
 *
 *  @param connection RegisterConnection (I²C, 1-byte register address) pointing at the device.
 */
class BQ32000Full : public BQ32000Minimal {
public:
    /** @brief Lowest accepted setCalibration() value in ppm (reachable −126.1 plus rounding margin). */
    static constexpr float CALIBRATION_MIN_PPM = -126.5f;
    /** @brief Highest accepted setCalibration() value in ppm (reachable +63.1 plus rounding margin). */
    static constexpr float CALIBRATION_MAX_PPM = 63.5f;

    /** @brief Construct the driver (same presence check as Minimal).
     *  @param connection RegisterConnection pointing at the device. */
    explicit BQ32000Full(RegisterConnection& connection) : BQ32000Minimal(connection) {}

    /** @brief Read the oscillator-fail flag (MINUTES.OF).
     *  @return true after the first power-up or an oscillator interruption — the time is invalid
     *  until setDatetime() or clearOscillatorFail(). */
    bool oscillatorFailed();

    /** @brief Clear OF (read-modify-write of MINUTES, keeping the minutes value). */
    void clearOscillatorFail();

    /** @brief Stop the oscillator (SECONDS.STOP = 1); the clock no longer advances. */
    void stopOscillator();

    /** @brief Start the oscillator (SECONDS.STOP = 0). After the very first power application call
     *  stopOscillator() then startOscillator() once to make sure the oscillator runs. */
    void startOscillator();

    /** @brief Write the century bits of CENT_HOURS, keeping the hours.
     *  @param enable true enables century tracking (CENT toggles on 99 → 00).
     *  @param century Century bit 0 or 1 (meaning is user-defined). */
    void setCentury(bool enable, uint8_t century = 0);

    /** @brief Read the century bits.
     *  @param enabled Receives CENT_EN.
     *  @param century Receives CENT (0 or 1). */
    void getCentury(bool& enabled, uint8_t& century);

    /** @brief Set the calibration to the nearest achievable adjustment; OUT and FT are kept.
     *
     *  Positive values slow the RTC (S = 0, ≈ 2.03 ppm per step, up to +63.1), negative values speed
     *  it up (S = 1, ≈ 4.07 ppm per step, down to −126.1).
     *  @param ppm Adjustment in ppm, CALIBRATION_MIN_PPM…CALIBRATION_MAX_PPM.
     *  @return false (and writes nothing) outside the accepted range. */
    bool setCalibration(float ppm);

    /** @brief Read the current calibration adjustment.
     *  @return Adjustment in ppm (positive slows the RTC). */
    float getCalibration();

    /** @brief Drive IRQ as a static level (FT = 0, OUT = level).
     *  @param level true releases the open-drain output (high via the pull-up), false pulls it low. */
    void setIrq(bool level);

    /** @brief Output the calibration test signal on IRQ, or turn it off.
     *
     *  512 Hz excludes the ppm adjustment; 1 Hz includes it. SFR.FTF is written through the
     *  special-function key sequence (0x5E to 0x20, 0xC7 to 0x21).
     *  @param hz 512, 1, or 0 to return IRQ to the OUT level.
     *  @return false (and writes nothing) for other values. */
    bool setCalibrationOutput(uint16_t hz);

    /** @brief Enable the trickle charger (TCHE = 0x5, TCH2 = 1, TCFE = fetBypass).
     *
     *  Only for a supercap or a suitable rechargeable cell — never a primary coin cell. Reserved
     *  bits of TCH2 and CFG2 are preserved.
     *  @param fetBypass true also closes the FET bypass switch (TCFE). */
    void enableTrickleCharge(bool fetBypass = false);

    /** @brief Disable the trickle charger (TCHE = 0xA, TCH2 = 0, TCFE = 0). */
    void disableTrickleCharge();

    /** @brief Read one register.
     *  @param reg Register address 0x00–0x09.
     *  @return Register value 0–255, or -1 if reg is out of range. */
    int readRegister(uint8_t reg);

    /** @brief Write one register; for TCH2 (0x08) only bit 5 and for CFG2 (0x09) only bits 6 and
     *  3:0 are taken from value, the reserved bits keep their read values.
     *  @param reg Register address 0x00–0x09.
     *  @param value Register value.
     *  @return false (and writes nothing) if reg is out of range. */
    bool writeRegister(uint8_t reg, uint8_t value);

    /** @brief Convert a CAL_CFG1 value into the calibration adjustment in ppm.
     *  @param calCfg1 CAL_CFG1 byte (only S and CAL are used). */
    static float calibrationToPpm(uint8_t calCfg1);

    /** @brief S and CAL bits (`S << 5 | CAL`) for the nearest achievable adjustment.
     *  @param ppm Adjustment in ppm (must be within the accepted range). */
    static uint8_t ppmToCalibration(float ppm);

protected:
    static constexpr uint8_t SECONDS_STOP   = 0x80;
    static constexpr uint8_t MINUTES_OF     = 0x80;
    static constexpr uint8_t HOURS_CENT_EN  = 0x80;
    static constexpr uint8_t HOURS_CENT     = 0x40;
    static constexpr uint8_t CFG1_OUT       = 0x80;
    static constexpr uint8_t CFG1_FT        = 0x40;
    static constexpr uint8_t CFG1_S         = 0x20;
    static constexpr uint8_t CFG1_CAL       = 0x1F;
    static constexpr uint8_t TCH2_SWITCH    = 0x20;
    static constexpr uint8_t CFG2_TCFE      = 0x40;
    static constexpr uint8_t CFG2_MASK      = 0x4F;
    static constexpr uint8_t TCHE_ACTIVE    = 0x05;
    static constexpr uint8_t TCHE_INACTIVE  = 0x0A;
    static constexpr uint8_t SFR_FTF        = 0x01;

    void _writeSfr(uint8_t value);
};
