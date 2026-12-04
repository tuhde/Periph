package it.uhde.periph.chips.magnetometer

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * MAG3110 3-axis magnetometer (Freescale / NXP Xtrinsic) — minimal interface: the magnetic field
 * in µT with one call.
 *
 * <p>±1000 µT full scale, 16-bit signed output at 0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate
 * with 16–128× oversampling, user offset registers, an 8-bit die temperature and a data-ready
 * output (INT1, active high). I²C address {@code 0x0E} (the FXMS3110CD variant uses
 * {@code 0x0F}).
 *
 * <p>{@link #init()} checks WHO_AM_I ({@code 0xC4}), enables the automatic magnetic sensor resets
 * ({@code CTRL_REG2 = 0x80}) and starts continuous measurements at 80 Hz with OSR 16
 * ({@code CTRL_REG1 = 0x01}); user offsets are applied (RAW = 0, offsets 0). The constructor does
 * no bus access.
 */
@CompileStatic
class MAG3110Minimal {

    /** MAG3110 error: wrong WHO_AM_I or a timeout. */
    static class MAG3110Exception extends IOException {
        /** @param message description */
        MAG3110Exception(String message) { super(message) }
    }

    /** Default 7-bit I²C address (the FXMS3110CD variant uses 0x0F). */
    static final int I2C_ADDR = 0x0E

    protected static final int REG_DR_STATUS = 0x00
    protected static final int REG_OUT_X_MSB = 0x01
    protected static final int REG_WHO_AM_I = 0x07
    protected static final int REG_OFF_X_MSB = 0x09
    protected static final int REG_DIE_TEMP = 0x0F
    protected static final int REG_CTRL_REG1 = 0x10
    protected static final int REG_CTRL_REG2 = 0x11

    protected static final int WHO_AM_I_VALUE = 0xC4
    protected static final int CTRL1_AC = 0x01
    protected static final int CTRL1_TM = 0x02
    protected static final int CTRL1_FR = 0x04
    protected static final int CTRL1_DEFAULT = 0x01
    protected static final int CTRL2_AUTO_MRST_EN = 0x80
    protected static final int CTRL2_RAW = 0x20
    protected static final int CTRL2_MAG_RST = 0x10
    protected static final int DR_ZYXDR = 0x08

    protected static final double UT_PER_COUNT = 0.1d
    protected static final long TIMEOUT_MS = 100L

    protected final RegisterConnection connection
    protected boolean fast = false
    protected boolean rawMode = false
    protected long timeoutMs = TIMEOUT_MS

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (one register-address byte) bound to 0x0E
     */
    MAG3110Minimal(RegisterConnection connection) {
        this.connection = connection
    }

    /**
     * Waits {@code ms} milliseconds (overridable so tests can skip the waits).
     *
     * @param ms milliseconds
     * @throws IOException when interrupted
     */
    protected void delayMs(long ms) throws IOException {
        try {
            Thread.sleep(ms)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
            throw new IOException("interrupted", e)
        }
    }

    protected void writeByte(int reg, int value) throws IOException {
        connection.write(reg, [(byte) value] as byte[])
    }

    protected int readByte(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF
    }

    /**
     * Checks WHO_AM_I, writes CTRL_REG2 = 0x80 and, through STANDBY, CTRL_REG1 = 0x01.
     *
     * @throws MAG3110Exception if WHO_AM_I is not 0xC4
     * @throws IOException on a bus error
     */
    synchronized void init() throws IOException {
        if (readByte(REG_WHO_AM_I) != WHO_AM_I_VALUE) {
            throw new MAG3110Exception("MAG3110 not found (WHO_AM_I != 0xC4)")
        }
        writeByte(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN)
        writeByte(REG_CTRL_REG1, readByte(REG_CTRL_REG1) & ~CTRL1_AC)
        fast = false
        this.@rawMode = false
        timeoutMs = TIMEOUT_MS
        writeByte(REG_CTRL_REG1, CTRL1_DEFAULT)
    }

    protected void waitReady() throws IOException {
        long waited = 0
        while ((readByte(REG_DR_STATUS) & DR_ZYXDR) == 0) {
            if (waited >= timeoutMs) throw new MAG3110Exception("MAG3110 data-ready timeout")
            delayMs(1)
            waited++
        }
    }

    /**
     * Burst-reads the data registers from OUT_X_MSB (clears ZYXDR).
     *
     * @return {x, y, z} counts
     * @throws IOException on a bus error
     */
    protected int[] readData() throws IOException {
        int[] raw = new int[3]
        if (fast) {
            byte[] d = connection.read(REG_OUT_X_MSB, 3)
            for (int i = 0; i < 3; i++) raw[i] = ((int) d[i]) * 256
            return raw
        }
        byte[] d = connection.read(REG_OUT_X_MSB, 6)
        for (int i = 0; i < 3; i++) {
            raw[i] = Register.toSigned(((d[2 * i] & 0xFF) << 8) | (d[2 * i + 1] & 0xFF), 16)
        }
        return raw
    }

    protected static double[] toUt(int[] raw) {
        return [raw[0] * UT_PER_COUNT, raw[1] * UT_PER_COUNT, raw[2] * UT_PER_COUNT] as double[]
    }

    /**
     * Waits for new data and returns the signed counts (0.10 µT each).
     *
     * @return {x, y, z} counts
     * @throws MAG3110Exception if ZYXDR is not set within the timeout (100 ms at 80 Hz)
     * @throws IOException on a bus error
     */
    synchronized int[] readRaw() throws IOException {
        waitReady()
        return readData()
    }

    /**
     * Waits for new data and returns the magnetic field.
     *
     * @return {x, y, z} in µT
     * @throws MAG3110Exception if ZYXDR is not set within the timeout (100 ms at 80 Hz)
     * @throws IOException on a bus error
     */
    synchronized double[] readField() throws IOException {
        return toUt(readRaw())
    }
}
