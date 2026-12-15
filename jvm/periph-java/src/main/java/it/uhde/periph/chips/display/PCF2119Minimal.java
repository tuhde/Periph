package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * PCF2119x / PCF2113x — character LCD controller/driver with icons (minimal driver).
 *
 * <p>Drives a 2 x 16 (PCF2119x) or 2 x 12 (PCF2113x) character LCD. The chip is the successor
 * of the PCF2116 (HD44780-style instructions, control-byte framing) with an extended
 * instruction table (H = 1) for icons, software-set LCD voltage, temperature compensation and
 * display mirroring. Every I2C transaction starts with a control byte (Co RS 000000); the
 * driver uses the plain {@link Connection} {@code write} call with Co = 0: {@code 0x00}
 * followed by an instruction byte, or {@code 0x40} followed by data bytes. It never reads the
 * busy flag; every instruction is followed by a fixed wait (40 us, 2 ms after Clear / Return
 * Home). The I2C address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); 400 kHz at most.
 *
 * <p>The PCF2119 needs an external reset on its POR pin, which the driver does not drive. The
 * constructor runs the initialisation by instruction (works with and without it), zeroes the
 * CGRAM (it also holds the icons), clears the display and switches it on.
 *
 * <p>LCD voltage: with {@code vlcd = 0} the internal voltage generator stays OFF, which is right
 * for modules with an external VLCD supply (switching the generator on against an external
 * supply damages the chip). A module without an external supply shows nothing until
 * {@code vlcd} (volts, 2.2 .. 6.5) is given.
 */
public class PCF2119Minimal {

    public static final int ADDR_SA0_LOW  = 0x3A;
    public static final int ADDR_SA0_HIGH = 0x3B;

    /** Lines of the default 2-line layout. */
    public static final int ROWS = 2;

    /** 2 lines (default). */
    public static final int LAYOUT_2_LINES = 0;
    /** 1 line of twice the columns. */
    public static final int LAYOUT_1_LINE = 1;
    /** 1 line, MUX 1:9 (only line 1 is shown). */
    public static final int LAYOUT_1_LINE_MUX9 = 2;

    protected static final int CTRL_INSTR = 0x00;
    protected static final int CTRL_DATA  = 0x40;

    protected static final int CMD_CLEAR    = 0x01;
    protected static final int CMD_HOME     = 0x02;
    protected static final int CMD_ENTRY    = 0x04;
    protected static final int CMD_DISPLAY  = 0x08;
    protected static final int CMD_SHIFT    = 0x10;
    protected static final int CMD_FUNCTION = 0x20;
    protected static final int CMD_CGRAM    = 0x40;
    protected static final int CMD_DDRAM    = 0x80;

    protected static final int[] TC_CODE = {0, 2, 1, 3};

    private static final int CHUNK = 96; // data bytes per transaction

    protected final Connection connection;
    protected final int variant;
    protected final char charset;
    protected final int offset;
    protected final int fullcols;
    protected final int nicons;
    protected final int iaddr;
    protected int layout = LAYOUT_2_LINES;
    protected int columns;
    protected int rows;
    protected int va;
    protected int vb;
    protected int stages = 4;
    protected int tc;
    protected int screen;
    protected int dispCfg;
    protected int iconCtl;
    protected int display = 0x0C;
    protected int entry = 0x06;
    protected int ddram;
    protected final int[] icons = new int[32];
    protected final int[] iblink = new int[32];

    /**
     * Construct the driver (PCF2119x, character set A, generator off) and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2119 address (400 kHz maximum)
     * @throws IOException on I2C error
     */
    public PCF2119Minimal(Connection connection) throws IOException {
        this(connection, 2119, "A", 0);
    }

    /**
     * Construct the driver for a chip variant and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2119 address (400 kHz maximum)
     * @param variant    2119 or 2113
     * @param charset    character ROM of the type number: A, D, F, I, R, S (PCF2119) or A, D, E, W (PCF2113)
     * @param vlcd       internal LCD voltage in volts (2.2 .. 6.5), or 0 to leave the generator off
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException unknown variant, character set not available for the variant, or vlcd out of range
     */
    public PCF2119Minimal(Connection connection, int variant, String charset, double vlcd) throws IOException {
        if (variant != 2119 && variant != 2113) {
            throw new IllegalArgumentException("variant must be 2119 or 2113");
        }
        String cs = charset.toUpperCase();
        String allowed = variant == 2119 ? "ADFIRS" : "ADEW";
        if (cs.length() != 1 || !allowed.contains(cs)) {
            throw new IllegalArgumentException("charset not available for this variant");
        }
        this.connection = connection;
        this.variant = variant;
        this.charset = cs.charAt(0);
        this.offset = "EFRS".contains(cs) ? 0x80 : 0;
        this.fullcols = variant == 2119 ? 16 : 12;
        this.nicons = variant == 2119 ? 160 : 120;
        this.iaddr = nicons / 5;
        this.va = vlcd == 0 ? 0 : vlcdCode(vlcd);
        applyLayout();
        initSequence();
    }

    /** @return the VLCD register code of {@code volts} (2.2 .. 6.5 V) */
    protected static int vlcdCode(double volts) {
        if (volts < 2.2 || volts > 6.5) {
            throw new IllegalArgumentException("vlcd must be 2.2 .. 6.5 V");
        }
        return Math.min(58, (int) Math.round((volts - 1.82) / 0.08));
    }

    /** Derive rows, columns from the layout without touching the bus. */
    protected void applyLayout() {
        if (layout == LAYOUT_1_LINE) {
            columns = 2 * fullcols;
            rows = 1;
        } else if (layout == LAYOUT_1_LINE_MUX9) {
            columns = fullcols;
            rows = 1;
        } else {
            columns = fullcols;
            rows = 2;
        }
    }

