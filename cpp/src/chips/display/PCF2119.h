#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief PCF2119x / PCF2113x character LCD controller/driver with icons — minimal interface.
 *
 *  Drives a 2 x 16 (PCF2119x) or 2 x 12 (PCF2113x) character LCD. The chip is the successor
 *  of the PCF2116 (HD44780-style instructions, control-byte framing) with an extended
 *  instruction table (H = 1) for icons, software-set LCD voltage, temperature compensation
 *  and display mirroring. Every I2C transaction starts with a control byte (Co RS 000000);
 *  the driver uses the plain Connection::write call with Co = 0: 0x00 followed by an
 *  instruction byte, or 0x40 followed by data bytes. It never reads the busy flag; every
 *  instruction is followed by a fixed wait (40 us, 2 ms after Clear / Return Home). The I2C
 *  address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); 400 kHz at most.
 *
 *  The PCF2119 needs an external reset on its POR pin, which the driver does not drive. The
 *  constructor runs the initialisation by instruction (works with and without it), zeroes
 *  the CGRAM (it also holds the icons), clears the display and switches it on.
 *
 *  LCD voltage: with @p vlcd = 0 the internal voltage generator stays OFF, which is right for
 *  modules with an external VLCD supply (switching the generator on against an external supply
 *  damages the chip). A module without an external supply shows nothing until @p vlcd (volts,
 *  2.2 .. 6.5) is given.
 *
 *  The library builds without exceptions: an unknown @p variant becomes 2119, a character set
 *  not available for the variant becomes 'A', and @p vlcd is clamped to 2.2 .. 6.5 V.
 *
 *  @param connection Configured I2C connection pointing at the device (400 kHz maximum).
 *  @param variant    2119 or 2113.
 *  @param charset    Character ROM of the type number: 'A', 'D', 'F', 'I', 'R', 'S' (PCF2119)
 *                    or 'A', 'D', 'E', 'W' (PCF2113).
 *  @param vlcd       Internal LCD voltage in volts, or 0 to leave the generator off.
 */
class PCF2119Minimal {
public:
    static constexpr uint8_t ADDR_SA0_LOW  = 0x3A;
    static constexpr uint8_t ADDR_SA0_HIGH = 0x3B;

    static constexpr uint8_t ROWS = 2;

    static constexpr uint8_t CTRL_INSTR = 0x00;
    static constexpr uint8_t CTRL_DATA  = 0x40;

    static constexpr uint8_t CMD_CLEAR    = 0x01;
    static constexpr uint8_t CMD_HOME     = 0x02;
    static constexpr uint8_t CMD_ENTRY    = 0x04;
    static constexpr uint8_t CMD_DISPLAY  = 0x08;
    static constexpr uint8_t CMD_SHIFT    = 0x10;
    static constexpr uint8_t CMD_FUNCTION = 0x20;
    static constexpr uint8_t CMD_CGRAM    = 0x40;
    static constexpr uint8_t CMD_DDRAM    = 0x80;

    explicit PCF2119Minimal(Connection& connection, uint16_t variant = 2119,
                            char charset = 'A', float vlcd = 0.0f);

    /** @brief Clear the display (2 ms); the cursor goes to the top left.
     *
     *  Set R shows the 0x20 glyph after Clear display, so the driver fills the DDRAM with
     *  the blank 0xA0 instead.
     */
    void clear();

    /** @brief Return the cursor (and a shifted display) to the home position (waits 2 ms). */
    void home();

    /** @brief Move the cursor to (@p col, @p row). Out-of-range positions are ignored.
     *
     *  @param col Column, 0 .. columns - 1.
     *  @param row Row, 0 .. rows - 1.
     */
    void set_cursor(int col, int row);

