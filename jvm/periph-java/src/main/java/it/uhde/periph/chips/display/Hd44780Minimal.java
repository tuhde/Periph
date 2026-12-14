package it.uhde.periph.chips.display;

import it.uhde.periph.connection.CharLcdConnection;

import java.io.IOException;
import java.util.Map;

/**
 * HD44780 (SPLC780D, AiP31068, RW1063) — character LCD driver (minimal driver).
 *
 * <p>Prints text on a 16 x 2 (or 20 x 4) module through any {@link CharLcdConnection}: a
 * PCF8574 backpack, a 4-bit parallel bus or a native I2C controller. The driver is
 * write-only; every instruction is followed by a fixed wait. Contrast is set by the module's
 * V0 potentiometer, not by software: a blank or solid-block display is almost always contrast.
 */
public class Hd44780Minimal {

    /** Japanese character ROM (most backpack modules). */
    public static final String ROM_A00 = "A00";
    /** European character ROM. */
    public static final String ROM_A02 = "A02";

    protected static final int CMD_CLEAR    = 0x01;
    protected static final int CMD_HOME     = 0x02;
    protected static final int CMD_ENTRY    = 0x04;
    protected static final int CMD_DISPLAY  = 0x08;
    protected static final int CMD_SHIFT    = 0x10;
    protected static final int CMD_FUNCTION = 0x20;
    protected static final int CMD_CGRAM    = 0x40;
    protected static final int CMD_DDRAM    = 0x80;

    private static final Map<Integer, Integer> A00 = table(
        "¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█",
        0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2, 0xE3, 0xE4, 0xE4, 0xE5, 0xE6, 0xE8, 0xEC, 0xEE,
        0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF);
    private static final Map<Integer, Integer> A02 = table(
        "⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμ",
        0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99, 0x9A, 0x9B, 0x9C,
        0x9D, 0x9E, 0xA8, 0xB8, 0xB5);

    protected final CharLcdConnection connection;
    protected final int columns;
    protected final int rows;
    protected final boolean a02;
    protected final boolean tallFont;
    protected int display = 0x0C;       // Display ON/OFF byte: D, C, B
    protected int address = 0;          // tracked DDRAM address counter
    protected boolean increment = true; // entry mode I/D

    /**
     * Construct a 16 x 2 driver with the A00 ROM and initialise the display.
     *
     * @param connection link to the controller
     * @throws IOException on bus error
     */
    public Hd44780Minimal(CharLcdConnection connection) throws IOException {
        this(connection, 16, 2, ROM_A00);
    }

    /**
     * Construct the driver and initialise the display.
     *
     * @param connection link to the controller
     * @param columns    characters per row
     * @param rows       1, 2 or 4 ({@code columns * rows <= 80})
     * @param rom        {@link #ROM_A00} or {@link #ROM_A02}
     * @throws IllegalArgumentException for an unsupported geometry or ROM
     * @throws IOException              on bus error
     */
    public Hd44780Minimal(CharLcdConnection connection, int columns, int rows, String rom) throws IOException {
        this(connection, columns, rows, rom, false);
    }

    protected Hd44780Minimal(CharLcdConnection connection, int columns, int rows, String rom, boolean tallFont)
            throws IOException {
        if ((rows != 1 && rows != 2 && rows != 4) || columns < 1 || columns * rows > 80) {
            throw new IllegalArgumentException("unsupported geometry " + columns + "x" + rows);
        }
        if (!ROM_A00.equals(rom) && !ROM_A02.equals(rom)) {
            throw new IllegalArgumentException("rom must be A00 or A02");
        }
        this.connection = connection;
        this.columns = columns;
        this.rows = rows;
        this.a02 = ROM_A02.equals(rom);
        this.tallFont = tallFont && rows == 1;

        connection.resetInterface();
        connection.setBacklight(true);
        int function = CMD_FUNCTION;
        if (connection.interfaceBits() == 8) function |= 0x10;
        if (rows > 1) function |= 0x08;
        if (this.tallFont) function |= 0x04;
        command(function);
        command(CMD_DISPLAY);
        connection.write(CMD_CLEAR, false);
        connection.delayMs(10);
        command(CMD_ENTRY | 0x02);
        command(display);
    }

