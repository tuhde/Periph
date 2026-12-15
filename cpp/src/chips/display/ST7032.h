#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/CharLcdConnection.h"

/** @brief ST7032 character LCD controller (I2C, 3.3 V) — minimal interface.
 *
 *  Prints text on a 2 x 16 module such as the Newhaven NHD-C0216CiZ through an
 *  I2CCharLcdConnection (`specs/transport_charlcd.md`). The HD44780-compatible instruction set has
 *  an extension table (Function Set `IS = 1`) for bias / oscillator, booster, follower and
 *  contrast; the 3.3 V preset is sent at initialisation. The driver is write-only: every
 *  instruction and data byte is followed by a fixed wait (30 us, 2 ms after Clear / Return Home).
 *
 *  No heap allocation, no exceptions; failures are reported through valid().
 */
class ST7032Minimal {
public:
    static constexpr uint8_t COLUMNS = 16;
    static constexpr uint8_t ROWS    = 2;

    static constexpr uint8_t CMD_CLEAR    = 0x01;
    static constexpr uint8_t CMD_HOME     = 0x02;
    static constexpr uint8_t CMD_ENTRY    = 0x04;
    static constexpr uint8_t CMD_DISPLAY  = 0x08;
    static constexpr uint8_t CMD_SHIFT    = 0x10;
    static constexpr uint8_t CMD_FUNCTION = 0x20;
    static constexpr uint8_t CMD_CGRAM    = 0x40;
    static constexpr uint8_t CMD_DDRAM    = 0x80;
    static constexpr uint8_t CMD_BIAS     = 0x10;   ///< table 1: 0x10 | BS << 3 | F2..F0
    static constexpr uint8_t CMD_ICONADDR = 0x40;   ///< table 1
    static constexpr uint8_t CMD_POWER    = 0x50;   ///< table 1: | Ion << 3 | Bon << 2 | C5 << 1 | C4
    static constexpr uint8_t CMD_FOLLOWER = 0x60;   ///< table 1: | Fon << 3 | Rab2..0
    static constexpr uint8_t CMD_CONTRAST = 0x70;   ///< table 1: | C3..C0

    /** @brief Construct the driver and run the 2 x 16, 3.3 V initialisation sequence.
     *
     *  Interface reset (50 ms), Function Set `0x39`, Bias `0x14`, Contrast `0x78`, Power `0x56`
     *  (booster on), Follower `0x6C`, 200 ms, Function Set `0x38`, Display on `0x0C`, Clear,
     *  Entry Mode `0x06`.
     *
     *  @param connection I2CCharLcdConnection (address 0x3E, at most 400 kHz).
     */
    explicit ST7032Minimal(CharLcdConnection& connection);

    /** @brief False if the constructor arguments were unsupported. */
    bool valid() const { return _valid; }

    /** @brief Characters per line. */
    uint8_t columns() const { return _columns; }
    /** @brief Number of lines. */
    uint8_t rows() const { return _lines; }

    /** @brief Clear the display (Clear Display, 2 ms); the cursor goes to the top left. */
    void clear();

    /** @brief Return the cursor (and a shifted display) to the home position (Return Home, 2 ms). */
    void home();

    /** @brief Move the cursor to (@p col, @p row). Out-of-range positions are ignored. */
    void set_cursor(int col, int row);

    /** @brief Write text at the cursor, one data byte per character with a 30 us gap.
     *
     *  ASCII `0x20 .. 0x7D` is written as is; any other character becomes `?`. The cursor does
     *  not wrap to the next line.
     *
     *  @param text NUL-terminated string.
     */
    void write(const char* text);

    /** @brief Write one raw character code (including the CGRAM codes 0..7) at the cursor. */
    void write_char(uint8_t code);

    /** @brief Move the cursor to (@p col, @p row) and write @p text. */
    void print_at(int col, int row, const char* text);

protected:
    /** @brief Construct with a geometry and supply (used by ST7032Full). */
    ST7032Minimal(CharLcdConnection& connection, uint8_t lines, uint8_t columns, uint8_t supply, int contrast);

    CharLcdConnection& _connection;
    bool    _valid = false;
    uint8_t _lines = 2;
    uint8_t _columns = 16;
    uint8_t _physN = 1;      ///< N for the module's line count
    uint8_t _n = 1;          ///< Function Set N
    uint8_t _dh = 0;         ///< Function Set DH
    uint8_t _bon = 1;        ///< booster on
    uint8_t _ion = 0;        ///< ICON display on
    uint8_t _contrast = 40;  ///< C5..C0
    uint8_t _fon = 1;        ///< follower on
    uint8_t _rab = 4;        ///< Rab2..0
    uint8_t _bs = 0;         ///< bias 1/4
    uint8_t _f = 4;          ///< oscillator F2..F0
    uint8_t _display = 0x0C; ///< Display ON/OFF byte
    uint8_t _entry = 0x06;   ///< Entry Mode byte
    uint8_t _addr = 0;       ///< cached DDRAM address

