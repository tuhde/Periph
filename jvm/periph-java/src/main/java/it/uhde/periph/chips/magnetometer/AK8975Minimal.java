package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.Register;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * AK8975 3-axis magnetometer (Asahi Kasei Microdevices) — minimal interface: the magnetic field
 * in µT with one call.
 *
 * <p>Hall-sensor electronic compass: 13-bit output (0.3 µT/LSB typical, ±1229 µT) in a 16-bit
 * two's-complement register, single-measurement mode (7.3 ms typical, 9 ms maximum). I²C
 * addresses {@code 0x0C}–{@code 0x0F} (CAD1/CAD0; the CSB pin must be tied to VID).
 *
 * <p>{@link #init()} checks WIA ({@code 0x48}) and reads the sensitivity-adjustment values
 * ASAX/Y/Z through the fuse-ROM access mode, then returns the chip to power-down. Every
 * {@link #readField()} starts a single measurement (the chip returns to power-down by itself).
 * The constructor does no bus access.
 */
public class AK8975Minimal {

    /** AK8975 error: wrong WIA, a measurement timeout, HOFL or DERR. */
    public static class AK8975Exception extends IOException {
        /** @param message description */
        public AK8975Exception(String message) { super(message); }
    }

    /** Default 7-bit I²C address (CAD1 = CAD0 = 0). */
    public static final int I2C_ADDR = 0x0C;

    protected static final int REG_WIA = 0x00;
    protected static final int REG_INFO = 0x01;
    protected static final int REG_ST1 = 0x02;
    protected static final int REG_HXL = 0x03;
    protected static final int REG_ST2 = 0x09;
    protected static final int REG_CNTL = 0x0A;
    protected static final int REG_ASTC = 0x0C;
    protected static final int REG_I2CDIS = 0x0F;
    protected static final int REG_ASAX = 0x10;

    protected static final int WIA_VALUE = 0x48;
    protected static final int MODE_POWER_DOWN = 0x00;
    protected static final int MODE_SINGLE = 0x01;
    protected static final int MODE_SELF_TEST = 0x08;
    protected static final int MODE_FUSE_ROM = 0x0F;
    protected static final int ASTC_SELF = 0x40;
    protected static final int I2CDIS_KEY = 0x1B;
    protected static final int ST1_DRDY = 0x01;
    protected static final int ST2_HOFL = 0x08;
    protected static final int ST2_DERR = 0x04;

    protected static final double UT_PER_COUNT = 0.3;
    protected static final long TIMEOUT_MS = 20;

    protected final RegisterConnection connection;
    protected final int[] asa = {128, 128, 128};
    protected long elapsedMs = 0;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (one register-address byte) bound to 0x0C–0x0F
     */
    public AK8975Minimal(RegisterConnection connection) {
        this.connection = connection;
    }

    /**
     * Waits {@code ms} milliseconds (overridable so tests can skip the waits).
     *
     * @param ms milliseconds
     * @throws IOException if interrupted
     */
    protected void sleep(long ms) throws IOException {
        elapsedMs += ms;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    /**
     * Checks WIA and reads ASAX/Y/Z through the fuse-ROM access mode, then returns to power-down.
     *
     * @throws AK8975Exception if WIA is not 0x48
     * @throws IOException on a bus error
     */
    public synchronized void init() throws IOException {
        if ((connection.read(REG_WIA, 1)[0] & 0xFF) != WIA_VALUE) {
            throw new AK8975Exception("AK8975 not found (WIA != 0x48)");
        }
        connection.write(REG_CNTL, new byte[]{MODE_POWER_DOWN});
        sleep(1);
        connection.write(REG_CNTL, new byte[]{MODE_FUSE_ROM});
        sleep(1);
        byte[] a = connection.read(REG_ASAX, 3);
        for (int i = 0; i < 3; i++) asa[i] = a[i] & 0xFF;
        connection.write(REG_CNTL, new byte[]{MODE_POWER_DOWN});
        sleep(1);
    }

    protected double adjust(int raw, int axis) {
        return raw * ((asa[axis] - 128) * 0.5 / 128.0 + 1.0);
    }

    protected double[] field(int[] raw) {
        return new double[]{adjust(raw[0], 0) * UT_PER_COUNT, adjust(raw[1], 1) * UT_PER_COUNT, adjust(raw[2], 2) * UT_PER_COUNT};
    }

    protected void waitDrdy() throws IOException {
        for (long waited = 0; ; waited++) {
            if ((connection.read(REG_ST1, 1)[0] & ST1_DRDY) != 0) return;
            if (waited >= TIMEOUT_MS) throw new AK8975Exception("AK8975 measurement timeout");
            sleep(1);
        }
    }

    protected int[] readData() throws IOException {
        byte[] d = connection.read(REG_HXL, 7);
        if ((d[6] & (ST2_HOFL | ST2_DERR)) != 0) {
            throw new AK8975Exception(String.format("AK8975 data invalid (ST2 = 0x%02X)", d[6] & 0xFF));
        }
        int[] raw = new int[3];
        for (int i = 0; i < 3; i++) {
            raw[i] = Register.toSigned((d[2 * i] & 0xFF) | ((d[2 * i + 1] & 0xFF) << 8), 16);
        }
        return raw;
    }

    protected int[] measureRaw(int mode) throws IOException {
        connection.write(REG_CNTL, new byte[]{(byte) mode});
        waitDrdy();
        return readData();
    }

    /**
     * Measures the magnetic field (single measurement).
     *
     * @return {x, y, z} in µT, sensitivity-adjusted
     * @throws AK8975Exception on a timeout (20 ms), HOFL (overflow) or DERR (read error)
     * @throws IOException on a bus error
     */
    public synchronized double[] readField() throws IOException {
        return field(measureRaw(MODE_SINGLE));
    }
}