    /** @brief Write text at the cursor in one data transaction per 96 characters.
     *
     *  ASCII 0x20 .. 0x7E is written as is (offset by 0x80 for the character sets E, F, R
     *  and S, whose ROM holds ASCII at 0xA0 .. 0xFF); any other character becomes '?'. The
     *  cursor does not wrap to the next line.
     *
     *  @param text NUL-terminated string.
     */
    void write(const char* text);

    /** @brief Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     *  @param code Character code 0..255.
     */
    void write_char(uint8_t code);

    /** @brief Move the cursor to (@p col, @p row) and write @p text. */
    void print_at(int col, int row, const char* text);

    /** @brief Number of display rows of the current layout. */
    uint8_t rows() const { return _rows; }

    /** @brief Number of characters per line of the current layout. */
    uint8_t columns() const { return _columns; }

protected:
    Connection& _connection;
    uint16_t _variant;
    char _charset;
    uint8_t _offset;             ///< 0x80 for the sets E, F, R, S
    uint8_t _fullcols;           ///< 16 (PCF2119) or 12 (PCF2113)
    uint8_t _nicons;             ///< 160 or 120
    uint8_t _iaddr;              ///< CGRAM bytes holding icon bits, 32 or 24
    uint8_t _layout;             ///< 0 = 2 lines, 1 = 1 line, 2 = 1 line MUX 1:9
    uint8_t _columns, _rows;
    uint8_t _starts[2];          ///< DDRAM line start addresses
    uint8_t _va, _vb;            ///< VLCD codes
    uint8_t _stages;             ///< HV generator stages 2..4
    uint8_t _tc;                 ///< temperature level 0..3
    uint8_t _screen;             ///< L bit
    uint8_t _disp_cfg;           ///< P << 1 | Q
    uint8_t _icon_ctl;           ///< IM << 2 | IB << 1 | DM
    uint8_t _display;            ///< Display control byte
    uint8_t _entry;              ///< Entry mode byte
    uint8_t _addr;               ///< Tracked DDRAM address
    uint8_t _icons[32];          ///< Icon bits per CGRAM address
    uint8_t _iblink[32];         ///< Icons that blink

    static uint8_t _vlcd_code(float volts);
    void _apply_layout();
    uint8_t _function_byte(uint8_t h) const;
    void _instr(uint8_t byte, unsigned wait_us = 40);
    void _data(const uint8_t* codes, size_t len);
    void _ext_restore();
    void _init_sequence();
    void _clear_display();
    void _advance(size_t n);
    static void _delay_us(unsigned us);
};

/** @brief PCF2119x / PCF2113x full interface — extends PCF2119Minimal.
 *
 *  Adds the display layouts, display control (on/off, cursor, blink, entry mode, shifts),
 *  the LCD voltage generator (character and icon voltage, stages, temperature coefficient),
 *  160 / 120 icons with blink, mirroring, 16 user characters (CGRAM), raw character writes,
 *  re-initialisation and the optional busy-flag read-back.
 *
 *  Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink
 *  phase of the icons; create_char() on these codes overwrites icons.
 *
 *  Methods that can reject their arguments return @c false instead of throwing (the
 *  library builds on embedded targets without exceptions).
 */
class PCF2119Full : public PCF2119Minimal {
public:
    static constexpr uint8_t LAYOUT_2_LINES     = 0;  ///< 2 lines (default)
    static constexpr uint8_t LAYOUT_1_LINE      = 1;  ///< 1 line of twice the columns
    static constexpr uint8_t LAYOUT_1_LINE_MUX9 = 2;  ///< 1 line, MUX 1:9 (only line 1 is shown)

    explicit PCF2119Full(Connection& connection, uint16_t variant = 2119,
                         char charset = 'A', float vlcd = 0.0f);

    /** @brief Select the display layout (Function set); updates rows() and columns().
     *  @return false (and nothing is sent) if @p layout is invalid.
     */
    bool configure(uint8_t layout);

    /** @brief Run the initialisation sequence again with the current layout and voltage
     *  settings. Clears the text, the CGRAM and the icons.
     */
    void reset_by_instruction();

