package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.DisplayConn;

import java.io.IOException;

/**
 * SSD1312 OLED controller-driver — full driver (I2C).
 *
 * <p>Extends {@link SSD1306Full} (inherited unchanged: drawing, display control, flip, start line, offset,
 * multiplex, clock, raw commands) and overrides what differs on the SSD1312: contrast range, pre-charge units, VCOMH
 * mask, charge pump voltages, the SEG pin configuration ({@code setComConfig}) and the addressing modes. The scroll
 * methods throw {@link UnsupportedOperationException} (the commands are not documented for this chip). New:
 * internal IREF and command lock.
 */
public class SSD1312Full extends SSD1306Full {

    /** Page addressing (reset default, used by {@code show()}). */
    public static final int ADDR_PAGE_MODE = ADDR_PAGE;
    /** COM-Page H-mode ({@code 0x20 0x01}), the SSD1306's vertical addressing. */
    public static final int ADDR_COM_PAGE = ADDR_VERTICAL;
    /** SEG-Page H-mode ({@code 0x20 0x09}): raw data only, {@code show()} is refused. */
    public static final int ADDR_SEG_PAGE = 3;

    private boolean segPage;

    /**
     * Construct the driver and run the initialisation sequence (about 120 ms).
     *
     * @param connection   connection at 0x3C or 0x3D
     * @param width        visible columns, 1..128
     * @param height       rows, a multiple of 8, 16..64
     * @param externalVcc  true when the board supplies VCC (the charge pump stays off)
     * @param internalIref true to select the internal IREF
     * @throws IllegalArgumentException if width or height is out of range
     * @throws IOException              if a transfer fails
     */
    public SSD1312Full(Connection connection, int width, int height, boolean externalVcc, boolean internalIref)
            throws IOException {
        this(new MonoOledI2cBus(connection), width, height, externalVcc, internalIref);
    }

    /** Construct with the defaults 128 x 64, the internal charge pump and the external IREF. */
    public SSD1312Full(Connection connection) throws IOException {
        this(connection, 128, HEIGHT, false, false);
    }

    /** Construct on an explicit transport (used by {@link SSD1312SpiFull}). */
    protected SSD1312Full(MonoOledBus bus, int width, int height, boolean externalVcc, boolean internalIref)
            throws IOException {
        super(bus, width, height, externalVcc, SSD1312Minimal.profile(internalIref));
    }

    @Override
    protected void checkRamAccess() {
        if (segPage) throw new UnsupportedOperationException("show() is not available in SEG-Page mode");
        super.checkRamAccess();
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
     * Set the pre-charge phase periods in DCLK (units of 2 DCLK; odd values round up).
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
     * @param value 0x00 .. 0x30; reset 0x20
     * @throws IOException if a transfer fails
     */
    @Override
    public void setVcomh(int value) throws IOException {
        command(CMD_VCOMH, value & 0x30);
    }

    /** Enable the internal charge pump at 7.5 V, or disable it (takes effect with the display on). */
    @Override
    public void setChargePump(boolean enabled) throws IOException {
        setChargePump(enabled, 7.5);
    }

    /**
     * Enable or disable the internal charge pump (send before {@code setDisplay(true)}).
     *
     * @param enabled true for the internal pump, false to disable it
     * @param voltage 7.5, 8.0, 9.0 or 10.0 V
     * @throws IllegalArgumentException if voltage is not one of the four values
     * @throws IOException              if a transfer fails
     */
    public void setChargePump(boolean enabled, double voltage) throws IOException {
        int code;
        if (voltage == 7.5) code = 0x12;
        else if (voltage == 8.0) code = 0x52;
        else if (voltage == 9.0) code = 0x72;
        else if (voltage == 10.0) code = 0x92;
        else throw new IllegalArgumentException("voltage must be 7.5, 8.0, 9.0 or 10.0");
        command(CMD_CHARGE_PUMP, enabled ? code : 0x10);
    }

    /**
     * Select the SEG pin configuration ({@code 0xDA}; the name is kept for API compatibility).
     *
     * @param alternative true for odd / even (reset), false for sequential
     * @param remap       true to swap SEG left / right
     * @throws IOException if a transfer fails
     */
    @Override
    public void setComConfig(boolean alternative, boolean remap) throws IOException {
        command(CMD_COM, (alternative ? 0x10 : 0x00) | (remap ? 0x20 : 0x00));
    }

    /**
     * Select the RAM addressing mode.
     *
     * @param newMode {@link #ADDR_PAGE_MODE} (reset), {@link #ADDR_COM_PAGE} or {@link #ADDR_SEG_PAGE} (raw data
     *                only; {@code show()} is then refused)
     * @throws IllegalArgumentException if the mode is unknown (horizontal addressing does not exist)
     * @throws IOException              if a transfer fails
     */
    @Override
    public void setAddressingMode(int newMode) throws IOException {
        int code;
        if (newMode == ADDR_PAGE_MODE) code = 0x02;
        else if (newMode == ADDR_COM_PAGE) code = 0x01;
        else if (newMode == ADDR_SEG_PAGE) code = 0x09;
        else throw new IllegalArgumentException("mode must be ADDR_PAGE_MODE, ADDR_COM_PAGE or ADDR_SEG_PAGE");
        command(CMD_ADDR_MODE, code);
        segPage = newMode == ADDR_SEG_PAGE;
        mode = segPage ? ADDR_VERTICAL : newMode;
    }

    /** Not supported. @throws UnsupportedOperationException always */
    @Override
    public void setScrollHorizontal(boolean right, int startPage, int endPage, int interval) throws IOException {
        throw new UnsupportedOperationException("scrolling is not documented for the SSD1312");
    }

    /** Not supported. @throws UnsupportedOperationException always */
    @Override
    public void setScrollVertical(boolean right, int startPage, int endPage, int interval, int rows)
            throws IOException {
        throw new UnsupportedOperationException("scrolling is not documented for the SSD1312");
    }

    /** Not supported. @throws UnsupportedOperationException always */
    @Override
    public void setScrollArea(int topFixed, int scrollRows) throws IOException {
        throw new UnsupportedOperationException("scrolling is not documented for the SSD1312");
    }

    /** Not supported. @throws UnsupportedOperationException always */
    @Override
    public void scrollStart() throws IOException {
        throw new UnsupportedOperationException("scrolling is not documented for the SSD1312");
    }

    /** Not supported. @throws UnsupportedOperationException always */
    @Override
    public void scrollStop() throws IOException {
        throw new UnsupportedOperationException("scrolling is not documented for the SSD1312");
    }

    /**
     * Select the internal or the external IREF (send with the display off).
     *
     * @param enabled true for {@code 0xAD 0x50}, false for {@code 0xAD 0x40}
     * @throws IOException if a transfer fails
     */
    public void setInternalIref(boolean enabled) throws IOException {
        command(0xAD, enabled ? 0x50 : 0x40);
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
