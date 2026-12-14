package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * ST7796S colour TFT controller — full driver.
 *
 * <p>Adds the generic operations of {@link MipiTftFullOps} and the ST7796S
 * brightness, frame rate, inversion, voltage and gamma settings.
 * setGammaCurve is not supported.
 * Arguments out of range throw {@link IllegalArgumentException}.
 */
public class St7796sFull extends St7796sMinimal implements MipiTftFullOps {

    private static final int CMD_WRDISBV = 0x51;
    private static final int CMD_WRCTRLD = 0x53;
    private static final int CMD_WRCABC = 0x55;
    private static final int CMD_FRMCTR1 = 0xB1;
    private static final int CMD_DIC = 0xB4;
    private static final int CMD_PWR1 = 0xC0;
    private static final int CMD_PWR2 = 0xC1;
    private static final int CMD_VCMPCTL = 0xC5;
    private static final int CMD_VCMOFFSET = 0xC6;
    private static final int CMD_PGC = 0xE0;
    private static final int CMD_NGC = 0xE1;

    /**
     * Construct the driver for a common module.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public St7796sFull(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see
     * {@link St7796sMinimal#St7796sMinimal(DisplayConn, int, boolean, boolean, boolean)}.
     *
     * @param connection display connection (no BUSY pin)
     * @param rotation   0..3
     * @param mirrorX    flip the column direction
     * @param invert     display inversion
     * @param bgr        BGR colour filter
     * @throws IOException if the bus fails
     */
    public St7796sFull(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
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

    private void sendProtected(int cmd, int... params) throws IOException {
        unlockCommandSet();
        command(cmd, params);
        lockCommandSet();
    }

    /**
     * Not supported: the ST7796S has no predefined gamma curves.
     *
     * @param curve ignored
     * @throws IllegalArgumentException always
     */
    @Override
    public void setGammaCurve(int curve) throws IOException {
        throw new IllegalArgumentException("the ST7796S has no gamma curves; use setGammaTable");
    }

    /**
     * Display brightness on the PWM output, with brightness control enabled.
     * Only visible if the module drives its backlight from the chip's PWM output.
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
     * Set the default frame rate of 60 Hz.
     *
     * @throws IOException if the bus fails
     */
    public void setFrameRate() throws IOException {
        setFrameRate(10, 16, 0);
    }

    /**
     * Frame rate in normal mode:
     * 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2^diva.
     *
     * @param frs  frame rate step, 0..15
     * @param rtna extra clocks per line, 0..31
     * @param diva clock divider exponent, 0..3
     * @throws IOException if the bus fails
     */
    public void setFrameRate(int frs, int rtna, int diva) throws IOException {
        check(frs >= 0 && frs <= 15 && rtna >= 0 && rtna <= 31 && diva >= 0 && diva <= 3,
                "frame rate values out of range");
        sendProtected(CMD_FRMCTR1, (frs << 4) | diva, rtna);
    }

    /**
     * Panel drive inversion scheme. This is not the picture inversion of
     * {@code setInversion}.
     *
     * @param dots 0 column inversion, 1 or 2 dot inversion
     * @throws IOException if the bus fails
     */
    public void setDotInversion(int dots) throws IOException {
        check(dots >= 0 && dots <= 2, "dots must be 0..2");
        sendProtected(CMD_DIC, dots);
    }

    /**
     * Grayscale reference voltage: VAP = 3.55 V + 0.05 V * vrh + VCOM.
     *
     * @param vrh 0..39
     * @throws IOException if the bus fails
     */
    public void setPowerControl(int vrh) throws IOException {
        check(vrh >= 0 && vrh <= 39, "vrh must be 0..39");
        sendProtected(CMD_PWR2, vrh);
    }

    /**
     * Gate driver voltages.
     *
     * @param vghs 0..7, VGH step
     * @param vgls 0..7, VGL step
     * @throws IOException if the bus fails
     */
    public void setGateVoltages(int vghs, int vgls) throws IOException {
        check(vghs >= 0 && vghs <= 7 && vgls >= 0 && vgls <= 7, "gate voltage steps must be 0..7");
        sendProtected(CMD_PWR1, 0x80, (vghs << 4) | vgls);
    }

    /**
     * VCOM level: 0.300 V + 0.025 V * vcmp.
     *
     * @param vcmp 0..63
     * @throws IOException if the bus fails
     */
    public void setVcom(int vcmp) throws IOException {
        check(vcmp >= 0 && vcmp <= 63, "vcmp must be 0..63");
        sendProtected(CMD_VCMPCTL, vcmp);
    }

    /**
     * Shift VCOM by a number of 25 mV steps, replacing the stored NV value.
     *
     * @param offset -32..31
     * @throws IOException if the bus fails
     */
    public void setVcomOffset(int offset) throws IOException {
        check(offset >= -32 && offset <= 31, "VCOM offset must be -32..31");
        sendProtected(CMD_VCMOFFSET, 0x80 | (offset & 0x3F));
    }

    /**
     * Load the positive and negative gamma curves.
     *
     * @param positive 14 bytes
     * @param negative 14 bytes
     * @throws IOException if the bus fails
     */
    public void setGammaTable(byte[] positive, byte[] negative) throws IOException {
        check(positive.length == 14 && negative.length == 14, "gamma tables have 14 bytes");
        unlockCommandSet();
        connection.sendCommand(CMD_PGC, positive.clone());
        connection.sendCommand(CMD_NGC, negative.clone());
        lockCommandSet();
    }
}
