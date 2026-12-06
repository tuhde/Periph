package it.uhde.periph.chips.gyroscope

import groovy.transform.CompileStatic
import it.uhde.periph.connection.Register
import it.uhde.periph.connection.RegisterConnection

/**
 * FXAS21002C three-axis MEMS gyroscope (NXP) — minimal interface.
 *
 * <p>16-bit angular rate on X, Y and Z (big-endian, MSB at the lower address)
 * behind I²C address 0x20 (SA0 = GND) or 0x21 (SA0 = VDDIO); SPI uses mode 0.
 * Every register access auto-increments the register address, so one 6-byte
 * burst at {@code 0x01} reads all three axes.
 *
 * <p>Default configuration (baked in at construction):
 * <ul>
 *   <li>±250 dps full scale (7.8125 mdps/LSB), 100 Hz ODR, LPF code 0 (32 Hz), HPF off</li>
 *   <li>FIFO off, no interrupts</li>
 *   <li>Active mode after the 70 ms start-up wait (1/ODR + 60 ms)</li>
 * </ul>
 */
@CompileStatic
class FXAS21002CMinimal {

    static final int REG_OUT_X_MSB = 0x01
    static final int REG_DR_STATUS = 0x07
    static final int REG_F_STATUS = 0x08
    static final int REG_F_SETUP = 0x09
    static final int REG_INT_SRC_FLAG = 0x0B
    static final int REG_WHO_AM_I = 0x0C
    static final int REG_CTRL_REG0 = 0x0D
    static final int REG_RT_CFG = 0x0E
    static final int REG_RT_SRC = 0x0F
    static final int REG_RT_THS = 0x10
    static final int REG_RT_COUNT = 0x11
    static final int REG_TEMP = 0x12
    static final int REG_CTRL_REG1 = 0x13
    static final int REG_CTRL_REG2 = 0x14
    static final int REG_CTRL_REG3 = 0x15

    static final int WHO_AM_I_VALUE = 0xD7
    static final int CTRL_REG0_DEFAULT = 0x03 // FS = 11 (±250 dps), BW = 00, HPF off
    static final int CTRL_REG1_DEFAULT = 0x0C // DR = 011 (100 Hz), Standby
    static final int MODE_MASK = 0x03
    static final int ACTIVE = 0x02
    static final int READY = 0x01

    static final double DPS_TO_RAD = Math.PI / 180.0d

    protected final RegisterConnection connection
    protected int fullScale = 250
    protected boolean doubleRange = false
    protected double odr = 100.0d

    /**
     * Create the driver and run the initialization sequence.
     *
     * @param connection RegisterConnection (I²C, SMBus or SPI) bound to the device
     * @throws IOException on bus error or if {@code WHO_AM_I} is not 0xD7
     */
    FXAS21002CMinimal(RegisterConnection connection) {
        this.connection = connection
        init()
    }

    /**
     * Run the datasheet initialization sequence (also used to resume after a
     * software reset): verify {@code WHO_AM_I}, write the defaults in Standby,
     * then enter Active mode and wait 1/ODR + 60 ms.
     *
     * @throws IOException on bus error or a wrong {@code WHO_AM_I}
     */
    void init() {
        int who = readReg(REG_WHO_AM_I)
        if (who != WHO_AM_I_VALUE) {
            throw new IOException(String.format('FXAS21002C not found: WHO_AM_I expected 0xD7, got 0x%02X', who))
        }
        fullScale = 250
        doubleRange = false
        odr = 100.0d
        // CTRL_REG0/1 may only change in Standby: write the defaults there, then go Active.
        writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT)
        writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT)
        writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT | ACTIVE)
        sleepMs(70L)
    }

    /**
     * Read the angular rate on all three axes as a single 6-byte burst
     * ({@code OUT_X_MSB}..{@code OUT_Z_LSB}, big-endian).
     *
     * @return {@code [x, y, z]} in rad/s
     * @throws IOException on bus error
     */
    double[] gyro() {
        int[] raw = readCounts()
        double scale = sensitivityMdps() * 1e-3d * DPS_TO_RAD
        return [raw[0] * scale, raw[1] * scale, raw[2] * scale] as double[]
    }

    // --- Helpers shared with FXAS21002CFull -----------------------------------

    /**
     * Sleep for the given number of milliseconds.
     *
     * @param ms delay in milliseconds
     */
    protected static void sleepMs(long ms) {
        try {
            Thread.sleep(ms)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Read one register.
     *
     * @param reg register address
     * @return the value (0-255)
     */
    protected int readReg(int reg) {
        return connection.read(reg, 1)[0] & 0xFF
    }

    /**
     * Write one register.
     *
     * @param reg register address
     * @param value value to write
     */
    protected void writeReg(int reg, int value) {
        connection.write(reg, [(byte) value] as byte[])
    }

    /**
     * Read-modify-write: clear {@code mask}, OR in {@code value}.
     *
     * @param reg register address
     * @param mask bits to replace
     * @param value new bits
     */
    protected void modify(int reg, int mask, int value) {
        int cur = readReg(reg)
        writeReg(reg, (cur & ~mask & 0xFF) | (value & mask))
    }

    /**
     * Read the three raw signed counts (big-endian burst at {@code 0x01}).
     *
     * @return {@code [x, y, z]} raw counts
     */
    protected int[] readCounts() {
        byte[] d = connection.read(REG_OUT_X_MSB, 6)
        int[] out = new int[3]
        for (int i = 0; i < 3; i++) {
            out[i] = Register.toSigned(((d[2 * i] & 0xFF) << 8) | (d[2 * i + 1] & 0xFF), 16)
        }
        return out
    }

    /** @return sensitivity in mdps/LSB at the current full scale */
    protected double sensitivityMdps() {
        double base
        switch (fullScale) {
            case 250: base = 7.8125d; break
            case 500: base = 15.625d; break
            case 1000: base = 31.25d; break
            default: base = 62.5d; break
        }
        return doubleRange ? base * 2 : base
    }

    /**
     * Standby/Ready to Active transition time.
     *
     * @param fromReady true when coming from Ready (1/ODR + 5 ms), false from Standby (1/ODR + 60 ms)
     * @return the wait in milliseconds
     */
    protected long activeWaitMs(boolean fromReady) {
        return (long) Math.ceil(1000.0d / odr + (fromReady ? 5 : 60))
    }
}
