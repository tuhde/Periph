package it.uhde.periph.chips.imu;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * LSM6DSL — 6-axis inertial measurement unit (STMicroelectronics), minimal driver.
 *
 * <p>Provides 3-axis acceleration and 3-axis angular rate with no configuration beyond the
 * connection. The constructor runs the initialisation sequence: soft reset, {@code WHO_AM_I}
 * check, block data update and address auto-increment on, both sensors on. I3C, the I²C master
 * (sensor hub) and 3-wire SPI are out of scope.
 *
 * <p>I²C address: 0x6A (SA0=GND), 0x6B (SA0=VDD_IO); SPI uses mode 3, read bit 0x80 and no
 * multi-byte bit.
 *
 * <h2>Configuration defaults</h2>
 * <ul>
 *   <li>Accelerometer ±2 g, gyroscope ±250 dps</li>
 *   <li>Both output data rates 104 Hz, high-performance mode</li>
 *   <li>FIFO bypass, all interrupt routes off, embedded functions off</li>
 * </ul>
 */
public class LSM6DSLMinimal {

    protected static final int REG_FUNC_CFG_ACCESS = 0x01;
    protected static final int REG_FIFO_CTRL1      = 0x06;
    protected static final int REG_FIFO_CTRL2      = 0x07;
    protected static final int REG_FIFO_CTRL3      = 0x08;
    protected static final int REG_FIFO_CTRL4      = 0x09;
    protected static final int REG_FIFO_CTRL5      = 0x0A;
    protected static final int REG_DRDY_PULSE_CFG  = 0x0B;
    protected static final int REG_INT1_CTRL       = 0x0D;
    protected static final int REG_INT2_CTRL       = 0x0E;
    protected static final int REG_WHO_AM_I        = 0x0F;
    protected static final int REG_CTRL1_XL        = 0x10;
    protected static final int REG_CTRL2_G         = 0x11;
    protected static final int REG_CTRL3_C         = 0x12;
    protected static final int REG_CTRL4_C         = 0x13;
    protected static final int REG_CTRL5_C         = 0x14;
    protected static final int REG_CTRL6_C         = 0x15;
    protected static final int REG_CTRL7_G         = 0x16;
    protected static final int REG_CTRL8_XL        = 0x17;
    protected static final int REG_CTRL10_C        = 0x19;
    protected static final int REG_WAKE_UP_SRC     = 0x1B;
    protected static final int REG_TAP_SRC         = 0x1C;
    protected static final int REG_D6D_SRC         = 0x1D;
    protected static final int REG_STATUS          = 0x1E;
    protected static final int REG_OUT_TEMP_L      = 0x20;
    protected static final int REG_OUTX_L_G        = 0x22;
    protected static final int REG_OUTX_L_XL       = 0x28;
    protected static final int REG_FIFO_STATUS1    = 0x3A;
    protected static final int REG_FIFO_STATUS2    = 0x3B;
    protected static final int REG_FIFO_STATUS3    = 0x3C;
    protected static final int REG_FIFO_DATA_OUT_L = 0x3E;
    protected static final int REG_TIMESTAMP0      = 0x40;
    protected static final int REG_TIMESTAMP2      = 0x42;
    protected static final int REG_STEP_COUNTER    = 0x4B;
    protected static final int REG_FUNC_SRC1       = 0x53;
    protected static final int REG_TAP_CFG         = 0x58;
    protected static final int REG_TAP_THS_6D      = 0x59;
    protected static final int REG_INT_DUR2        = 0x5A;
    protected static final int REG_WAKE_UP_THS     = 0x5B;
    protected static final int REG_WAKE_UP_DUR     = 0x5C;
    protected static final int REG_FREE_FALL       = 0x5D;
    protected static final int REG_MD1_CFG         = 0x5E;
    protected static final int REG_MD2_CFG         = 0x5F;
    protected static final int REG_X_OFS_USR       = 0x73;

    protected static final int BANK_A_PEDO_THS = 0x0F;
    protected static final int BANK_A_SM_THS   = 0x13;
    protected static final int BANK_A_PEDO_DEB = 0x14;

    protected static final int WHO_AM_I_VALUE = 0x6A;

    protected static final double G = 9.80665;
    protected static final double DEG_TO_RAD = Math.PI / 180.0;

    protected final RegisterConnection connection;
    protected int ctrl1 = 0x40;
    protected int ctrl2 = 0x40;
    protected int ctrl3 = 0x44;
    protected int ctrl4 = 0;
    protected int ctrl6 = 0;
    protected int ctrl7 = 0;
    protected int ctrl8 = 0;
    protected int ctrl10 = 0;
    protected int accelFs = 0;
    protected int gyroFs = 1;

    /**
     * Reset the device, verify {@code WHO_AM_I} and write the default configuration.
     *
     * @param connection register connection bound to the device (I²C 0x6A / 0x6B, or SPI)
     * @throws IOException on bus error, reset timeout or if {@code WHO_AM_I} is not 0x6A
     */
    public LSM6DSLMinimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        sleepMs(35);
        softReset();
        int who = r1(REG_WHO_AM_I);
        if (who != WHO_AM_I_VALUE) {
            throw new IOException("LSM6DSL WHO_AM_I: expected 0x6A, got 0x" + Integer.toHexString(who));
        }
        w(REG_CTRL3_C, ctrl3);                    // BDU = 1, IF_INC = 1
        w(REG_CTRL1_XL, ctrl1);                   // 104 Hz, ±2 g
        w(REG_CTRL2_G, ctrl2);                    // 104 Hz, ±250 dps
        sleepMs(80);                              // sensor turn-on
    }

    /** Set SW_RESET, wait for it to self-clear, then wait 35 ms. */
    protected void softReset() throws IOException {
        w(REG_CTRL3_C, 0x01);
        long deadline = System.nanoTime() + 100_000_000L;
        while ((r1(REG_CTRL3_C) & 0x01) != 0) {
            if (System.nanoTime() > deadline) {
                throw new IOException("LSM6DSL soft reset did not complete");
            }
            sleepMs(1);
        }
        sleepMs(35);
    }

    protected static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected void w(int reg, int value) throws IOException {
        connection.write(reg, new byte[]{(byte) value});
    }

    protected int r1(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF;
    }

    /** Accelerometer sensitivity in mg/LSB for the current full scale. */
    protected double accelSens() {
        return 0.061 * (1 << accelFs);
    }

    /** Gyroscope sensitivity in mdps/LSB for the current full scale. */
    protected double gyroSens() {
        return 4.375 * (1 << gyroFs);
    }

    /** Signed little-endian 16-bit value at {@code offset}. */
    protected static int le16(byte[] b, int offset) {
        return (short) (((b[offset + 1] & 0xFF) << 8) | (b[offset] & 0xFF));
    }

    /**
     * Read 3-axis linear acceleration.
     *
     * @return {x, y, z} acceleration in m/s²
     * @throws IOException on bus error
     */
    public double[] accel() throws IOException {
        byte[] b = connection.read(REG_OUTX_L_XL, 6);
        double k = accelSens() / 1000.0 * G;
        return new double[]{le16(b, 0) * k, le16(b, 2) * k, le16(b, 4) * k};
    }

    /**
     * Read 3-axis angular rate.
     *
     * @return {x, y, z} angular rate in rad/s
     * @throws IOException on bus error
     */
    public double[] gyro() throws IOException {
        byte[] b = connection.read(REG_OUTX_L_G, 6);
        double k = gyroSens() / 1000.0 * DEG_TO_RAD;
        return new double[]{le16(b, 0) * k, le16(b, 2) * k, le16(b, 4) * k};
    }
}
