#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/CharLcdConnection.h"

/** @brief HD44780 character LCD (and SPLC780D, AiP31068, RW1063) — minimal interface.
 *
 *  Prints text on a 16 x 2 (or 20 x 4) module through any CharLcdConnection: a PCF8574 I2C
 *  backpack, a 4-bit parallel GPIO bus or a native I2C controller. The driver is write-only;
 *  every instruction is followed by a fixed wait. The constructor runs the initialisation
 *  sequence: interface reset, backlight on, function set, display off, clear, entry mode
 *  (increment, no shift), display on with cursor and blink off.
 *
 *  Contrast is set by the module's V0 potentiometer, not by software: a blank or solid-block
 *  display is almost always contrast.
 */
class HD44780Minimal {
public:
    static constexpr uint8_t ROM_A00 = 0;   ///< Japanese character ROM (default)
    static constexpr uint8_t ROM_A02 = 1;   ///< European character ROM

    static constexpr uint8_t CMD_CLEAR    = 0x01;
    static constexpr uint8_t CMD_HOME     = 0x02;
    static constexpr uint8_t CMD_ENTRY    = 0x04;
    static constexpr uint8_t CMD_DISPLAY  = 0x08;
    static constexpr uint8_t CMD_SHIFT    = 0x10;
    static constexpr uint8_t CMD_FUNCTION = 0x20;
    static constexpr uint8_t CMD_CGRAM    = 0x40;
    static constexpr uint8_t CMD_DDRAM    = 0x80;

    /** @brief Construct the driver and initialise the display.
     *  @param connection Link to the controller.
     *  @param columns    Characters per row.
     *  @param rows       1, 2 or 4; columns * rows must not exceed 80.
     *  @param rom        ROM_A00 or ROM_A02.
     *
     *  An unsupported geometry or ROM leaves valid() false; every method is then a no-op.
     */
    explicit HD44780Minimal(CharLcdConnection& connection, uint8_t columns = 16, uint8_t rows = 2,
                            uint8_t rom = ROM_A00);

    /** @brief False if the constructor arguments were unsupported. */
    bool valid() const { return _valid; }

    /** @brief Clear the display (spaces, address 0, shift undone, entry direction increment). */
    void clear();

    /** @brief Return the cursor to address 0 and undo a display shift; DDRAM is kept. */
    void home();

    /** @brief Move the cursor to (@p col, @p row). Out-of-range positions are ignored. */
    void set_cursor(int col, int row);

    /** @brief Write UTF-8 text at the cursor, one cell per code point, mapped to the ROM variant.
     *
     *  Code points 0x01 .. 0x0F pass through (CGRAM characters; newline and tab are not
     *  interpreted); characters the ROM does not have become '?'. Character code 0 cannot be
     *  part of a C string: use write_char(0).
     *
     *  @param text NUL-terminated UTF-8 string.
     */
    void write(const char* text);

    /** @brief Write one raw character code 0x00 .. 0xFF at the cursor. */
    void write_char(uint8_t code);

    /** @brief Move the cursor to (@p col, @p row) and write @p text. */
    void print_at(int col, int row, const char* text);

protected:
    /** @brief Construct with the 5 x 10 font option (used by HD44780Full). */
    HD44780Minimal(CharLcdConnection& connection, uint8_t columns, uint8_t rows, uint8_t rom, bool tallFont);

    CharLcdConnection& _connection;
    uint8_t _columns;
    uint8_t _rows;
    uint8_t _rom;
    bool    _tall = false;
    bool    _valid = false;
    uint8_t _display = 0x0C;     ///< Display ON/OFF byte: D, C, B
    uint8_t _address = 0;        ///< tracked DDRAM address counter
    bool    _increment = true;   ///< entry mode I/D

    void _command(uint8_t value);
    void _data(uint8_t value);
    void _step(bool forward);

private:
    void _init(bool tallFont);
};

/** @brief HD44780 full interface — extends HD44780Minimal.
 *
 *  Adds the 5 x 10 font, display / cursor / blink control, the backlight, entry mode, cursor
 *  and display shift, raw DDRAM addressing, user characters (CGRAM) and raw instruction /
 *  data access.
 */
class HD44780Full : public HD44780Minimal {
public:
    /** @brief Construct the driver and initialise the display.
     *  @param connection Link to the controller.
     *  @param columns    Characters per row.
     *  @param rows       1, 2 or 4; columns * rows must not exceed 80.
     *  @param rom        ROM_A00 or ROM_A02.
     *  @param tallFont   5 x 10 dot font; only used with rows == 1.
     */
    explicit HD44780Full(CharLcdConnection& connection, uint8_t columns = 16, uint8_t rows = 2,
                         uint8_t rom = ROM_A00, bool tallFont = false)
        : HD44780Minimal(connection, columns, rows, rom, tallFont) {}

    /** @brief Turn the display on or off (the DDRAM content is kept). */
    void display(bool on);

    /** @brief Show or hide the underline cursor and the blinking block. */
    void cursor(bool on, bool blink = false);

    /** @brief Switch the backlight; ignored where the link has none. */
    void backlight(bool on);

    /** @brief Set the cursor direction and the display shift on write.
     *  @param increment true = address + 1 after a write, false = address - 1.
     *  @param shift     true = shift the display on every write.
     */
    void set_entry_mode(bool increment, bool shift);

    /** @brief Move the cursor one position without writing. */
    void shift_cursor(bool right);

    /** @brief Shift every row of the display one position; DDRAM is unchanged. */
    void shift_display(bool right);

    /** @brief Set the raw DDRAM address 0x00 .. 0x7F, for text beyond the visible window. */
    void set_ddram_address(uint8_t address);

    /** @brief Define a user character in CGRAM and restore the DDRAM address.
     *
     *  It is shown by character code @p index (tall font: index * 2).
     *
     *  @param index 0 .. 7 (tall font: 0 .. 3).
     *  @param rows  8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10 rows).
     *  @return false (nothing written) if @p index is out of range.
     */
    bool create_char(uint8_t index, const uint8_t* rows);

    /** @brief Send a raw instruction; waits 5 ms for 0x01 .. 0x03, else 100 us.
     *
     *  Bypasses the address tracking: call set_cursor() afterwards.
     */
    void send_command(uint8_t value);

    /** @brief Send a raw data byte. Bypasses the address tracking. */
    void send_data(uint8_t value);
};
