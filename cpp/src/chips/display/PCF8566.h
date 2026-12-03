#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief PCF8566 24 × 4 universal LCD segment driver (NXP) — minimal interface.
 *
 *  Drives an LCD with up to four backplanes and 24 segments (up to twelve
 *  7-segment digits). The chip is write-only over I²C (0x3E with SA0 = VSS,
 *  0x3F with SA0 = VDD); every transaction is [command byte]… [data byte]…,
 *  where bit 7 of a command byte (C) marks whether another command follows.
 *
 *  The constructor runs the initialization sequence in one transaction:
 *  mode set 0xC8 (1:4 multiplex, 1/3 bias, display enabled, normal power,
 *  continued) and load data pointer 0 followed by 12 zero bytes that clear
 *  all 24 columns. Wait at least 1 ms after power-on before constructing it.
 *
 *  @param connection Plain I²C connection bound to 0x3E or 0x3F.
 */
class PCF8566Minimal {
public:
    /** @brief 7-bit I²C address with SA0 = VSS. */
    static constexpr uint8_t I2C_ADDRESS = 0x3E;
    /** @brief 7-bit I²C address with SA0 = VDD. */
    static constexpr uint8_t I2C_ADDRESS_SA0_HIGH = 0x3F;

    /** @brief Number of display RAM columns (segment outputs S0–S23). */
    static constexpr uint8_t COLUMNS = 24;
    /** @brief Longest data accepted by write_raw() in one transaction. */
    static constexpr size_t MAX_DATA = 24;

    /** @brief 7-segment bytes for digits 0–9 in the default 1:4 wiring (bits a c b DP f e g d). */
    static constexpr uint8_t SEVEN_SEG[10] = {0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB};
    /** @brief Decimal point bit; OR it into a SEVEN_SEG byte. */
    static constexpr uint8_t SEG_DP = 0x10;
    /** @brief Blank digit. */
    static constexpr uint8_t SEG_BLANK = 0x00;

    /** @brief Construct the driver and run the initialization sequence. */
    explicit PCF8566Minimal(Connection& connection);

    /** @brief Zero the display RAM (all segments off) with enough zero bytes
     *  to cover all 24 columns in the current drive mode. */
    void clear();

    /** @brief Load the data pointer and write raw display data bytes.
     *
     *  One byte covers 2 columns in 1:4 mode (8 / 4 / 3 in static / 1:2 / 1:3
     *  mode). An empty @p data sends nothing.
     *  @param address RAM column address, 0–23.
     *  @param data    Display data bytes.
     *  @param len     Number of bytes, at most MAX_DATA.
     *  @return false (nothing sent) if @p address or @p len is out of range. */
    bool write_raw(uint8_t address, const uint8_t* data, size_t len);

    /** @brief Write one 7-segment byte at RAM column @p position × 2 (1:4 mode).
     *  @param position Digit position, 0–11.
     *  @param segments Segment byte (bits a c b DP f e g d); see SEVEN_SEG and SEG_DP.
     *  @return false (nothing sent) if @p position is out of range. */
    bool set_digit_7seg(uint8_t position, uint8_t segments);

protected:
    static constexpr uint8_t CMD_MODE_SET      = 0x40;
    static constexpr uint8_t CMD_LOAD_PTR      = 0x00;
    static constexpr uint8_t CMD_DEVICE_SELECT = 0x60;
    static constexpr uint8_t CMD_BLINK         = 0x70;
    static constexpr uint8_t CMD_BANK_SELECT   = 0x78;
    static constexpr uint8_t CONTINUE          = 0x80;
    static constexpr uint8_t MODE_LP = 0x10;
    static constexpr uint8_t MODE_E  = 0x08;
    static constexpr uint8_t MODE_B  = 0x04;

    Connection& _connection;
    uint8_t _backplanes;

    static uint8_t _mode_code(uint8_t backplanes);
    static uint8_t _columns_per_byte(uint8_t backplanes);
    void _write_cmd(uint8_t cmd);
};

/** @brief PCF8566 full interface — extends Minimal with display enable, drive
 *  mode and bias, power-saving mode, blinking, RAM bank selection and device
 *  select for cascaded drivers.
 *
 *  Every mode-set command is rebuilt from the driver's copy of E, LP, bias and
 *  drive mode, so changing one field keeps the others.
 *
 *  @param connection Plain I²C connection bound to 0x3E or 0x3F.
 */
class PCF8566Full : public PCF8566Minimal {
public:
    static constexpr uint8_t BLINK_OFF    = 0;  ///< Blink off.
    static constexpr uint8_t BLINK_2_HZ   = 1;  ///< Blink at about 2 Hz.
    static constexpr uint8_t BLINK_1_HZ   = 2;  ///< Blink at about 1 Hz.
    static constexpr uint8_t BLINK_0_5_HZ = 3;  ///< Blink at about 0.5 Hz.
    static constexpr uint8_t BIAS_1_3 = 0;      ///< 1/3 bias.
    static constexpr uint8_t BIAS_1_2 = 1;      ///< 1/2 bias.

    /** @brief Construct the driver and run the initialization sequence. */
    explicit PCF8566Full(Connection& connection);

    /** @brief Enable the display (mode set with E = 1). */
    void enable();

    /** @brief Blank the display (E = 0); the RAM contents are kept. */
    void disable();

    /** @brief Set the drive mode and bias; display enable and power-saving are kept.
     *  @param backplanes 1 (static), 2 (1:2), 3 (1:3) or 4 (1:4 multiplex).
     *  @param bias       BIAS_1_3 or BIAS_1_2.
     *  @return false (nothing sent) if an argument is out of range. */
    bool set_mode(uint8_t backplanes, uint8_t bias = BIAS_1_3);

    /** @brief Switch power-saving mode (LP bit) on or off.
     *  @param on true for power-saving mode, false for normal mode. */
    void set_power_saving(bool on);

    /** @brief Set blinking.
     *  @param frequency      0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at 200 kHz).
     *  @param alternate_bank Alternate-RAM-bank blinking (static and 1:2 only).
     *  @return false (nothing sent) if @p frequency is out of range. */
    bool set_blink(uint8_t frequency, bool alternate_bank = false);

    /** @brief Select the RAM bank written to and the bank displayed (static and 1:2 only).
     *  @param input_bank  0 or 1: bank that stores arriving display data.
     *  @param output_bank 0 or 1: bank that is displayed.
     *  @return false (nothing sent) if a bank is not 0 or 1. */
    bool set_bank(uint8_t input_bank, uint8_t output_bank);

    /** @brief Set the subaddress counter (cascaded drivers).
     *  @param subaddress 0–7; must match the A0–A2 pins of the target device.
     *  @return false (nothing sent) if @p subaddress is out of range. */
    bool device_select(uint8_t subaddress);

    /** @brief RAM columns one data byte covers in the current mode.
     *  @return 8 (static), 4 (1:2), 3 (1:3) or 2 (1:4). */
    uint8_t columns_per_byte() const;

private:
    bool _enabled;
    bool _power_saving;
    uint8_t _bias;

    void _send_mode();
};
