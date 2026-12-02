package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

/**
 * PCF2116 — character LCD controller/driver (minimal driver).
 *
 * <p>Drives a 2 x 24 character LCD (PCF2116x, MUX 1:32, G = 0: the LCD voltage is set by the
 * external V0 input) out of the box. The chip has an HD44780-style instruction set but no
 * register map: every I2C transaction starts with a control byte (Co RS R/W 0 0 0 0 0). The
 * driver uses the plain {@link Connection} {@code write} call with Co = 0: {@code 0x00}
 * followed by an instruction byte, or {@code 0x40} followed by data bytes. It never reads the
 * busy flag; every instruction is followed by a fixed wait (40 us, 2 ms after Clear / Return
 * Home). The I2C address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the chip supports 100 kHz at
 * most.
 *
 * <p>The constructor waits for the internal power-up reset (2 ms), then sends Function set,
 * Display control (display on, cursor off), Clear display and Entry mode (increment, no shift).
 */
@CompileStatic
class PCF2116Minimal {

    static final int ADDR_SA0_LOW  = 0x3A
    static final int ADDR_SA0_HIGH = 0x3B

    /** Characters per line of the default 2 x 24 layout. */
    static final int COLUMNS = 24
    /** Lines of the default 2 x 24 layout. */
    static final int ROWS = 2

    /** 1 line x 24 characters, MUX 1:16 (PCF2116x). */
    static final int LAYOUT_1X24 = 0
    /** 2 lines x 12 characters, MUX 1:16 (PCF2114x). */
    static final int LAYOUT_2X12 = 1
    /** 2 lines x 24 characters, MUX 1:32 (default). */
    static final int LAYOUT_2X24 = 2
    /** 4 lines x 12 characters, MUX 1:32. */
    static final int LAYOUT_4X12 = 3

    protected static final int CTRL_INSTR = 0x00
    protected static final int CTRL_DATA  = 0x40

    protected static final int CMD_CLEAR    = 0x01
    protected static final int CMD_HOME     = 0x02
    protected static final int CMD_ENTRY    = 0x04
    protected static final int CMD_DISPLAY  = 0x08
    protected static final int CMD_SHIFT    = 0x10
    protected static final int CMD_FUNCTION = 0x20
    protected static final int CMD_CGRAM    = 0x40
    protected static final int CMD_DDRAM    = 0x80

    private static final int CHUNK = 96 // data bytes per transaction

    // layout -> N, M, columns
    private static final int[][] LAYOUTS = [[0, 0, 24] as int[], [0, 0, 12] as int[], [1, 0, 24] as int[], [1, 1, 12] as int[]] as int[][]
    // layout -> DDRAM line start addresses
    private static final int[][] STARTS = [[0x00] as int[], [0x00, 0x40] as int[], [0x00, 0x40] as int[],
                                           [0x00, 0x20, 0x40, 0x60] as int[]] as int[][]

    protected final Connection connection
    protected int n
    protected int m
    protected int g
    protected int columnCount
    protected int[] starts
    protected int displayByte = 0x0C
    protected int entryByte = 0x06

    /**
     * Construct the driver (2 x 24 layout) and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2116 address (100 kHz maximum)
     */
    PCF2116Minimal(Connection connection) {
        this(connection, LAYOUT_2X24, false)
    }

    /**
     * Construct the driver for a layout and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2116 address (100 kHz maximum)
     * @param layout     one of the {@code LAYOUT_*} constants
     * @param generator  Function set G bit (on-chip VLCD generation)
     */
    protected PCF2116Minimal(Connection connection, int layout, boolean generator) {
        this.connection = connection
        setLayout(layout, generator)
        initSequence()
    }

    /** Select the layout and the generator bit without touching the bus. */
    protected void setLayout(int layout, boolean generator) {
        if (layout < 0 || layout >= LAYOUTS.length) {
            throw new IllegalArgumentException('layout must be one of the LAYOUT_* constants')
        }
        n = LAYOUTS[layout][0]
        m = LAYOUTS[layout][1]
        columnCount = LAYOUTS[layout][2]
        starts = STARTS[layout]
        g = generator ? 1 : 0
    }

    /** @return the Function set instruction byte */
    protected int functionByte() {
        CMD_FUNCTION | (n << 3) | (m << 2) | (g << 1)
    }

    protected static void sleepUs(long us) {
        try {
            if (us >= 1000) {
                Thread.sleep((long) (us / 1000))
            } else {
                Thread.sleep(0L, (int) (us * 1000))
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt()
        }
    }

    /** Send one instruction byte (control byte 0x00) and wait {@code waitUs} microseconds. */
    protected void instr(int b, long waitUs = 40L) {
        connection.write([(byte) CTRL_INSTR, (byte) b] as byte[])
        sleepUs(waitUs)
    }

    /** Send data bytes (control byte 0x40), one transaction per 96 bytes. */
    protected void data(byte[] codes, int off, int len) {
        int o = off
        int left = len
        while (left > 0) {
            int count = Math.min(left, CHUNK)
            byte[] buf = new byte[1 + count]
            buf[0] = (byte) CTRL_DATA
            System.arraycopy(codes, o, buf, 1, count)
            connection.write(buf)
            sleepUs(40L)
            o += count
            left -= count
        }
    }

    /** Wait for the power-up reset, then Function set, Display control, Clear, Entry mode. */
    protected void initSequence() {
        sleepUs(2000L)
        instr(functionByte())
        instr(displayByte)
        instr(CMD_CLEAR, 2000L)
        instr(entryByte)
    }

    /** Clear the display (Clear display, 2 ms); the cursor goes to the top left. */
    void clear() {
        instr(CMD_CLEAR, 2000L)
    }

    /** Return the cursor (and a shifted display) to the home position (waits 2 ms). */
    void home() {
        instr(CMD_HOME, 2000L)
    }

    /**
     * Move the cursor to ({@code col}, {@code row}). Out-of-range positions are ignored.
     *
     * @param col column, 0 .. columns - 1
     * @param row row, 0 .. lines - 1
     */
    void setCursor(int col, int row) {
        if (col < 0 || row < 0 || col >= columnCount || row >= starts.length) return
        instr(CMD_DDRAM | (starts[row] + col))
    }

    /**
     * Write text at the cursor in one data transaction per 96 characters. ASCII 0x20 .. 0x7E is
     * written as is; any other character becomes {@code ?}. The cursor does not wrap to the
     * next line (the DDRAM lines are not consecutive).
     *
     * @param text text to write
     */
    void write(String text) {
        byte[] codes = new byte[text.length()]
        for (int i = 0; i < codes.length; i++) {
            int c = (int) text.charAt(i)
            codes[i] = (byte) (c >= 0x20 && c <= 0x7E ? c : (int) ('?' as char))
        }
        data(codes, 0, codes.length)
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     *
     * @param code character code 0..255
     */
    void writeChar(int code) {
        data([(byte) code] as byte[], 0, 1)
    }

    /**
     * Move the cursor to ({@code col}, {@code row}) and write {@code text}.
     *
     * @param col  column
     * @param row  row
     * @param text text to write
     */
    void printAt(int col, int row, String text) {
        setCursor(col, row)
        write(text)
    }
}
