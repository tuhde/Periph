package it.uhde.periph.chips.display;

import it.uhde.periph.connection.CharLcdConnection;

import java.io.IOException;

/**
 * ST7032 character LCD controller (I2C, 3.3 V) — minimal driver.
 *
 * <p>Prints text on a 2 x 16 module such as the Newhaven NHD-C0216CiZ through an
 * {@code I2CCharLcdConnection} ({@code specs/transport_charlcd.md}). The HD44780-compatible
 * instruction set has an extension table (Function Set {@code IS = 1}) for bias / oscillator,
 * booster, follower and contrast; the 3.3 V preset is sent at initialisation. The driver is
 * write-only: every instruction and data byte is followed by a fixed wait (30 us, 2 ms after
 * Clear / Return Home).
 */
public class St7032Minimal {

    /** Characters per line of the reference module. */
    public static final int COLUMNS = 16;
    /** Lines of the reference module. */
    public static final int ROWS = 2;

    protected static final int CMD_CLEAR    = 0x01;
    protected static final int CMD_HOME     = 0x02;
    protected static final int CMD_ENTRY    = 0x04;
    protected static final int CMD_DISPLAY  = 0x08;
    protected static final int CMD_SHIFT    = 0x10;
    protected static final int CMD_FUNCTION = 0x20;
    protected static final int CMD_CGRAM    = 0x40;
    protected static final int CMD_DDRAM    = 0x80;
    protected static final int CMD_BIAS     = 0x10;   // table 1: 0x10 | BS << 3 | F2..F0
    protected static final int CMD_ICONADDR = 0x40;   // table 1
    protected static final int CMD_POWER    = 0x50;   // table 1: | Ion << 3 | Bon << 2 | C5 << 1 | C4
    protected static final int CMD_FOLLOWER = 0x60;   // table 1: | Fon << 3 | Rab2..0
    protected static final int CMD_CONTRAST = 0x70;   // table 1: | C3..C0

    protected final CharLcdConnection connection;
    protected final int lines;
    protected final int columns;
    protected final int physN;       // N of the module's line count
    protected int n;                 // Function Set N
    protected int dh = 0;            // Function Set DH
    protected int bon;               // booster on
    protected int ion = 0;           // ICON display on
    protected int contrast;          // C5..C0
    protected int fon = 1;           // follower on
    protected int rab = 4;           // Rab2..0
    protected int bs = 0;            // bias 1/4
    protected int f = 4;             // oscillator F2..F0
    protected int display = 0x0C;    // Display ON/OFF byte
    protected int entry = 0x06;      // Entry Mode byte
    protected int addr = 0;          // cached DDRAM address

    /**
     * Construct a 2 x 16 driver for 3.3 V and run the initialisation sequence: interface reset
     * (50 ms), Function Set {@code 0x39}, Bias {@code 0x14}, Contrast {@code 0x78}, Power
     * {@code 0x56} (booster on), Follower {@code 0x6C}, 200 ms, Function Set {@code 0x38},
     * Display on {@code 0x0C}, Clear, Entry Mode {@code 0x06}.
     *
     * @param connection link to the controller (I2C address {@code 0x3E})
     * @throws IOException on bus error
     */
    public St7032Minimal(CharLcdConnection connection) throws IOException {
        this(connection, ROWS, COLUMNS, 0, -1);
    }

