package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.Register;
import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * IST8310 3-axis AMR magnetometer (iSentek) — minimal interface: the magnetic field in µT with
 * one call.
 *
 * <p>16-bit output at 3.3 LSB/µT (0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, on-chip
 * set/reset, 1–200 Hz output data rate. I²C addresses {@code 0x0C}–{@code 0x0F} (CAD0/CAD1;
 * floating pins give {@code 0x0E}). The register map comes from open-source drivers (the public
 * datasheet has none) and is unverified on hardware.
 *
 * <p>{@link #init()} checks WAI ({@code 0x10}) and applies 16-sample averaging
 * ({@code AVGCNTL = 0x24}) and the normal pulse duration ({@code PDCNTL = 0xC0}). Every
 * {@link #readField()} starts a single measurement. The constructor does no bus access.
 */
public class IST8310Minimal {

    /** IST8310 error: wrong WAI or a measurement timeout. */
    public static class IST8310Exception extends IOException {
        /** @param message description */
        public IST8310Exception(String message) { super(message); }
    }

    /** Default 7-bit I²C address (CAD0/CAD1 floating). */
    public static final int I2C_ADDR = 0x0E;

    protected static final int REG_WAI = 0x00;
    protected static final int REG_STAT1 = 0x02;
    protected static final int REG_DATAX_L = 0x03;
    protected static final int REG_CNTL1 = 0x0A;
    protected static final int REG_CNTL2 = 0x0B;
    protected static final int REG_AVGCNTL = 0x41;
    protected static final int REG_PDCNTL = 0x42;

    protected static final int WAI_VALUE = 0x10;
    protected static final int CNTL1_SINGLE = 0x01;
    protected static final int CNTL2_SRST = 0x01;
    protected static final int AVGCNTL_DEFAULT = 0x24;
    protected static final int PDCNTL_NORMAL = 0xC0;
    protected static final int STAT1_DRDY = 0x01;
    protected static final int STAT1_DOR = 0x02;

    protected static final double LSB_PER_UT = 3.3;
    protected static final long TIMEOUT_MS = 50;
    protected static final long RESET_MS = 50;

    protected final RegisterConnection connection;
    protected long elapsedMs = 0;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (one register-address byte) bound to 0x0C–0x0F
     */
    public IST8310Minimal(RegisterConnection connection) {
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
     * Checks WAI and applies the AVGCNTL / PDCNTL defaults.
     *
     * @throws IST8310Exception if WAI is not 0x10
     * @throws IOException on a bus error
     */
    public synchronized void init() throws IOException {
        if ((connection.read(REG_WAI, 1)[0] & 0xFF) != WAI_VALUE) {
            throw new IST8310Exception("IST8310 not found (WAI != 0x10)");
        }
        applyDefaults();
    }

    protected void applyDefaults() throws IOException {
        connection.write(REG_AVGCNTL, new byte[]{(byte) AVGCNTL_DEFAULT});
        connection.write(REG_PDCNTL, new byte[]{(byte) PDCNTL_NORMAL});
    }

    protected int[] measureRaw() throws IOException {
        connection.write(REG_CNTL1, new byte[]{(byte) CNTL1_SINGLE});
        for (long waited = 0; ; waited++) {
            if ((connection.read(REG_STAT1, 1)[0] & STAT1_DRDY) != 0) break;
            if (waited >= TIMEOUT_MS) throw new IST8310Exception("IST8310 measurement timeout");
            sleep(1);
        }
        byte[] d = connection.read(REG_DATAX_L, 6);
        int[] raw = new int[3];
        for (int i = 0; i < 3; i++) {
            raw[i] = Register.toSigned((d[2 * i] & 0xFF) | ((d[2 * i + 1] & 0xFF) << 8), 16);
        }
        return raw;
    }

    protected static double[] toUt(int[] raw) {
        return new double[]{raw[0] / LSB_PER_UT, raw[1] / LSB_PER_UT, raw[2] / LSB_PER_UT};
    }

    /**
     * Measures the magnetic field (single measurement).
     *
     * @return {x, y, z} in µT
     * @throws IST8310Exception if DRDY is not set within 50 ms
     * @throws IOException on a bus error
     */
    public synchronized double[] readField() throws IOException {
        return toUt(measureRaw());
    }
}
