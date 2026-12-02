package it.uhde.periph.chips.display

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Connection

/**
 * PCF2116 — character LCD controller/driver (full driver).
 *
 * <p>Extends {@link PCF2116Minimal} with the four layouts of the PCF2116x / PCF2114x family,
 * the voltage generator bit, display control (on/off, cursor, blink, entry mode, shifts), 16
 * user characters (CGRAM), raw character writes, the initialisation-by-instruction sequence and
 * the optional busy-flag read-back.
 */
@CompileStatic
class PCF2116Full extends PCF2116Minimal {

    /** Busy flag and address counter returned by {@link #readBusy()}. */
    static class BusyStatus {
        final boolean busy
        final int address

        BusyStatus(boolean busy, int address) {
            this.busy = busy
            this.address = address
        }
    }

    private final byte[] cgram = new byte[128] // shadow of the 16 user characters

    /**
     * Construct the driver (2 x 24 layout) and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2116 address (100 kHz maximum)
     */
    PCF2116Full(Connection connection) {
        super(connection)
    }

    /**
     * Construct the driver for a layout and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2116 address (100 kHz maximum)
     * @param layout     {@link #LAYOUT_1X24}, {@link #LAYOUT_2X12}, {@link #LAYOUT_2X24} or {@link #LAYOUT_4X12}
     * @param generator  Function set G bit (VLCD = V0 - 0.8 VDD)
     */
    PCF2116Full(Connection connection, int layout, boolean generator) {
        super(connection, layout, generator)
    }

    /**
     * Select the display layout and the voltage generator (Function set).
     *
     * @param layout    {@link #LAYOUT_1X24}, {@link #LAYOUT_2X12}, {@link #LAYOUT_2X24} or {@link #LAYOUT_4X12}
     * @param generator {@code true} = G bit set (VLCD = V0 - 0.8 VDD), {@code false} = VLCD = V0
     * @throws IllegalArgumentException if the layout is invalid (nothing is sent)
     */
    void configure(int layout, boolean generator = false) {
        setLayout(layout, generator)
        instr(functionByte())
    }

    /** @return the number of display lines of the current layout */
    int lines() {
        starts.length
    }

    /** @return the number of characters per line of the current layout */
    int columns() {
        columnCount
    }

    /**
     * Initialise by instruction (datasheet Table 9) for a supply that misses the reset: three
     * function sets with the required waits, then the configured function set, display control,
     * clear and entry mode.
     */
    void resetByInstruction() {
        sleepUs(2000L)
        instr(0x30, 2000L)
        instr(0x30)
        instr(0x30)
        initSequence()
    }

    private void setDisplayBit(int mask, boolean on) {
        displayByte = on ? (displayByte | mask) : (displayByte & ~mask)
        displayByte = (displayByte & 0x07) | CMD_DISPLAY
        instr(displayByte)
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     *
     * @param on {@code true} = display on
     */
    void display(boolean on) {
        setDisplayBit(0x04, on)
    }

    /**
     * Show or hide the cursor (underline) and its blinking.
     *
     * @param on    cursor on
     * @param blink blink on
     */
    void cursor(boolean on, boolean blink = false) {
        setDisplayBit(0x02, on)
        setDisplayBit(0x01, blink)
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     *
     * @param increment {@code true} = address + 1 after a write, {@code false} = address - 1
     * @param shift     {@code true} = shift the display on every write
     */
    void setEntryMode(boolean increment, boolean shift = false) {
        entryByte = CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0)
        instr(entryByte)
    }

    /**
     * Shift the whole display one position (the cursor follows).
     *
     * @param right {@code true} = right, {@code false} = left
     */
    void shiftDisplay(boolean right) {
        instr(CMD_SHIFT | 0x08 | (right ? 0x04 : 0))
    }

    /**
     * Shift the cursor one position.
     *
     * @param right {@code true} = right, {@code false} = left
     */
    void shiftCursor(boolean right) {
        instr(CMD_SHIFT | (right ? 0x04 : 0))
    }

    /**
     * Define a user character (CGRAM) and set the address counter back to DDRAM address 0.
     * Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by writing
     * the shadowed pattern of the characters below them first (the CGRAM address auto-increments
     * past 0x3F).
     *
     * @param index character code 0..15
     * @param rows  8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed
     *              with the cursor
     * @throws IllegalArgumentException if the index or the number of rows is invalid
     */
    void createChar(int index, int[] rows) {
        if (index < 0 || index > 15) throw new IllegalArgumentException('index must be 0..15')
        if (rows.length != 8) throw new IllegalArgumentException('rows must have 8 entries')
        int base = index * 8
        for (int i = 0; i < 8; i++) cgram[base + i] = (byte) (rows[i] & 0x1F)
        if (index < 8) {
            instr(CMD_CGRAM | base)
            data(cgram, base, 8)
        } else {
            instr(CMD_CGRAM)
            data(cgram, 0, base + 8)
        }
        instr(CMD_DDRAM)
    }

    /**
     * Write raw character codes at the cursor (one data transaction per 96 codes).
     *
     * @param codes character codes (0..255)
     */
    void writeChars(byte[] codes) {
        data(codes, 0, codes.length)
    }

    /**
     * Read the busy flag and the address counter (needs a connection that can read): sends the
     * control byte with R/W = 1, then reads one byte.
     *
     * @return the busy flag and the 7-bit address counter
     */
    BusyStatus readBusy() {
        connection.write([(byte) 0x20] as byte[])
        int v = connection.read(1)[0] & 0xFF
        new BusyStatus((v & 0x80) != 0, v & 0x7F)
    }
}
