#pragma once
#include <stdint.h>
#include <stddef.h>
#include "../../connection/Connection.h"

/** @brief PCF2116 character LCD controller/driver — minimal interface.
 *
 *  Drives a 2 x 24 character LCD (PCF2116x, MUX 1:32, G = 0: the LCD voltage is set by
 *  the external V0 input) out of the box. The chip has an HD44780-style instruction set
 *  but no register map: every I2C transaction starts with a control byte
 *  (Co RS R/W 0 0 0 0 0). The driver uses the plain Connection::write call with Co = 0:
 *  0x00 followed by an instruction byte, or 0x40 followed by data bytes. It never reads
 *  the busy flag; every instruction is followed by a fixed wait (40 us, 2 ms after
 *  Clear / Return Home). The I2C address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the
 *  chip supports 100 kHz at most.
 *
 *  The constructor waits for the internal power-up reset (2 ms), then sends Function set,
 *  Display control (display on, cursor off), Clear display and Entry mode (increment,
 *  no shift).
 *
 *  @param connection Configured I2C connection pointing at the device (100 kHz maximum).
 */
class PCF2116Minimal {
public:
    static constexpr uint8_t ADDR_SA0_LOW  = 0x3A;
    static constexpr uint8_t ADDR_SA0_HIGH = 0x3B;

    static constexpr uint8_t COLUMNS = 24;
    static constexpr uint8_t ROWS    = 2;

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

    /** @brief Construct the driver and initialise the chip (2 x 24, display on, cursor off). */
    explicit PCF2116Minimal(Connection& connection);

    /** @brief Clear the display (Clear display, 2 ms); the cursor goes to the top left. */
    void clear();

    /** @brief Return the cursor (and a shifted display) to the home position (waits 2 ms). */
    void home();

    /** @brief Move the cursor to (@p col, @p row). Out-of-range positions are ignored.
     *
     *  @param col Column, 0 .. columns - 1.
     *  @param row Row, 0 .. lines - 1.
     */
    void set_cursor(int col, int row);

    /** @brief Write text at the cursor in one data transaction per 96 characters.
     *
     *  ASCII 0x20 .. 0x7E is written as is; any other character becomes '?'. The cursor does
     *  not wrap to the next line (the DDRAM lines are not consecutive).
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

protected:
    /** @brief Construct with an explicit layout (used by PCF2116Full). */
    PCF2116Minimal(Connection& connection, uint8_t layout, bool generator);

    Connection& _connection;
    uint8_t _n, _m, _g;          ///< Function set bits N, M, G
    uint8_t _columns;
    uint8_t _lines;
    uint8_t _starts[4];          ///< DDRAM line start addresses
    uint8_t _display;            ///< Display control byte
    uint8_t _entry;              ///< Entry mode byte

    uint8_t _function_byte() const;
    void _set_layout(uint8_t layout, bool generator);
    void _instr(uint8_t byte, unsigned wait_us = 40);
    void _data(const uint8_t* codes, size_t len);
    void _init_sequence();
    static void _delay_us(unsigned us);
};

/** @brief PCF2116 full interface — extends PCF2116Minimal.
 *
 *  Adds the four layouts of the PCF2116x / PCF2114x family, the voltage generator bit,
 *  display control (on/off, cursor, blink, entry mode, shifts), 16 user characters (CGRAM),
 *  raw character writes, the initialisation-by-instruction sequence and the optional
 *  busy-flag read-back.
 *
 *  Methods that can reject their arguments return @c false instead of throwing (the
 *  library builds on embedded targets without exceptions).
 *
 *  @param connection Configured I2C connection pointing at the device (100 kHz maximum).
 *  @param layout     LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24 (default) or LAYOUT_4X12.
 *  @param generator  Function set G bit (on-chip VLCD generation, VLCD = V0 - 0.8 VDD).
 */
class PCF2116Full : public PCF2116Minimal {
public:
    static constexpr uint8_t LAYOUT_1X24 = 0;  ///< 1 line x 24 characters, MUX 1:16 (PCF2116x)
    static constexpr uint8_t LAYOUT_2X12 = 1;  ///< 2 lines x 12 characters, MUX 1:16 (PCF2114x)
    static constexpr uint8_t LAYOUT_2X24 = 2;  ///< 2 lines x 24 characters, MUX 1:32 (default)
    static constexpr uint8_t LAYOUT_4X12 = 3;  ///< 4 lines x 12 characters, MUX 1:32

    explicit PCF2116Full(Connection& connection, uint8_t layout = LAYOUT_2X24, bool generator = false);

    /** @brief Select the display layout and the voltage generator (Function set).
     *
     *  @param layout    LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24 or LAYOUT_4X12.
     *  @param generator true = G bit set (VLCD = V0 - 0.8 VDD), false = VLCD = V0.
     *  @return false (and nothing is sent) if @p layout is invalid.
     */
    bool configure(uint8_t layout, bool generator = false);

    /** @brief Number of display lines of the current layout. */
    uint8_t lines() const { return _lines; }

    /** @brief Number of characters per line of the current layout. */
    uint8_t columns() const { return _columns; }

    /** @brief Initialise by instruction (datasheet Table 9) for a supply that misses the reset.
     *
     *  Three function sets with the required waits, then the configured function set, display
     *  control, clear and entry mode.
     */
    void reset_by_instruction();

    /** @brief Turn the display on or off (the DDRAM content is kept). */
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

    /** @brief Define a user character (CGRAM) and set the address counter back to DDRAM address 0.
     *
     *  Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by writing
     *  the shadowed pattern of the characters below them first (the CGRAM address
     *  auto-increments past 0x3F).
     *
     *  @param index Character code 0..15.
     *  @param rows  8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed
     *               with the cursor.
     *  @return false (and nothing is sent) if @p index is out of range.
     */
    bool create_char(uint8_t index, const uint8_t rows[8]);

    /** @brief Write raw character codes at the cursor (one data transaction per 96 codes). */
    void write_chars(const uint8_t* codes, size_t len);

    /** @brief Read the busy flag and the address counter (needs a connection that can read).
     *
     *  Sends the control byte with R/W = 1, then reads one byte.
     *
     *  @param busy    Set to the busy flag.
     *  @param address Set to the 7-bit address counter.
     *  @return Connection::ok() after the read.
     */
    bool read_busy(bool& busy, uint8_t& address);

private:
    uint8_t _cgram[128];  ///< Shadow of the 16 user characters
    void _set_display_bit(uint8_t mask, bool on);
};
