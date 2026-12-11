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
 *
 * <p>The VCNL4040 shares its register protocol with the VCNL4200 and reuses that driver
 * ({@link Vcnl4200Minimal}) with its own register addresses, value tables and defaults.
 */
@CompileStatic
class Vcnl4040Minimal extends Vcnl4200Minimal {

    /** 7-bit I²C address (fixed). */
    public static final int DEFAULT_ADDRESS = 0x60

    /** Value of the ID register. */
    public static final int DEVICE_ID = 0x0186

    /** INT_FLAG bit: the PS entered protection mode. */
    public static final int FLAG_PROTECTION = 0x40

    private static final int[] ALS_IT_MS = [80, 160, 320, 640] as int[]
    private static final double[] ALS_SENSITIVITY = [0.1, 0.05, 0.025, 0.0125] as double[]

    /** VCNL4040 parameters: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA. */
    static final Chip CHIP = new Chip("VCNL4040", 0x0B, 0x0C, DEVICE_ID, 0xFFFF,
            0x0000, 0x0880, 0x8000,
            ALS_IT_MS, ALS_SENSITIVITY, [40, 80, 160, 320] as int[], [1d, 1.5d, 2d, 2.5d, 3d, 3.5d, 4d, 8d] as double[],
            0x4000, 100, 20,
            "milliseconds must be 80, 160, 320 or 640", "ratio must be 40, 80, 160 or 320",
            "t must be 1, 1.5, 2, 2.5, 3, 3.5, 4 or 8")

    /**
     * Construct the driver and run the initialization sequence: check ID = 0x0186, write
     * ALS_CONF ← 0x0000, PS_CONF1/2 ← 0x0880 and PS_CONF3/PS_MS ← 0x8000, wait 100 ms.
     *
     * @param connection I²C register connection bound to the device (0x60)
     * @throws IOException on bus error or an unexpected ID
     */
    public Vcnl4040Minimal(RegisterConnection connection) throws IOException {
        super(connection)
    }

    @Override
    protected Chip chip() {
        return CHIP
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
}