    private static Map<Integer, Integer> table(String characters, int... codes) {
        var map = new java.util.HashMap<Integer, Integer>();
        int[] points = characters.codePoints().toArray();
        for (int i = 0; i < points.length; i++) map.put(points[i], codes[i]);
        return Map.copyOf(map);
    }

    private int code(int c) {
        if (c <= 0x0F) return c;
        if (a02) {
            if ((c >= 0x20 && c <= 0x7E) || (c >= 0xA1 && c <= 0xA7) || (c >= 0xA9 && c <= 0xAB) || c == 0xAE
                    || (c >= 0xB0 && c <= 0xB3) || (c >= 0xB5 && c <= 0xB7) || (c >= 0xB9 && c <= 0xFF)) {
                return c;
            }
            return A02.getOrDefault(c, (int) '?');
        }
        if (c >= 0x20 && c <= 0x7D && c != '\\') return c;
        if (c >= 0xFF61 && c <= 0xFF9F) return c - 0xFEC0;
        return A00.getOrDefault(c, (int) '?');
    }

    protected void command(int value) throws IOException {
        connection.write(value, false);
        if (value <= 0x03) connection.delayMs(5);
        else connection.delayUs(100);
    }

    protected void data(int value) throws IOException {
        connection.write(value, true);
        connection.delayUs(100);
    }

    /** Move the tracked address counter one cell, wrapping as the controller does. */
    protected void step(boolean forward) {
        int next = forward ? address + 1 : address - 1;
        if (rows > 1) {
            if (next == 0x28) next = 0x40;
            else if (next == 0x68 || next < 0) next = forward ? 0x00 : 0x67;
            else if (next == 0x3F) next = 0x27;
        } else if (next >= 0x50) {
            next = 0x00;
        } else if (next < 0) {
            next = 0x4F;
        }
        address = next;
    }

    /**
     * Fill the display with spaces, set address 0, undo a display shift and set the entry
     * direction to increment.
     *
     * @throws IOException on bus error
     */
    public void clear() throws IOException {
        command(CMD_CLEAR);
        address = 0;
        increment = true;
    }

    /**
     * Return the cursor to address 0 and undo a display shift; DDRAM is kept.
     *
     * @throws IOException on bus error
     */
    public void home() throws IOException {
        command(CMD_HOME);
        address = 0;
    }

    /**
     * Move the cursor. Out-of-range positions are ignored.
     *
     * @param col column, 0-based
     * @param row row, 0-based
     * @throws IOException on bus error
     */
    public void setCursor(int col, int row) throws IOException {
        if (col < 0 || row < 0 || col >= columns || row >= rows) return;
        int start = (row & 1) * 0x40 + (row >= 2 ? columns : 0);
        address = start + col;
        command(CMD_DDRAM | address);
    }

    /**
     * Write text at the cursor, one cell per code point, mapped to the ROM variant. Code points
     * 0x00..0x0F pass through (CGRAM characters; newline and tab are not interpreted);
     * characters the ROM does not have become '?'.
     *
     * @param text text to write
     * @throws IOException on bus error
     */
    public void write(String text) throws IOException {
        for (int c : text.codePoints().toArray()) writeChar(code(c));
    }

    /**
     * Write one raw character code at the cursor.
     *
     * @param code 0x00..0xFF
     * @throws IOException on bus error
     */
    public void writeChar(int code) throws IOException {
        data(code & 0xFF);
        step(increment);
    }

    /**
     * Move the cursor and write text.
     *
     * @param col  column, 0-based
     * @param row  row, 0-based
     * @param text text to write
     * @throws IOException on bus error
     */
    public void printAt(int col, int row, String text) throws IOException {
        setCursor(col, row);
        write(text);
    }
}
