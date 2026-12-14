package it.uhde.periph.chips.display;

import it.uhde.periph.connection.DisplayConn;
import java.io.IOException;
import java.util.Arrays;

/**
 * GC9A01 colour TFT controller — full driver.
 *
 * <p>Adds the generic operations of {@link MipiTftFullOps} and the GC9A01
 * brightness, dot inversion, voltage and gamma settings.
 * {@code setGammaCurve} is not supported. Arguments out of range throw {@link IllegalArgumentException}.
 */
public class Gc9a01Full extends Gc9a01Minimal implements MipiTftFullOps {

    private static final int CMD_WRDISBV = 0x51;
    private static final int CMD_WRCTRLD = 0x53;
    private static final int CMD_PWCTR2 = 0xC3;
    private static final int CMD_PWCTR3 = 0xC4;
    private static final int CMD_PWCTR4 = 0xC9;
    private static final int CMD_INVCTR = 0xE8;
    private static final int CMD_GAMMA1 = 0xF0;
    private static final int CMD_GAMMA2 = 0xF1;
    private static final int CMD_GAMMA3 = 0xF2;
    private static final int CMD_GAMMA4 = 0xF3;

    /**
     * Construct the driver for a common module.
     *
     * @param connection display connection (no BUSY pin)
     * @throws IOException if the bus fails
     */
    public Gc9a01Full(DisplayConn connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver; see
     * {@link Gc9a01Minimal#Gc9a01Minimal(DisplayConn, int, boolean, boolean, boolean)}.
     *
     * @param connection display connection (no BUSY pin)
     * @param rotation   0..3
     * @param mirrorX    flip the column direction
     * @param invert     display inversion
     * @param bgr        BGR colour filter
     * @throws IOException if the bus fails
     */
    public Gc9a01Full(DisplayConn connection, int rotation, boolean mirrorX, boolean invert,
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
     * Panel drive inversion scheme. This is not the picture inversion of
     * {@code setInversion}.
     *
     * @param dots 0 column inversion, or 1, 2, 4 or 8 dot inversion
     * @throws IOException if the bus fails
     */
    public void setDotInversion(int dots) throws IOException {
        int dinv;
        switch (dots) {
            case 0 -> dinv = 0;
            case 1 -> dinv = 1;
            case 2 -> dinv = 2;
            case 4 -> dinv = 3;
            case 8 -> dinv = 4;
            default -> throw new IllegalArgumentException("dots must be 0, 1, 2, 4 or 8");
        }
        command(CMD_INVCTR, (dinv << 4) | 0x04);
    }

    /**
     * Grayscale reference voltages (0xC3, 0xC4, 0xC9).
     *
     * @param vreg1a 0..127
     * @param vreg1b 0..127
     * @param vrh    0..63
     * @throws IOException if the bus fails
     */
    public void setPowerControl(int vreg1a, int vreg1b, int vrh) throws IOException {
        check(vreg1a >= 0 && vreg1a <= 127 && vreg1b >= 0 && vreg1b <= 127 && vrh >= 0 && vrh <= 63,
                "power control values out of range");
        command(CMD_PWCTR2, vreg1a);
        command(CMD_PWCTR3, vreg1b);
        command(CMD_PWCTR4, vrh);
    }

    /**
     * Load the positive and negative gamma curves.
     *
     * @param positive 12 bytes, SET_GAMMA3 and SET_GAMMA4
     * @param negative 12 bytes, SET_GAMMA1 and SET_GAMMA2
     * @throws IOException if the bus fails
     */
    public void setGammaTable(byte[] positive, byte[] negative) throws IOException {
        check(positive.length == 12 && negative.length == 12, "gamma tables have 12 bytes");
        connection.sendCommand(CMD_GAMMA3, Arrays.copyOfRange(positive, 0, 6));
        connection.sendCommand(CMD_GAMMA4, Arrays.copyOfRange(positive, 6, 12));
        connection.sendCommand(CMD_GAMMA1, Arrays.copyOfRange(negative, 0, 6));
        connection.sendCommand(CMD_GAMMA2, Arrays.copyOfRange(negative, 6, 12));
    }

    /**
     * Not supported: the GC9A01 has no predefined gamma curves.
     *
     * @param curve ignored
     * @throws IllegalArgumentException always
     */
    @Override
    public void setGammaCurve(int curve) {
        throw new IllegalArgumentException("the GC9A01 has no gamma curves; use setGammaTable");
    }
}