    /**
     * Construct the driver for a geometry and supply and run the initialisation sequence.
     *
     * @param connection link to the controller
     * @param lines      1 or 2
     * @param columns    8 or 16
     * @param supply     0 = 3.3 V (booster on), 1 = 5 V (booster off)
     * @param contrast   contrast C5..C0 0..63, or -1 for the preset of the supply
     * @throws IllegalArgumentException for unsupported lines, columns or supply
     * @throws IOException              on bus error
     */
    protected St7032Minimal(CharLcdConnection connection, int lines, int columns, int supply, int contrast)
            throws IOException {
        if (lines != 1 && lines != 2) throw new IllegalArgumentException("lines must be 1 or 2");
        if (columns != 8 && columns != 16) throw new IllegalArgumentException("columns must be 8 or 16");
        if (supply != 0 && supply != 1) throw new IllegalArgumentException("supply must be 0 (3.3 V) or 1 (5 V)");
        this.connection = connection;
        this.lines = lines;
        this.columns = columns;
        this.physN = lines == 2 ? 1 : 0;
        this.n = physN;
        this.bon = supply == 0 ? 1 : 0;
        this.contrast = contrast >= 0 ? contrast & 0x3F : (supply == 0 ? 40 : 9);

        connection.resetInterface();
        instr(function(1));
        instr(biasByte());
        instr(CMD_CONTRAST | (this.contrast & 0x0F));
        instr(powerByte());
        instr(CMD_FOLLOWER | (fon << 3) | rab);
        connection.delayMs(200);                 // booster / V0 settle
        instr(function(0));
        instr(display);
        instr(CMD_CLEAR, 2000);
        instr(entry);
        addr = 0;
    }

    /** @return characters per line. */
    public int columns() {
        return columns;
    }

    /** @return number of lines. */
    public int rows() {
        return lines;
    }

    /** Send one instruction byte and wait 30 us. */
    protected void instr(int value) throws IOException {
        instr(value, 30);
    }

    /** Send one instruction byte and wait {@code waitUs} microseconds. */
    protected void instr(int value, int waitUs) throws IOException {
        connection.write(value & 0xFF, false);
        if (waitUs >= 1000) connection.delayMs((waitUs + 999) / 1000);
        else connection.delayUs(waitUs);
    }

    /** Send one data byte and wait 30 us. */
    protected void data(int value) throws IOException {
        connection.write(value & 0xFF, true);
        connection.delayUs(30);
    }

    protected void setDdram(int address) throws IOException {
        addr = address & 0x7F;
        instr(CMD_DDRAM | addr);
    }

    /** Function Set byte (DL = 1) for the cached N / DH and instruction table 0 or 1. */
    protected int function(int table) {
        return CMD_FUNCTION | 0x10 | (n << 3) | (dh << 2) | (table & 1);
    }

    /** Power/ICON/Contrast high byte from the cached Ion, Bon and contrast. */
    protected int powerByte() {
        return CMD_POWER | (ion << 3) | (bon << 2) | ((contrast >> 4) & 3);
    }

    protected int biasByte() {
        return CMD_BIAS | (bs << 3) | f;
    }

    /**
     * Clear the display (Clear Display, 2 ms); the cursor goes to the top left.
     *
     * @throws IOException on bus error
     */
    public void clear() throws IOException {
        instr(CMD_CLEAR, 2000);
        addr = 0;
    }

    /**
     * Return the cursor (and a shifted display) to the home position (Return Home, 2 ms).
     *
     * @throws IOException on bus error
     */
    public void home() throws IOException {
        instr(CMD_HOME, 2000);
        addr = 0;
    }

    /**
     * Move the cursor. Out-of-range positions are ignored.
     *
     * @param col column, 0 .. columns - 1
     * @param row row, 0 .. rows - 1
     * @throws IOException on bus error
     */
    public void setCursor(int col, int row) throws IOException {
        int visible = dh == 1 ? 1 : lines;
        if (col < 0 || row < 0 || col >= columns || row >= visible) return;
        setDdram(row * 0x40 + col);
    }

    /**
     * Write text at the cursor, one data byte per character with a 30 us gap. ASCII
     * {@code 0x20 .. 0x7D} is written as is; any other character becomes {@code ?}. The cursor
     * does not wrap to the next line.
     *
     * @param text the text
     * @throws IOException on bus error
     */
    public void write(String text) throws IOException {
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            writeChar(c >= 0x20 && c <= 0x7D ? c : '?');
        }
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..7) at the cursor.
     *
     * @param code character code 0..255
     * @throws IOException on bus error
     */
    public void writeChar(int code) throws IOException {
        data(code);
        addr = (addr + 1) & 0x7F;
    }

    /**
     * Move the cursor to (col, row) and write text.
     *
     * @param col  column
     * @param row  row
     * @param text the text
     * @throws IOException on bus error
     */
    public void printAt(int col, int row, String text) throws IOException {
        setCursor(col, row);
        write(text);
    }
}
