package it.uhde.periph.chips.light

import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * VCNL4040 proximity sensor with ambient light sensor (Vishay) — minimal interface.
 *
 * <p>Combines a proximity sensor (12- or 16-bit output, internal 940 nm IRED at 50–200 mA),
 * a 16-bit ambient-light sensor (0.0125–0.1 lx/count) and a white channel. The I²C address
 * is fixed at 0x60; every command code selects a 16-bit register transferred low byte first.
 *
 * <p>The constructor checks ID = 0x0186, powers on the ALS (80 ms, 0.1 lx/count) and the PS
 * (16 bit, duty 1/160, 1T, 50 mA, white channel off) and waits 100 ms for the first ALS result.
 */
@CompileStatic
class Vcnl4040Minimal {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = 0x60

    /** Value of the ID register. */
    public static final int DEVICE_ID = 0x0186

    /** Interrupt source: PS dropped below PS_THDL (away). */
    public static final int SOURCE_PS_AWAY = 0x01
    /** Interrupt source: PS rose above PS_THDH (close). */
    public static final int SOURCE_PS_CLOSE = 0x02
    /** Interrupt source: ALS above ALS_THDH. */
    public static final int SOURCE_ALS_HIGH = 0x10
    /** Interrupt source: ALS below ALS_THDL. */
    public static final int SOURCE_ALS_LOW = 0x20
    /** INT_FLAG bit: the PS entered protection mode. */
    public static final int FLAG_PROTECTION = 0x40

    /** Scale for every wait in percent (default 100; unit tests set 0 to skip the sleeps). */
    public static volatile int waitPercent = 100

    protected static final int REG_ALS_CONF = 0x00
    protected static final int REG_ALS_THDH = 0x01
    protected static final int REG_ALS_THDL = 0x02
    protected static final int REG_PS_CONF12 = 0x03
    protected static final int REG_PS_CONF3_MS = 0x04
    protected static final int REG_PS_CANC = 0x05
    protected static final int REG_PS_THDL = 0x06
    protected static final int REG_PS_THDH = 0x07
    protected static final int REG_PS_DATA = 0x08
    protected static final int REG_ALS_DATA = 0x09
    protected static final int REG_WHITE_DATA = 0x0A
    protected static final int REG_INT_FLAG = 0x0B
    protected static final int REG_ID = 0x0C

    protected static final int DEFAULT_ALS_CONF = 0x0000
    protected static final int DEFAULT_PS_CONF12 = 0x0880
    protected static final int DEFAULT_PS_CONF3_MS = 0x8000
    protected static final int INIT_WAIT_MS = 100

    /** ALS integration times in ms, indexed by ALS_IT. */
    protected static final int[] ALS_IT_MS = [80, 160, 320, 640] as int[]
    /** ALS resolution in lx/count, indexed by ALS_IT. */
    private static final double[] ALS_SENSITIVITY = [0.1, 0.05, 0.025, 0.0125] as double[]

    protected final RegisterConnection connection
    protected int alsItMs = 80
    protected int psBits = 16

    /**
     * Construct the driver and run the initialization sequence: check ID = 0x0186, write
     * ALS_CONF ← 0x0000, PS_CONF1/2 ← 0x0880 and PS_CONF3/PS_MS ← 0x8000, wait 100 ms.
     *
     * @param connection I²C register connection bound to the device (0x60)
     * @throws IOException on bus error or an unexpected ID
     */
    public Vcnl4040Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection
        if (readWord(REG_ID) != DEVICE_ID) {
            throw new IOException("VCNL4040: unexpected device ID")
        }
        writeWord(REG_ALS_CONF, DEFAULT_ALS_CONF)
        writeWord(REG_PS_CONF12, DEFAULT_PS_CONF12)
        writeWord(REG_PS_CONF3_MS, DEFAULT_PS_CONF3_MS)
        sleepMs(INIT_WAIT_MS)
    }

    /**
     * ALS resolution of an integration time.
     *
     * @param milliseconds 80, 160, 320 or 640
     * @return lx per count (0.1, 0.05, 0.025 or 0.0125)
     * @throws IllegalArgumentException for an invalid integration time
     */
    public static double alsSensitivity(int milliseconds) {
        for (int i = 0; i < ALS_IT_MS.length; i++) {
            if (ALS_IT_MS[i] == milliseconds) return ALS_SENSITIVITY[i]
        }
        throw new IllegalArgumentException("milliseconds must be 80, 160, 320 or 640")
    }

    /**
     * Maximum ALS detection range of an integration time.
     *
     * @param milliseconds 80, 160, 320 or 640
     * @return 65535 counts × the sensitivity, in lx (6553.5 … 819.2)
     * @throws IllegalArgumentException for an invalid integration time
     */
    public static double alsMaxRange(int milliseconds) {
        return 65535 * alsSensitivity(milliseconds)
    }

    protected static void sleepMs(int ms) {
        long scaled = ((long) ms * waitPercent).intdiv(100)
        if (scaled <= 0) return
        try {
            Thread.sleep(scaled)
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt()
        }
    }

    protected int readWord(int cmd) throws IOException {
        byte[] b = connection.read(cmd, 2)
        return (b[0] & 0xFF) | ((b[1] & 0xFF) << 8)
    }

    protected void writeWord(int cmd, int value) throws IOException {
        connection.write(cmd, [(byte) value, (byte) (value >> 8)] as byte[])
    }

    /**
     * Read the proximity output.
     *
     * @return PS_DATA counts (0–65535, 0–4095 at 12 bit); larger = closer
     * @throws IOException on bus error
     */
    public int readProximity() throws IOException {
        return readWord(REG_PS_DATA)
    }

    /**
     * Read the ambient light.
     *
     * @return ALS_DATA × the sensitivity of the current integration time, in lx
     * @throws IOException on bus error
     */
    public double readLux() throws IOException {
        return readWord(REG_ALS_DATA) * alsSensitivity(alsItMs)
    }
}
