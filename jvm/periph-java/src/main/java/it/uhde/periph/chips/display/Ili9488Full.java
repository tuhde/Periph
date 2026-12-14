package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * ILI9488 colour TFT controller — full driver.
 *
 * <p>Adds the generic operations of {@link MipiTftFullOps} and the ILI9488
 * brightness, frame rate, inversion, voltage and gamma settings.
 * setGammaCurve is not supported.
 * Arguments out of range throw {@link IllegalArgumentException}.
 */
public class Ili9488Full extends Ili9488Minimal implements MipiTftFullOps {

    private static final int CMD_WRDISBV = 0x51;
    private static final int CMD_WRCTRLD = 0x53;
    private static final int CMD_WRCABC = 0x55;
    private static final int CMD_FRMCTR1 = 0xB1;
    private static final int CMD_INVTR = 0xB4;
    private static final int CMD_PWCTRL1 = 0xC0;
    private static final int CMD_PWCTRL2 = 0xC1;
    private static final int CMD_VMCTRL = 0xC5;
    private static final int CMD_PGAMCTRL = 0xE0;
    private static final int CMD_NGAMCTRL = 0xE1;

    /**
     * Construct the driver for a common module.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Ili9488Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see
     * {@link Ili9488Minimal#Ili9488Minimal(DisplayConn, int, boolean, boolean, boolean)}.
     *
     * @param connection display connection (no BUSY pin)
     * @param rotation   0..3
     * @param mirrorX    flip the column direction
     * @param invert     display inversion
     * @param bgr        BGR colour filter
     * @throws IOException if the bus fails
     */
    public Ili9488Full(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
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
     * Not supported: the ILI9488 has no predefined gamma curves.
     *
     * @param curve ignored
     * @throws IllegalArgumentException always
     */
    @Override
    public void setGammaCurve(int curve) throws IOException {
        throw new IllegalArgumentException("the ILI9488 has no gamma curves; use setGammaTable");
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
     * Set the frame rate of the initialisation, 60.76 Hz.
     *
     * @throws IOException if the bus fails
     */
    public void setFrameRate() throws IOException {
        setFrameRate(10, 0, 17);
    }

    /**
     * Frame rate in normal mode.
     *
     * @param frs  frame rate step, 0..15
     * @param diva clock divider exponent, 0..3
     * @param rtna clocks per line, 16..31
     * @throws IOException if the bus fails
     */
    public void setFrameRate(int frs, int diva, int rtna) throws IOException {
        check(frs >= 0 && frs <= 15 && diva >= 0 && diva <= 3 && rtna >= 16 && rtna <= 31,
                "frame rate values out of range");
        command(CMD_FRMCTR1, (frs << 4) | diva, rtna);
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
        command(CMD_INVTR, dots);
    }

    /**
     * Gamma reference voltages and step-up factors.
     *
     * @param vrh1 1..31, positive gamma reference voltage step
     * @param vrh2 1..31, negative gamma reference voltage step
     * @param bt   0, 1 or 3..7, step-up factor setting
     * @throws IOException if the bus fails
     */
    public void setPowerControl(int vrh1, int vrh2, int bt) throws IOException {
        check(vrh1 >= 1 && vrh1 <= 31 && vrh2 >= 1 && vrh2 <= 31, "vrh1 and vrh2 must be 1..31");
        check(bt >= 0 && bt <= 7 && bt != 2, "bt must be 0, 1 or 3..7");
        command(CMD_PWCTRL1, vrh1, vrh2);
        command(CMD_PWCTRL2, 0x40 | bt);
    }

    /**
     * VCOM level: -2 V + 0.015625 V * vcm.
     *
     * @param vcm 0..128
     * @throws IOException if the bus fails
     */
    public void setVcom(int vcm) throws IOException {
        check(vcm >= 0 && vcm <= 128, "vcm must be 0..128");
        command(CMD_VMCTRL, 0x00, vcm, 0x80);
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
