package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;

/**
 * ST7735 colour TFT controller — full driver.
 *
 * <p>Adds the generic operations of {@link MipiTftFullOps} and the ST7735
 * frame rate, inversion, voltage and gamma settings. Arguments out of range
 * throw {@link IllegalArgumentException}.
 */
public class St7735Full extends St7735Minimal implements MipiTftFullOps {

    private static final int CMD_FRMCTR1 = 0xB1;
    private static final int CMD_INVCTR = 0xB4;
    private static final int CMD_PWCTR1 = 0xC0;
    private static final int CMD_PWCTR2 = 0xC1;
    private static final int CMD_VMCTR1 = 0xC5;
    private static final int CMD_GMCTRP1 = 0xE0;
    private static final int CMD_GMCTRN1 = 0xE1;

    /**
     * Construct the driver for a 1.8" green tab module.
     *
     * @param connection connection
     * @throws IOException if the bus fails
     */
    public St7735Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver for a panel preset.
     *
     * @param connection connection
     * @param panel panel
     * @throws IOException if the bus fails
     */
    public St7735Full(DisplayConn connection, Panel panel) throws IOException {
        super(connection, panel);
    }

    /**
     * Construct the driver for a panel preset and orientation.
     *
     * @param connection connection
     * @param panel panel
     * @param rotation rotation
     * @throws IOException if the bus fails
     */
    public St7735Full(DisplayConn connection, Panel panel, int rotation) throws IOException {
        super(connection, panel, rotation);
    }

    /**
     * Construct the driver with all options; see {@link St7735Minimal}.
     *
     * @param connection connection
     * @param panel panel
     * @param rotation rotation
     * @param width width
     * @param height height
     * @param xOffset xOffset
     * @param yOffset yOffset
     * @param invert invert
     * @param bgr bgr
     * @throws IOException if the bus fails
     */
    public St7735Full(DisplayConn connection, Panel panel, int rotation, int width, int height,
                      int xOffset, int yOffset, Boolean invert, Boolean bgr) throws IOException {
        super(connection, panel, rotation, width, height, xOffset, yOffset, invert, bgr);
    }

    @Override
    public MipiTftMinimal tft() {
        return this;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    /**
     * Frame rate in normal mode: 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)).
     *
     * @param rtna  0..15
     * @param front front porch 1..63 lines (the initialisation uses 44)
     * @param back  back porch 1..63 lines (the initialisation uses 45)
     * @throws IOException if the bus fails
     */
    public void setFrameRate(int rtna, int front, int back) throws IOException {
        check(rtna >= 0 && rtna <= 15 && front >= 1 && front <= 63 && back >= 1 && back <= 63,
                "frame rate values out of range");
        command(CMD_FRMCTR1, rtna, front, back);
    }

    /**
     * Column ({@code true}) or dot ({@code false}) inversion per display mode.
     *
     * @param normal  normal mode
     * @param idle    idle mode
     * @param partial partial mode
     * @throws IOException if the bus fails
     */
    public void setInversionControl(boolean normal, boolean idle, boolean partial) throws IOException {
        command(CMD_INVCTR, (normal ? 4 : 0) | (idle ? 2 : 0) | (partial ? 1 : 0));
    }

    /**
     * Analog supply and grayscale reference levels.
     *
     * @param avdd 0..7 (4.5 V + 0.1 V per step)
     * @param vrhp GVDD code 0..31 (4.7 V - 0.05 V per step)
     * @param vrhn GVCL code 0..31
     * @throws IOException if the bus fails
     */
    public void setPowerControl(int avdd, int vrhp, int vrhn) throws IOException {
        check(avdd >= 0 && avdd <= 7 && vrhp >= 0 && vrhp <= 31 && vrhn >= 0 && vrhn <= 31,
                "power control values out of range");
        command(CMD_PWCTR1, (avdd << 5) | vrhp, vrhn, 0x84);
    }

    /**
     * Gate supply levels.
     *
     * @param vgh25 0..3
     * @param vgl   0..3
     * @param vgh   0..2
     * @throws IOException if the bus fails
     */
    public void setGateVoltage(int vgh25, int vgl, int vgh) throws IOException {
        check(vgh25 >= 0 && vgh25 <= 3 && vgl >= 0 && vgl <= 3 && vgh >= 0 && vgh <= 2,
                "gate voltage codes out of range");
        command(CMD_PWCTR2, (vgh25 << 6) | (vgl << 2) | vgh);
    }

    /**
     * VCOM = -(0.425 V + 0.025 V * code).
     *
     * @param code 0..63
     * @throws IOException if the bus fails
     */
    public void setVcom(int code) throws IOException {
        check(code >= 0 && code <= 63, "VCOM code must be 0..63");
        command(CMD_VMCTR1, code);
    }

    /**
     * Load the positive and negative gamma correction curves.
     *
     * @param positive 16 bytes
     * @param negative 16 bytes
     * @throws IOException if the bus fails
     */
    public void setGammaTable(byte[] positive, byte[] negative) throws IOException {
        check(positive.length == 16 && negative.length == 16, "gamma tables have 16 bytes");
        connection.sendCommand(CMD_GMCTRP1, positive.clone());
        connection.sendCommand(CMD_GMCTRN1, negative.clone());
    }
}
