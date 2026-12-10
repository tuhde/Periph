package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SSD1315 OLED controller-driver — full driver (I2C).
 *
 * <p>Extends {@link SSD1306Full} (inherited unchanged: drawing, display control, flip, start line, offset, multiplex,
 * clock, addressing mode, scroll area, scroll start / stop, raw commands) and overrides what differs on the SSD1315:
 * contrast range, pre-charge units, VCOMH mask, charge pump voltages and the two column-windowed scroll setups. New:
 * internal IREF, content scroll, fade / blink and zoom.
 */
public class SSD1315Full extends SSD1306Full {

    /** Charge pump 7.5 V. */
    public static final double PUMP_7V5 = 7.5;
    /** Charge pump 8.5 V (needs VBAT >= 3.6 V). */
    public static final double PUMP_8V5 = 8.5;
    /** Charge pump 9.0 V (needs VBAT >= 3.8 V). */
    public static final double PUMP_9V0 = 9.0;

    /** Fade mode: disabled (restores the RAM output). */
    public static final int FADE_OFF = 0;
    /** Fade mode: fade out to all pixels off. */
    public static final int FADE_FADE = 1;
    /** Fade mode: fade out, then in, repeating. */
    public static final int FADE_BLINK = 2;

    /** Keep the external IREF resistor (reset state). */
    public static final int IREF_EXTERNAL = SSD1315Minimal.IREF_EXTERNAL;
    /** Internal IREF of 19 uA. */
    public static final int IREF_19_UA = SSD1315Minimal.IREF_19_UA;
    /** Internal IREF of 30 uA. */
    public static final int IREF_30_UA = SSD1315Minimal.IREF_30_UA;

    private boolean comAlternative;