    /** @brief Turn the display on or off (the DDRAM content is kept; the voltage generator stops). */
    void display(bool on);

    /** @brief Show or hide the cursor (underline) and its blinking. */
    void cursor(bool on, bool blink = false);

    /** @brief Set the entry mode.
     *  @param increment true = address + 1 after a write, false = address - 1.
     *  @param shift     true = shift the display on every write.
     */
    void set_entry_mode(bool increment, bool shift = false);

    /** @brief Shift the whole display one position (the cursor follows). */
    void shift_display(bool right);

    /** @brief Shift the cursor one position. */
    void shift_cursor(bool right);

    /** @brief Set the LCD voltage VA of the character mode.
     *  @param volts 2.2 .. 6.5 V (never above 6.5 V), or 0 to switch the generator off
     *               (external VLCD supply).
     *  @return false (and nothing is sent) if @p volts is out of range.
     */
    bool set_vlcd(float volts);

    /** @brief Set the LCD voltage VB used in the icon mode (0 = generator off).
     *  @return false (and nothing is sent) if @p volts is out of range.
     */
    bool set_icon_vlcd(float volts);

    /** @brief Set the number of stages of the high-voltage generator (2, 3 or 4).
     *  @return false (and nothing is sent) if @p stages is invalid.
     */
    bool set_voltage_multiplier(uint8_t stages);

    /** @brief Set the temperature coefficient: level 0..3 = -0.16, -0.18, -0.21, -0.24 %/K.
     *  @return false (and nothing is sent) if @p level is invalid.
     */
    bool set_temperature_coefficient(uint8_t level);

    /** @brief Mirror the display columns (P) and/or rows (Q); both = rotate by 180 degrees. */
    void set_orientation(bool mirror_columns, bool mirror_rows);

    /** @brief Select the split-screen column connection (L bit). */
    void set_screen(bool mirrored);

    /** @brief Define a user character (CGRAM) and restore the DDRAM address.
     *
     *  @param index Character code 0..15 (0..3 / 4..7 double as icon patterns).
     *  @param rows  8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed
     *               with the cursor.
     *  @return false (and nothing is sent) if @p index is out of range.
     */
    bool create_char(uint8_t index, const uint8_t rows[8]);

    /** @brief Set the icon control bits IM, IB and DM.
     *
     *  Switching the blink on writes the blink-phase icon bytes. @p direct sets VLCD = VDD2
     *  and must NOT be used with an external VLCD supply.
     *
     *  @param icons_only true = icon-only mode (MUX 1:2).
     *  @param blink      true = icon blink enabled.
     *  @param direct     true = direct mode.
     */
    void set_icon_mode(bool icons_only, bool blink = false, bool direct = false);

    /** @brief Switch one icon on or off.
     *  @param index Icon 0..159 (PCF2113: 0..119).
     *  @param on    true = icon on.
     *  @param blink true = the icon blinks while the icon blink is enabled.
     *  @return false (and nothing is sent) if @p index is out of range.
     */
    bool set_icon(uint8_t index, bool on, bool blink = false);

    /** @brief Switch all icons off. */
    void clear_icons();

    /** @brief Write raw character codes at the cursor (one data transaction per 96 codes). */
    void write_chars(const uint8_t* codes, size_t len);

    /** @brief Read the busy flag and the address counter (needs a connection that can read).
     *
     *  Sends the control byte 0x00 and reads one byte (write_read).
     *
     *  @param busy    Set to the busy flag.
     *  @param address Set to the 7-bit address counter.
     *  @return Connection::ok() after the read.
     */
    bool read_busy(bool& busy, uint8_t& address);

private:
    void _set_display_bit(uint8_t mask, bool on);
    void _ext(const uint8_t* instructions, size_t n);
    void _cgram_write(uint8_t address, const uint8_t* data, size_t len);
    void _write_odd_phase(uint8_t start, uint8_t count);
};
