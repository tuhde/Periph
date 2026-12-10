package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SSD1309 OLED controller-driver — full driver (I2C).
 *
 * <p>Extends {@link SSD1306Full} (inherited unchanged: drawing, contrast, display control, flip, start line, offset,
 * multiplex, clock, pre-charge, COM configuration, addressing mode, scroll area, scroll start / stop, raw commands)
 * and overrides what differs on the SSD1309: VCOMH mask, no charge pump and the two column-windowed scroll setups
 * with their own interval table. New: content scroll, GPIO and command lock.
 */
public class SSD1309Full extends SSD1306Full {

    /**
     * Construct the driver and run the initialisation sequence (about 100 ms).
     *
     * @param connection  connection at 0x3C or 0x3D
     * @param width       visible columns, 1..128
     * @param height      rows, a multiple of 8, 16..64
     * @param externalVcc must be true (the chip has no charge pump)
     * @throws IllegalArgumentException if an argument is out of range or externalVcc is false
     * @throws IOException              if a transfer fails
     */
    public SSD1309Full(Connection connection, int width, int height, boolean externalVcc) throws IOException {
        this(new MonoOledI2cBus(connection), width, height, externalVcc);
    }

    /** Construct with the defaults 128 x 64 and external VCC. */
    public SSD1309Full(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, true);
    }

    /** Construct on an explicit transport (used by {@link SSD1309SpiFull}). */
    protected SSD1309Full(MonoOledBus bus, int width, int height, boolean externalVcc) throws IOException {
        super(bus, width, height, SSD1309Minimal.require(externalVcc), SSD1309Minimal.PROFILE_1309);
    }

    /**
     * Set the VCOMH deselect level (only bits 5:2 are used).
     *
     * @param value 0x00 .. 0x3C; reset 0x34
     * @throws IOException if a transfer fails
     */
    @Override
    public void setVcomh(int value) throws IOException {
        command(CMD_VCOMH, value & 0x3C);
    }

    /**
     * Does nothing for {@code false} (the chip has no charge pump); {@code 0x8D} is never sent.
     *
     * @param enabled must be false
     * @throws UnsupportedOperationException if enabled is true
     */
    @Override
    public void setChargePump(boolean enabled) throws IOException {
        if (enabled) throw new UnsupportedOperationException("the SSD1309 has no charge pump");
    }

    /** Horizontal scroll over all columns (see the full overload). */
    @Override
    public void setScrollHorizontal(boolean right, int startPage, int endPage, int interval) throws IOException {
        setScrollHorizontal(right, startPage, endPage, interval, 0, 127);
    }

    /**
     * Set up a continuous horizontal scroll, one column per step (start it with {@link #scrollStart()}).
     *
     * @param right     true to scroll right
     * @param startPage 0..7
     * @param endPage   startPage..7
     * @param interval  table index 0..7 = 5, 64, 128, 256, 2, 3, 4, 1 frames per step
     * @param startCol  first scrolled column, 0..127
     * @param endCol    last scrolled column, startCol..127
     * @throws IOException if a transfer fails
     */
    public void setScrollHorizontal(boolean right, int startPage, int endPage, int interval, int startCol,
                                    int endCol) throws IOException {
        command(right ? 0x26 : 0x27, 0x00, startPage & 7, interval & 7, endPage & 7, 0x00, startCol & 0x7F,
                endCol & 0x7F);
    }

    /** Vertical + horizontal scroll over all columns (see the full overload). */
    @Override
    public void setScrollVertical(boolean right, int startPage, int endPage, int interval, int rows)
            throws IOException {
        setScrollVertical(right, startPage, endPage, interval, rows, 1, 0, 127);
    }

    /**
     * Set up a continuous vertical + horizontal scroll (start it with {@link #scrollStart()}).
     *
     * @param right     true to scroll right
     * @param startPage 0..7
     * @param endPage   startPage..7
     * @param interval  table index 0..7
     * @param rows      vertical rows per step, 0..63 (0 = pure horizontal)
     * @param columns   1 to also scroll one column per step, 0 for none
     * @param startCol  first scrolled column, 0..127
     * @param endCol    last scrolled column, startCol..127
     * @throws IOException if a transfer fails
     */
    public void setScrollVertical(boolean right, int startPage, int endPage, int interval, int rows, int columns,
                                  int startCol, int endCol) throws IOException {
        command(right ? 0x29 : 0x2A, columns != 0 ? 1 : 0, startPage & 7, interval & 7, endPage & 7, rows & 0x3F,
                startCol & 0x7F, endCol & 0x7F);
    }

    /**
     * Scroll the RAM content of a window by exactly one column; the host then writes the new column at the window
     * edge. Waits 20 ms (two frame periods) so consecutive calls are safe.
     *
     * @param right     true to scroll right
     * @param startPage first page of the window, 0..7
     * @param endPage   last page of the window, startPage..7
     * @param startCol  first column of the window, 0..127
     * @param endCol    last column of the window, &gt; startCol
     * @throws IOException if a transfer fails
     */
    public void scrollContent(boolean right, int startPage, int endPage, int startCol, int endCol)
            throws IOException {
        command(right ? 0x2C : 0x2D, 0x00, startPage & 7, 0x01, endPage & 7, 0x00, startCol & 0x7F, endCol & 0x7F);
        sleepMs(20);
    }

    /**
     * Configure the GPIO pin.
     *
     * @param mode 0 HiZ / input off, 1 HiZ / input on, 2 output low (reset), 3 output high
     * @throws IOException if a transfer fails
     */
    public void setGpio(int mode) throws IOException {
        command(0xDC, mode & 3);
    }

    /**
     * Lock or unlock the command interface; while locked the chip ignores everything but the unlock.
     *
     * @param lock true sends {@code 0xFD 0x16}, false sends {@code 0xFD 0x12}
     * @throws IOException if a transfer fails
     */
    public void setCommandLock(boolean lock) throws IOException {
        command(0xFD, lock ? 0x16 : 0x12);
    }
}