    void _instr(uint8_t value, uint32_t waitUs = 30);
    void _data(uint8_t value);
    void _set_ddram(uint8_t address);
    uint8_t _function(uint8_t table) const;
    uint8_t _power_byte() const;
    uint8_t _bias_byte() const;
};

/** @brief ST7032 full interface — extends ST7032Minimal.
 *
 *  Adds 1 or 2 lines of 8 or 16 columns at 3.3 V or 5 V, display control (on/off, cursor, blink,
 *  entry mode, shift), contrast, booster, follower, bias, oscillator frequency, custom characters
 *  (CGRAM), double height, ICON RAM and raw instructions.
 */
class ST7032Full : public ST7032Minimal {
public:
    /** @brief Supply of the module (selects the booster preset). */
    enum Supply : uint8_t { SUPPLY_3V3 = 0, SUPPLY_5V = 1 };

    /** @brief Construct the driver and run the initialisation sequence of the preset.
     *  @param connection I2CCharLcdConnection.
     *  @param lines      1 or 2.
     *  @param columns    8 or 16.
     *  @param supply     SUPPLY_3V3 (booster on) or SUPPLY_5V (booster off).
     *  @param contrast   Contrast C5..C0 0..63, or -1 for the preset of the supply.
     *
     *  Unsupported values leave valid() false; every method is then a no-op.
     */
    explicit ST7032Full(CharLcdConnection& connection, uint8_t lines = 2, uint8_t columns = 16,
                        Supply supply = SUPPLY_3V3, int contrast = -1)
        : ST7032Minimal(connection, lines, columns, supply, contrast) {}

    /** @brief Turn the display on or off (the DDRAM content is kept). */
    void display(bool on);

    /** @brief Show or hide the underline cursor and the blinking block. */
    void cursor(bool on, bool blink = false);

    /** @brief Entry mode: cursor direction and display shift on write. */
    void set_entry_mode(bool increment, bool shift = false);

    /** @brief Shift the cursor one position. */
    void shift_cursor(bool right);

    /** @brief Shift the whole display one position (the cursor follows). */
    void shift_display(bool right);

    /** @brief Same as home(): Return Home, 2 ms. */
    void return_home() { home(); }

    /** @brief Set a raw DDRAM address 0x00 .. 0x7F (for use with display shift). */
    void set_ddram_address(uint8_t address);

    /** @brief Set the contrast C5..C0 (0..63). */
    void set_contrast(uint8_t value);

    /** @brief Switch the voltage booster on or off (needed at 3.3 V). */
    void set_booster(bool on);

    /** @brief Voltage follower on/off and V0 amplification (@p ratio Rab2..Rab0 0..7). */
    void set_follower(bool on, uint8_t ratio);

    /** @brief LCD bias: 1/5 (default) or 1/4 (@p quarter); the oscillator frequency is kept. */
    void set_bias(bool quarter);

    /** @brief Internal oscillator frequency F2..F0 (0..7, 4 = 183 Hz); the bias is kept. */
    void set_osc_frequency(uint8_t value);

    /** @brief Define a user character (CGRAM) and restore the DDRAM address.
     *  @param index Character code 0..7.
     *  @param rows  8 row patterns, 5 bits each (bit 4 = leftmost pixel).
     */
    void create_char(uint8_t index, const uint8_t rows[8]);

    /** @brief Double-height font: one line of columns() characters, only row 0 addressable.
     *
     *  On switches to 1-line mode (`N = 0`, `DH = 1`); off restores N for the line count and
     *  `DH = 0`. The cursor goes to (0, 0); DDRAM is not cleared.
     */
    void set_double_height(bool on);

    /** @brief ICON display on/off (the reference module has no icons). */
    void icon(bool on);

    /** @brief Write one ICON RAM byte (address 0..15). */
    void write_icon(uint8_t address, uint8_t value);

    /** @brief Send a raw instruction; waits 2 ms for 0x01 .. 0x03, else 30 us. */
    void send_command(uint8_t value);

    /** @brief Send a raw data byte and wait 30 us. */
    void send_data(uint8_t value);

private:
    void _ext_begin();
    void _ext_end();
    void _set_display_bit(uint8_t mask, bool on);
};
