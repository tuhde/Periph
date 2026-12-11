package it.uhde.periph.chips.light

import groovy.transform.CompileStatic

import it.uhde.periph.connection.RegisterConnection

import java.io.IOException

/**
 * VCNL4200 long-distance proximity and ambient light sensor (Vishay) — minimal interface.
 *
 * <p>Combines a long-distance proximity sensor (12- or 16-bit output, external 940 nm IRED on
 * the 50–200 mA current sink), a 16-bit ambient-light sensor (0.003–0.024 lx/count) and a
 * white channel. The I²C address
 * is fixed at 0x51; every command code selects a 16-bit register transferred low byte first.
 *
 * <p>The constructor checks ID = 0x1058 (mask 0xF0FF), powers on the ALS (50 ms, 0.024 lx/count)
 * and the PS (16 bit, duty 1/160, 1T, 50 mA) and waits 60 ms for the first ALS result.
 */
@CompileStatic
class Vcnl4200Minimal {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = 0x51

    /** Value of the ID register after {@link #DEVICE_ID_MASK}. */
    public static final int DEVICE_ID = 0x1058
    /** Mask applied to the ID register before the check (drops the version code). */
    public static final int DEVICE_ID_MASK = 0xF0FF

    /** Interrupt source: PS dropped below PS_THDL (away). */
    public static final int SOURCE_PS_AWAY = 0x01
    /** Interrupt source: PS rose above PS_THDH (close). */
    public static final int SOURCE_PS_CLOSE = 0x02
    /** Interrupt source: ALS above ALS_THDH. */
    public static final int SOURCE_ALS_HIGH = 0x10
    /** Interrupt source: ALS below ALS_THDL. */
    public static final int SOURCE_ALS_LOW = 0x20
    /** INT_FLAG bit: the PS entered sunlight protection. */
    public static final int FLAG_SUNLIGHT_PROTECT = 0x40
    /** INT_FLAG bit: the PS code saturated. */
    public static final int FLAG_PS_SATURATED = 0x80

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


    /** ALS integration times in ms, indexed by ALS_IT. */
    protected static final int[] ALS_IT_MS = [50, 100, 200, 400] as int[]
    /** ALS resolution in lx/count, indexed by ALS_IT. */
    private static final double[] ALS_SENSITIVITY = [0.024d, 0.012d, 0.006d, 0.003d] as double[]
    /** ALS detection range in lx (datasheet), indexed by ALS_IT. */
    private static final double[] ALS_MAX_RANGE = [1573d, 786d, 393d, 197d] as double[]

    /**
     * Per-chip register addresses, value tables and defaults. The VCNL4040 classes, which
     * reuse this driver, override {@link #chip()} with their own.
     */
    protected static final class Chip {
        final String name
        final int regIntFlag, regId, deviceId, deviceIdMask
        final int defaultAlsConf, defaultPsConf12, defaultPsConf3Ms
        final int[] alsItMs
        final double[] alsSensitivity
        final int[] psDuty
        final double[] psIt
        final int psMs, initWaitMs, triggerWaitMs
        final String alsItMessage, psDutyMessage, psItMessage

        Chip(String name, int regIntFlag, int regId, int deviceId, int deviceIdMask,
             int defaultAlsConf, int defaultPsConf12, int defaultPsConf3Ms,
             int[] alsItMs, double[] alsSensitivity, int[] psDuty, double[] psIt,
             int psMs, int initWaitMs, int triggerWaitMs,
             String alsItMessage, String psDutyMessage, String psItMessage) {
            this.name = name
            this.regIntFlag = regIntFlag
            this.regId = regId
            this.deviceId = deviceId
            this.deviceIdMask = deviceIdMask
            this.defaultAlsConf = defaultAlsConf
            this.defaultPsConf12 = defaultPsConf12
            this.defaultPsConf3Ms = defaultPsConf3Ms
            this.alsItMs = alsItMs
            this.alsSensitivity = alsSensitivity
            this.psDuty = psDuty
            this.psIt = psIt
            this.psMs = psMs
            this.initWaitMs = initWaitMs
            this.triggerWaitMs = triggerWaitMs
            this.alsItMessage = alsItMessage
            this.psDutyMessage = psDutyMessage
            this.psItMessage = psItMessage
        }

