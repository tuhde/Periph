package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * ILI9341 colour TFT controller — full driver.
 *
 * <p>Adds the generic operations of {@link MipiTftFullOps} and the ILI9341
 * brightness, frame rate, inversion control, voltage and gamma settings.
 * Arguments out of range throw {@link IllegalArgumentException}.
 */
public class Ili9341Full extends Ili9341Minimal implements MipiTftFullOps {

    private static final int CMD_WRDISBV = 0x51;
    private static final int CMD_WRCTRLD = 0x53;
    private static final int CMD_WRCABC = 0x55;
    private static final int CMD_FRMCTR1 = 0xB1;
    private static final int CMD_INVTR = 0xB4;
    private static final int CMD_PWCTR1 = 0xC0;
    private static final int CMD_PWCTR2 = 0xC1;
    private static final int CMD_VMCTR1 = 0xC5;
    private static final int CMD_VMCTR2 = 0xC7;
    private static final int CMD_PGAMCTRL = 0xE0;
    private static final int CMD_NGAMCTRL = 0xE1;

    /**
     * Construct the driver for a common module.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Ili9341Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see
     * {@link Ili9341Minimal#Ili9341Minimal(DisplayConn, int, boolean, boolean, boolean)}.
     *
     * @param connection display connection (no BUSY pin)
     * @param rotation   0..3
     * @param mirrorX    flip the column direction
     * @param invert     display inversion
     * @param bgr        BGR colour filter
     * @throws IOException if the bus fails
     */
    public Ili9341Full(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
                       boolean bgr) throws IOException {
        super(connection, rotation, mirrorX, invert, bgr);
    }

    @Override
    public MipiTftMinimal tft() {
        return this;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    /**
     * Display brightness on the LEDPWM pin, with brightness control enabled.
     * Only visible if the module drives its backlight from LEDPWM.
     *
     * @param value 0..255
     * @throws IOException if the bus fails
     */
    public void setBrightness(int value) throws IOException {
        check(value >= 0 && value <= 255, "brightness must be 0..255");
        command(CMD_WRDISBV, value);
        command(CMD_WRCTRLD, 0x24);
    }

    /**
     * Content-adaptive brightness.
     *
     * @param mode 0 off, 1 user interface, 2 still picture, 3 moving image
     * @throws IOException if the bus fails
     */
    public void setContentAdaptive(int mode) throws IOException {
        check(mode >= 0 && mode <= 3, "mode must be 0..3");
        command(CMD_WRCABC, mode);
    }

    /**
     * Frame rate in normal mode: 615 kHz / (rtna * 2^diva * 324).
     *
     * @param rtna clocks per line, 16..31
     * @param diva clock divider exponent, 0..3
     * @throws IOException if the bus fails
     */
    public void setFrameRate(int rtna, int diva) throws IOException {
        check(rtna >= 16 && rtna <= 31 && diva >= 0 && diva <= 3, "frame rate values out of range");
        command(CMD_FRMCTR1, diva, rtna);
    }

    /**
     * Line/column or frame inversion of the panel drive per mode (INVTR). This is
     * the drive scheme, not the picture inversion of {@code setInversion}.
     *
     * @param normal  NLA, normal mode
     * @param idle    NLB, idle mode
     * @param partial NLC, partial mode
     * @throws IOException if the bus fails
     */
    public void setInversionControl(boolean normal, boolean idle, boolean partial) throws IOException {
        command(CMD_INVTR, (normal ? 0x04 : 0) | (idle ? 0x02 : 0) | (partial ? 0x01 : 0));
    }

    /**
     * Grayscale voltage and step-up factors (PWCTR1, PWCTR2).
     *
     * @param vrh 3..63, GVDD = 3.00 V + 0.05 V * (vrh - 3)
     * @param bt  0..3
     * @throws IOException if the bus fails
     */
    public void setPowerControl(int vrh, int bt) throws IOException {
        check(vrh >= 3 && vrh <= 63 && bt >= 0 && bt <= 3, "power control values out of range");
        command(CMD_PWCTR1, vrh);
        command(CMD_PWCTR2, 0x10 | bt);
    }

    /**
     * VCOM levels (VMCTR1).
     *
     * @param vmh 0..127, VCOMH = 2.700 V + 0.025 V * vmh
     * @param vml 0..100, VCOML = -2.500 V + 0.025 V * vml
     * @throws IOException if the bus fails
     */
    public void setVcom(int vmh, int vml) throws IOException {
        check(vmh >= 0 && vmh <= 127 && vml >= 0 && vml <= 100, "VCOM values out of range");
        command(CMD_VMCTR1, vmh, vml);
    }

    /**
     * Shift VCOMH and VCOML by a number of 25 mV steps (VMCTR2).
     *
     * @param offset -63..63
     * @throws IOException if the bus fails
     */
    public void setVcomOffset(int offset) throws IOException {
        check(offset >= -63 && offset <= 63, "VCOM offset must be -63..63");
        command(CMD_VMCTR2, 0x80 | (offset + 64));
    }

    /**
     * Load the positive and negative gamma curves.
     *
     * @param positive 15 bytes
     * @param negative 15 bytes
     * @throws IOException if the bus fails
     */
    public void setGammaTable(byte[] positive, byte[] negative) throws IOException {
        check(positive.length == 15 && negative.length == 15, "gamma tables have 15 bytes");
        connection.sendCommand(CMD_PGAMCTRL, positive.clone());
        connection.sendCommand(CMD_NGAMCTRL, negative.clone());
    }
}