    /**
     * Construct the driver and run the initialisation sequence (about 120 ms).
     *
     * @param connection   connection at 0x3C or 0x3D
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 16..64
     * @param externalVcc  true when the board supplies VCC (the charge pump stays off)
     * @param internalIref {@link #IREF_EXTERNAL}, {@link #IREF_19_UA} or {@link #IREF_30_UA}
     * @throws IllegalArgumentException if an argument is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1315Full(Connection connection, int width, int height, boolean externalVcc, int internalIref)
            throws IOException {
        this(new MonoOledI2cBus(connection), width, height, externalVcc, internalIref);
    }

    /** Construct with the defaults 128 x 64, the internal charge pump and the external IREF. */
    public SSD1315Full(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, false, IREF_EXTERNAL);
    }

    /** Construct on an explicit transport (used by {@link SSD1315SpiFull}). */
    protected SSD1315Full(MonoOledBus bus, int width, int height, boolean externalVcc, int internalIref)
            throws IOException {
        super(bus, width, height, externalVcc, SSD1315Minimal.profile(internalIref));
        comAlternative = height > 32;
    }

    /**
     * Set the segment output current; {@code 0x00} is invalid on this chip and is raised to 1.
     *
     * @param value contrast, 1..255 (reset 0x7F)
     * @throws IOException if a transfer fails
     */
    @Override
    public void setContrast(int value) throws IOException {
        command(CMD_CONTRAST, Math.min(255, Math.max(1, value)));
    }

    /**
     * Set the pre-charge phase periods in DCLK (the chip counts units of 2 DCLK; odd values round up).
     *
     * @param phase1 DCLKs, 2..30
     * @param phase2 DCLKs, 2..30 (reset 4 + 4)
     * @throws IOException if a transfer fails
     */
    @Override
    public void setPrecharge(int phase1, int phase2) throws IOException {
        command(CMD_PRECHARGE, (precharge(phase2) << 4) | precharge(phase1));
    }

    private static int precharge(int dclk) {
        return Math.min(15, Math.max(1, (dclk + 1) / 2));
    }

    /**
     * Set the VCOMH deselect level (only bits 5:4 are used).
     *
     * @param value 0x00 (about 0.65 x VCC) .. 0x30; reset 0x20
     * @throws IOException if a transfer fails
     */
    @Override
    public void setVcomh(int value) throws IOException {
        command(CMD_VCOMH, value & 0x30);
    }

    /** Enable the internal charge pump at 7.5 V, or disable it (takes effect with the display on). */
    @Override
    public void setChargePump(boolean enabled) throws IOException {
        setChargePump(enabled, PUMP_7V5);
    }

    /**
     * Enable or disable the internal charge pump (takes effect with the display on; send before
     * {@code setDisplay(true)}). 8.5 V needs VBAT >= 3.6 V, 9.0 V needs VBAT >= 3.8 V.
     *
     * @param enabled true for the internal pump, false to disable it (external VCC)
     * @param voltage {@link #PUMP_7V5}, {@link #PUMP_8V5} or {@link #PUMP_9V0}
     * @throws IllegalArgumentException if voltage is not one of the three values
     * @throws IOException              if a transfer fails
     */
    public void setChargePump(boolean enabled, double voltage) throws IOException {
        int code;
        if (voltage == PUMP_7V5) code = 0x14;
        else if (voltage == PUMP_8V5) code = 0x94;
        else if (voltage == PUMP_9V0) code = 0x95;
        else throw new IllegalArgumentException("voltage must be 7.5, 8.5 or 9.0");
        command(CMD_CHARGE_PUMP, enabled ? code : 0x10);
    }

    /**
     * Select the COM pin hardware configuration (zoom needs the alternative one; the choice is remembered).
     *
     * @param alternative true for alternative (reset), false for sequential
     * @param remap       true to enable the COM left / right remap
     * @throws IOException if a transfer fails
     */
    @Override
    public void setComConfig(boolean alternative, boolean remap) throws IOException {
        comAlternative = alternative;
        super.setComConfig(alternative, remap);
    }

    /** Horizontal scroll over all columns (see the full overload). */
    @Override
    public void setScrollHorizontal(boolean right, int startPage, int endPage, int interval) throws IOException {
        setScrollHorizontal(right, startPage, endPage, interval, 0, 127);
    }

    /**
     * Set up a continuous horizontal scroll, one column per step (start it with {@link #scrollStart()}). Do not call
     * while scrolling is active.
     *
     * @param right     true to scroll right
     * @param startPage 0..7
     * @param endPage   startPage..7
     * @param interval  table index 0..7 = 6, 32, 64, 128, 3, 4, 5, 2 frames per step
     * @param startCol  first scrolled column, 0..127
     * @param endCol    last scrolled column, startCol..127
     * @throws IOException if a transfer fails
     */
    public void setScrollHorizontal(boolean right, int startPage, int endPage, int interval, int startCol,
                                    int endCol) throws IOException {
        command(right ? 0x26 : 0x27, 0x00, startPage & 7, interval & 7, endPage & 7, startCol & 0x7F, endCol & 0x7F);
    }

    /** Vertical + horizontal scroll over all columns, one column per step (see the full overload). */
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
     * @param interval  table index 0..7 (see {@code setScrollHorizontal})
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
     * Select the internal or the external IREF (send with the display off).
     *
     * @param enabled   true for the internal IREF, false for the external IREF resistor
     * @param microamps internal IREF value 19 (ISEG max 150 uA) or 30 (240 uA)
     * @throws IOException if a transfer fails
     */
    public void setInternalIref(boolean enabled, int microamps) throws IOException {
        command(0xAD, (enabled ? 0x10 : 0x00) | (microamps == 30 ? 0x20 : 0x00));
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
        command(right ? 0x2C : 0x2D, 0x00, startPage & 7, 0x01, endPage & 7, startCol & 0x7F, endCol & 0x7F);
        sleepMs(20);
    }

    /**
     * Select fade out / blinking of the whole display.
     *
     * @param mode     {@link #FADE_OFF} (restores the RAM output), {@link #FADE_FADE} or {@link #FADE_BLINK}
     * @param interval 0..15, one fade step takes 8 * (interval + 1) frames
     * @throws IllegalArgumentException if mode is unknown
     * @throws IOException              if a transfer fails
     */
    public void setFade(int mode, int interval) throws IOException {
        if (mode < FADE_OFF || mode > FADE_BLINK) throw new IllegalArgumentException("mode must be FADE_OFF, FADE_FADE or FADE_BLINK");
        command(0x23, new int[] {0x00, 0x20, 0x30}[mode] | (interval & 0x0F));
    }

    /**
     * Zoom in: rows 0..31 are shown on two display rows each (fills the 64-row panel).
     *
     * @param on true to zoom in, false for the normal display
     * @throws IllegalStateException if the sequential COM configuration is active (zoom needs the alternative one)
     * @throws IOException           if a transfer fails
     */
    public void setZoom(boolean on) throws IOException {
        if (on && !comAlternative) {
            throw new IllegalStateException("zoom needs the alternative COM configuration; call setComConfig(true, ...)");
        }
        command(0xD6, on ? 1 : 0);
    }
}
