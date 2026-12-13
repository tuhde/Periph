package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * ST7789 colour TFT controller — full driver.
 *
 * <p>Adds the generic operations of {@link MipiTftFullOps} and the ST7789
 * brightness, frame rate, voltage and gamma settings. Arguments out of range
 * throw {@link IllegalArgumentException}.
 */
public class St7789Full extends St7789Minimal implements MipiTftFullOps {

    private static final int CMD_WRDISBV = 0x51;
    private static final int CMD_WRCTRLD = 0x53;
    private static final int CMD_WRCACE = 0x55;
    private static final int CMD_PORCTRL = 0xB2;
    private static final int CMD_GCTRL = 0xB7;
    private static final int CMD_VCOMS = 0xBB;
    private static final int CMD_VDVVRHEN = 0xC2;
    private static final int CMD_VRHS = 0xC3;
    private static final int CMD_VDVS = 0xC4;
    private static final int CMD_FRCTRL2 = 0xC6;
    private static final int CMD_PWCTRL1 = 0xD0;
    private static final int CMD_PVGAMCTRL = 0xE0;
    private static final int CMD_NVGAMCTRL = 0xE1;

    /**
     * Construct the driver for a 240 x 320 IPS panel.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public St7789Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver for a centred IPS panel.
     *
     * @param connection display connection (no BUSY pin)
     * @param width      panel columns
     * @param height     panel rows
     * @throws IOException if the bus fails
     */
    public St7789Full(DisplayConn connection, int width, int height) throws IOException {
        super(connection, width, height);
    }

    /**
     * Construct the driver; see
     * {@link St7789Minimal#St7789Minimal(DisplayConn, int, int, int, int, int, boolean, boolean)}.
     *
     * @param connection display connection (no BUSY pin)
     * @param width      panel columns
     * @param height     panel rows
     * @param xOffset    RAM column, -1 to centre
     * @param yOffset    RAM row, -1 to centre
     * @param rotation   0..3
     * @param invert     display inversion
     * @param bgr        BGR colour filter
     * @throws IOException if the bus fails
     */
    public St7789Full(DisplayConn connection, int width, int height, int xOffset, int yOffset,
                      int rotation, boolean invert, boolean bgr) throws IOException {
        super(connection, width, height, xOffset, yOffset, rotation, invert, bgr);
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
     * Content-adaptive brightness and colour enhancement.
     *
     * @param mode        0 off, 1 user interface, 2 still picture, 3 moving image
     * @param enhancement 0, 1 or 3; -1 leaves it disabled
     * @throws IOException if the bus fails
     */
    public void setContentAdaptive(int mode, int enhancement) throws IOException {
        check(mode >= 0 && mode <= 3, "mode must be 0..3");
        check(enhancement == -1 || enhancement == 0 || enhancement == 1 || enhancement == 3,
                "enhancement must be -1, 0, 1 or 3");
        command(CMD_WRCACE, mode | (enhancement < 0 ? 0 : 0x80 | (enhancement << 4)));
    }

    /**
     * Frame rate in normal mode: 10 MHz / ((320 + front + back) * (250 + 16 * rtn)).
     *
     * @param rtn             0..31 (0 = 119 Hz, 15 = 60 Hz, 31 = 39 Hz at the default porches)
     * @param columnInversion column instead of dot inversion
     * @throws IOException if the bus fails
     */
    public void setFrameRate(int rtn, boolean columnInversion) throws IOException {
        check(rtn >= 0 && rtn <= 31, "rtn must be 0..31");
        command(CMD_FRCTRL2, columnInversion ? 0xE0 | rtn : rtn);
    }

    /**
     * Back and front porch in lines.
     *
     * @param back  1..127
     * @param front 1..127
     * @throws IOException if the bus fails
     */
    public void setPorch(int back, int front) throws IOException {
        check(back >= 1 && back <= 127 && front >= 1 && front <= 127, "porch must be 1..127");
        command(CMD_PORCTRL, back, front, 0x00, 0x33, 0x33);
    }

    /**
     * Gate high and low voltage codes.
     *
     * @param vgh 0..7
     * @param vgl 0..7
     * @throws IOException if the bus fails
     */
    public void setGateVoltage(int vgh, int vgl) throws IOException {
        check(vgh >= 0 && vgh <= 7 && vgl >= 0 && vgl <= 7, "gate voltage codes must be 0..7");
        command(CMD_GCTRL, (vgh << 4) | vgl);
    }

    /**
     * VCOM = 0.1 V + 0.025 V * code.
     *
     * @param code 0..63
     * @throws IOException if the bus fails
     */
    public void setVcom(int code) throws IOException {
        check(code >= 0 && code <= 63, "VCOM code must be 0..63");
        command(CMD_VCOMS, code);
    }

    /**
     * Grayscale voltage level VRH from the register.
     *
     * @param code 0..39
     * @throws IOException if the bus fails
     */
    public void setVrh(int code) throws IOException {
        check(code >= 0 && code <= 39, "VRH code must be 0..39");
        command(CMD_VDVVRHEN, 0x01, 0xFF);
        command(CMD_VRHS, code);
    }

    /**
     * VDV = 0.025 V * (code - 32) from the register.
     *
     * @param code 0..63
     * @throws IOException if the bus fails
     */
    public void setVdv(int code) throws IOException {
        check(code >= 0 && code <= 63, "VDV code must be 0..63");
        command(CMD_VDVVRHEN, 0x01, 0xFF);
        command(CMD_VDVS, code);
    }

    /**
     * Analog supply levels.
     *
     * @param avdd 0..2
     * @param avcl 0..2
     * @param vds  0..3
     * @throws IOException if the bus fails
     */
    public void setPowerControl(int avdd, int avcl, int vds) throws IOException {
        check(avdd >= 0 && avdd <= 2 && avcl >= 0 && avcl <= 2 && vds >= 0 && vds <= 3,
                "power control values out of range");
        command(CMD_PWCTRL1, 0xA4, (avdd << 6) | (avcl << 4) | vds);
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
        connection.sendCommand(CMD_PVGAMCTRL, positive.clone());
        connection.sendCommand(CMD_NVGAMCTRL, negative.clone());
    }
}