    /** @return the Function set instruction byte for instruction table {@code h} (0 or 1) */
    protected int functionByte(int h) {
        int m = layout == LAYOUT_1_LINE ? 0 : 1;
        int sl = layout == LAYOUT_1_LINE_MUX9 ? 1 : 0;
        return CMD_FUNCTION | 0x10 | (m << 2) | (sl << 1) | h;
    }

    private static void sleepUs(long us) {
        try {
            if (us >= 1000) {
                Thread.sleep(us / 1000);
            } else {
                Thread.sleep(0, (int) (us * 1000));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Send one instruction byte (control byte 0x00) and wait {@code waitUs} microseconds. */
    protected void instr(int b, long waitUs) throws IOException {
        connection.write(new byte[]{(byte) CTRL_INSTR, (byte) b});
        sleepUs(waitUs);
    }

    /** Send data bytes (control byte 0x40), one transaction per 96 bytes. */
    protected void data(byte[] codes, int off, int len) throws IOException {
        while (len > 0) {
            int count = Math.min(len, CHUNK);
            byte[] buf = new byte[1 + count];
            buf[0] = (byte) CTRL_DATA;
            System.arraycopy(codes, off, buf, 1, count);
            connection.write(buf);
            sleepUs(40);
            off += count;
            len -= count;
        }
    }

    /** Initialisation by instruction, extended-table values, CGRAM zeroing, clear, entry mode, display on. */
    protected void initSequence() throws IOException {
        sleepUs(2000);
        instr(0x30, 2000);
        instr(0x30, 2000);
        instr(0x30, 40);
        instr(functionByte(1), 40);
        instr(0x02 | screen, 40);
        instr(0x04 | dispCfg, 40);
        instr(0x08 | iconCtl, 40);
        instr(0x10 | TC_CODE[tc], 40);
        instr(0x40 | (stages - 2), 40);
        instr(0x80 | va, 40);
        instr(0xC0 | vb, 40);
        instr(functionByte(0), 40);
        instr(CMD_DISPLAY, 40);
        instr(CMD_DDRAM, 40);
        instr(CMD_CGRAM, 40);
        data(new byte[128], 0, 128);
        entry = 0x06;
        clearDisplay();
        instr(entry, 40);
        display = 0x0C;
        instr(display, 40);
    }

    /** Clear display, or the blank-0xA0 fill for character set R. */
    protected void clearDisplay() throws IOException {
        if (charset == 'R') {
            // Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
            byte[] blanks = new byte[80];
            java.util.Arrays.fill(blanks, (byte) 0xA0);
            instr(0x06, 40);
            instr(CMD_DDRAM, 40);
            data(blanks, 0, blanks.length);
            instr(CMD_HOME, 2000);
            entry = 0x06 | (entry & 1);
            instr(entry, 40);
        } else {
            instr(CMD_CLEAR, 2000);
        }
        ddram = 0;
    }

    /** Track the DDRAM address after {@code n} written characters. */
    protected void advance(int n) {
        ddram = ((entry & 2) != 0 ? ddram + n : ddram - n) & 0x7F;
    }

    /** @return the number of display rows of the current layout */
    public int rows() {
        return rows;
    }

    /** @return the number of characters per line of the current layout */
    public int columns() {
        return columns;
    }

    /**
     * Clear the display (2 ms); the cursor goes to the top left. Character set R shows the 0x20
     * glyph after Clear display, so the driver fills the DDRAM with the blank 0xA0 instead.
     *
     * @throws IOException on I2C error
     */
    public void clear() throws IOException {
        clearDisplay();
    }

    /**
     * Return the cursor (and a shifted display) to the home position (waits 2 ms).
     *
     * @throws IOException on I2C error
     */
    public void home() throws IOException {
        instr(CMD_HOME, 2000);
        ddram = 0;
    }

    /**
     * Move the cursor to ({@code col}, {@code row}). Out-of-range positions are ignored.
     *
     * @param col column, 0 .. columns - 1
     * @param row row, 0 .. rows - 1
     * @throws IOException on I2C error
     */
    public void setCursor(int col, int row) throws IOException {
        if (col < 0 || row < 0 || col >= columns || row >= rows) return;
        ddram = (row == 0 ? 0x00 : 0x40) + col;
        instr(CMD_DDRAM | ddram, 40);
    }

    /**
     * Write text at the cursor in one data transaction per 96 characters. ASCII 0x20 .. 0x7E is
     * written as is (offset by 0x80 for the character sets E, F, R and S, whose ROM holds ASCII
     * at 0xA0 .. 0xFF); any other character becomes {@code ?}. The cursor does not wrap to the
     * next line.
     *
     * @param text text to write
     * @throws IOException on I2C error
     */
    public void write(String text) throws IOException {
        byte[] codes = new byte[text.length()];
        for (int i = 0; i < codes.length; i++) {
            char c = text.charAt(i);
            codes[i] = (byte) ((c >= 0x20 && c <= 0x7E ? c : '?') | offset);
        }
        data(codes, 0, codes.length);
        advance(codes.length);
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     *
     * @param code character code 0..255
     * @throws IOException on I2C error
     */
    public void writeChar(int code) throws IOException {
        data(new byte[]{(byte) code}, 0, 1);
        advance(1);
    }

    /**
     * Move the cursor to ({@code col}, {@code row}) and write {@code text}.
     *
     * @param col  column
     * @param row  row
     * @param text text to write
     * @throws IOException on I2C error
     */
    public void printAt(int col, int row, String text) throws IOException {
        setCursor(col, row);
        write(text);
    }
}