        double sensitivity(int milliseconds) {
            for (int i = 0; i < alsItMs.length; i++) {
                if (alsItMs[i] == milliseconds) return alsSensitivity[i]
            }
            throw new IllegalArgumentException(alsItMessage)
        }
    }

    /** VCNL4200 parameters: ALS 50 ms on (reserved high byte 0x01); PS duty 1/160, 1T, on, 16 bit; 50 mA. */
    static final Chip CHIP = new Chip("VCNL4200", 0x0D, 0x0E, DEVICE_ID, DEVICE_ID_MASK,
            0x0100, 0x0800, 0x0000,
            ALS_IT_MS, ALS_SENSITIVITY, [160, 320, 640, 1280] as int[], [1d, 1.5d, 2d, 4d, 8d, 9d] as double[],
            0x2000, 60, 30,
            "milliseconds must be 50, 100, 200 or 400", "ratio must be 160, 320, 640 or 1280",
            "t must be 1, 1.5, 2, 4, 8 or 9")

    /**
     * The chip's parameters; called from the constructor, so overrides return a constant.
     *
     * @return the parameters of this chip
     */
    protected Chip chip() {
        return CHIP
    }

    protected final RegisterConnection connection
    protected int alsItMs
    protected int psBits = 16

    /**
     * Construct the driver and run the initialization sequence: check ID &amp; 0xF0FF = 0x1058,
     * write ALS_CONF ← 0x0100, PS_CONF1/2 ← 0x0800 and PS_CONF3/PS_MS ← 0x0000, wait 60 ms.
     *
     * @param connection I²C register connection bound to the device (0x51)
     * @throws IOException on bus error or an unexpected ID
     */
    public Vcnl4200Minimal(RegisterConnection connection) throws IOException {
        this.connection = connection
        Chip c = chip()
        this.alsItMs = c.alsItMs[0]
        if ((readWord(c.regId) & c.deviceIdMask) != c.deviceId) {
            throw new IOException(c.name + ": unexpected device ID")
        }
        writeWord(REG_ALS_CONF, c.defaultAlsConf)
        writeWord(REG_PS_CONF12, c.defaultPsConf12)
        writeWord(REG_PS_CONF3_MS, c.defaultPsConf3Ms)
        sleepMs(c.initWaitMs)
    }

    /**
     * ALS resolution of an integration time.
     *
     * @param milliseconds 50, 100, 200 or 400
     * @return lx per count (0.024, 0.012, 0.006 or 0.003)
     * @throws IllegalArgumentException for an invalid integration time
     */
    public static double alsSensitivity(int milliseconds) {
        for (int i = 0; i < ALS_IT_MS.length; i++) {
            if (ALS_IT_MS[i] == milliseconds) return ALS_SENSITIVITY[i]
        }
        throw new IllegalArgumentException("milliseconds must be 50, 100, 200 or 400")
    }

    /**
     * Maximum ALS detection range of an integration time.
     *
     * @param milliseconds 50, 100, 200 or 400
     * @return the datasheet range in lx (1573, 786, 393 or 197)
     * @throws IllegalArgumentException for an invalid integration time
     */
    public static double alsMaxRange(int milliseconds) {
        for (int i = 0; i < ALS_IT_MS.length; i++) {
            if (ALS_IT_MS[i] == milliseconds) return ALS_MAX_RANGE[i]
        }
        throw new IllegalArgumentException("milliseconds must be 50, 100, 200 or 400")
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
        return readWord(REG_ALS_DATA) * chip().sensitivity(alsItMs)
    }
}
