package it.uhde.periph.chips.gyroscope

import groovy.transform.CompileStatic


import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * ITG3200 three-axis MEMS gyroscope (InvenSense) — minimal interface.
 *
 * <p>Three 16-bit ADCs, fixed full-scale range of ±2000&nbsp;°/s (14.375&nbsp;LSB per °/s),
 * programmable low-pass filter and sample rate, die temperature, selectable clock source and a
 * data-ready / PLL-ready interrupt. Address {@code 0x68} ({@code AD0} = 0) or {@code 0x69}.
 *
 * <p>The constructor writes the working configuration: {@code DLPF_FS} = 0x18 (±2000&nbsp;°/s,
 * 256&nbsp;Hz, 8&nbsp;kHz internal rate), {@code SMPLRT_DIV} = 7 (1&nbsp;kHz output rate) and
 * {@code PWR_MGM} = 0x01 (PLL on the X gyro). Wait at least 20&nbsp;ms after power-on first.
 */
@CompileStatic
class ITG3200Minimal {

    /** Default 7-bit I²C address ({@code AD0} = GND). The other valid address is 0x69. */
    public static final int DEFAULT_ADDRESS = 0x68;

    protected static final int REG_WHO_AM_I    = 0x00;
    protected static final int REG_SMPLRT_DIV  = 0x15;
    protected static final int REG_DLPF_FS     = 0x16;
    protected static final int REG_INT_CFG     = 0x17;
    protected static final int REG_INT_STATUS  = 0x1A;
    protected static final int REG_TEMP_OUT_H  = 0x1B;
    protected static final int REG_GYRO_XOUT_H = 0x1D;
    protected static final int REG_PWR_MGM     = 0x3E;

    protected static final int FS_SEL = 0x18;      // ±2000 °/s, must always be written
    protected static final int PWR_PLL_X = 0x01;
    protected static final int DEFAULT_DIV = 7;    // 1 kHz output rate at the 8 kHz internal rate
    protected static final double SENSITIVITY = 14.375; // LSB per °/s

    protected final RegisterConnection connection;
    protected final double[] zeroOffset = new double[3];
    protected int dlpfCode;
    protected int div = DEFAULT_DIV;
    protected int intCfg;
    protected int pwr = PWR_PLL_X;

    /**
     * Construct the driver and write the default configuration.
     *
     * @param connection configured I²C connection pointing at the device (0x68 or 0x69)
     * @throws IOException on bus error
     */
    public ITG3200Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection;
        applyDefaults();
    }

    /**
     * Write the defaults and wait for the PLL.
     *
     * @throws IOException on bus error
     */
    protected void applyDefaults() throws IOException {
        dlpfCode = 0;
        div = DEFAULT_DIV;
        intCfg = 0;
        pwr = PWR_PLL_X;
        writeReg(REG_DLPF_FS, FS_SEL + dlpfCode);
        writeReg(REG_SMPLRT_DIV, div);
        writeReg(REG_PWR_MGM, pwr);
        sleepMs(1); // PLL settling
    }

    protected void writeReg(int reg, int value) throws IOException {
        connection.write(reg, [(byte) value] as byte[]);
    }

    protected int readReg(int reg) throws IOException {
        return connection.read(reg, 1)[0] & 0xFF;
    }

    /**
     * Read consecutive big-endian signed 16-bit words.
     *
     * @param reg   first register
     * @param words number of words
     * @return signed counts
     * @throws IOException on bus error
     */
    protected int[] readCounts(int reg, int words) throws IOException {
        byte[] b = connection.read(reg, words * 2);
        int[] out = new int[words];
        for (int i = 0; i < words; i++) out[i] = (int) (short) (((b[2 * i] & 0xFF) << 8) | (b[2 * i + 1] & 0xFF));
        return out;
    }

    protected static void sleepMs(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Read the angular rates of all three axes in one 6-byte burst.
     *
     * @return {@code {x, y, z}} in °/s, minus the software zero-rate zeroOffset
     * @throws IOException on bus error
     */
    public double[] readGyro() throws IOException {
        int[] c = readCounts(REG_GYRO_XOUT_H, 3);
        return [c[0] / SENSITIVITY - zeroOffset[0], c[1] / SENSITIVITY - zeroOffset[1], c[2] / SENSITIVITY - zeroOffset[2]] as double[]
    }
}
