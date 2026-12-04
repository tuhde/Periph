package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;

/**
 * MLX90632 far-infrared thermometer (Melexis) — minimal interface.
 *
 * <p>Factory-calibrated contactless thermometer: object and sensor (ambient) temperature. Registers
 * are 16-bit big-endian words at 16-bit addresses: the connection must use a register width of 2.
 * Raw RAM words are converted with the EEPROM calibration constants (ambient: second-order
 * polynomial; object: Stefan–Boltzmann equation, three iterations).
 *
 * <p>The constructor makes no bus access. {@link #init()} waits for the EEPROM copy, reads the
 * calibration constants once and sets {@code brown_out}; the chip stays in its default continuous
 * medical/standard measurement at the EEPROM refresh rate, emissivity 1.0.
 */
public class Mlx90632Minimal {

    /** MLX90632 error: a timeout waiting for the EEPROM or a new measurement. */
    public static class Mlx90632Exception extends IOException {
        /** @param message description */
        public Mlx90632Exception(String message) { super(message); }
    }

    /** Default 7-bit I²C address (ADDR low; 0x3B with ADDR high). */
    public static final int I2C_ADDR = 0x3A;

    protected static final int EE_ID0 = 0x2405;
    protected static final int EE_PRODUCT_CODE = 0x2409;
    protected static final int EE_P_R = 0x240C;
    protected static final int EE_KA = 0x242F;
    protected static final int EE_HA = 0x2481;
    protected static final int EE_MEAS_1 = 0x24E1;
    protected static final int EE_MEAS_2 = 0x24E2;
    protected static final int EE_FIRST = 0x2400;
    protected static final int EE_LAST = 0x24FF;
    protected static final int REG_CONTROL = 0x3001;
    protected static final int REG_I2C_CMD = 0x3005;
    protected static final int REG_STATUS = 0x3FFF;
    protected static final int RAM_BASE = 0x4000;
    protected static final int CMD_RESET = 0x0006;
    protected static final int CMD_EE_UNLOCK = 0x554C;
    protected static final int STAT_NEW_DATA = 0x0001;
    protected static final int STAT_BROWN_OUT = 0x0100;
    protected static final int STAT_EEPROM_BUSY = 0x0200;
    protected static final int CTRL_MODE = 0x0006;
    protected static final int CTRL_SOC = 0x0008;
    protected static final int CTRL_MEAS = 0x01F0;
    protected static final int MEAS_EXTENDED = 0x11;
    protected static final int REFRESH_MASK = 0x0700;
    protected static final long NEW_DATA_TIMEOUT_MS = 7000;
    protected static final long EEPROM_TIMEOUT_MS = 500;
    protected static final long POLL_MS = 2;
    protected static final int ITERATIONS = 3;
    protected static final int CHUNK_WORDS = 8;

    protected final RegisterConnection connection;
    protected double emissivity = 1.0;
    protected boolean extended;
    protected double pR, pG = 1, pT, pO, ea = 1, eb, fa = 1, fb, ga, gb, ka, ha = 1, hb;

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (two register-address bytes) bound to 0x3A or 0x3B
     */
    public Mlx90632Minimal(RegisterConnection connection) {
        this.connection = connection;
    }

    /**
     * Waits {@code ms} milliseconds (overridable so tests can skip the waits).
     *
     * @param ms milliseconds
     * @throws IOException if interrupted
     */
    protected void sleep(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    protected int[] readWords(int address, int count) throws IOException {
        int[] words = new int[count];
        for (int done = 0; done < count; ) {
            int n = Math.min(CHUNK_WORDS, count - done);
            byte[] b = connection.read(address + done, 2 * n);
            for (int i = 0; i < n; i++) words[done + i] = ((b[2 * i] & 0xFF) << 8) | (b[2 * i + 1] & 0xFF);
            done += n;
        }
        return words;
    }

    protected int readWord(int address) throws IOException {
        return readWords(address, 1)[0];
    }

    protected void writeWord(int address, int value) throws IOException {
        connection.write(address, new byte[]{(byte) (value >> 8), (byte) value});
    }

    protected void waitEeprom() throws IOException {
        for (long waited = 0; ; waited++) {
            if ((readWord(REG_STATUS) & STAT_EEPROM_BUSY) == 0) return;
            if (waited >= EEPROM_TIMEOUT_MS) throw new Mlx90632Exception("MLX90632 EEPROM busy timeout");
            sleep(1);
        }
    }

    protected void initDevice() throws IOException {
        waitEeprom();
        int[] c = readWords(EE_P_R, EE_KA - EE_P_R + 1);
        pR = s32(c, 0x00, 8);
        pG = s32(c, 0x02, 20);
        pT = s32(c, 0x04, 44);
        pO = s32(c, 0x06, 8);
        ea = s32(c, 0x18, 16);
        eb = s32(c, 0x1A, 8);
        fa = s32(c, 0x1C, 46);
        fb = s32(c, 0x1E, 36);
        ga = s32(c, 0x20, 36);
        gb = (short) c[0x22] / 1024.0;
        ka = (short) c[0x23] / 1024.0;
        int[] h = readWords(EE_HA, 2);
        ha = (short) h[0] / 16384.0;
        hb = (short) h[1] / 1024.0;
        int status = readWord(REG_STATUS);
        writeWord(REG_STATUS, (status | STAT_BROWN_OUT) & ~STAT_NEW_DATA);
        extended = ((readWord(REG_CONTROL) & CTRL_MEAS) >> 4) == MEAS_EXTENDED;
    }

    private static double s32(int[] c, int offset, int shift) {
        return ((c[offset + 1] << 16) | c[offset]) / Math.pow(2, shift);
    }

    /**
     * Waits for the EEPROM, reads the calibration constants and sets {@code brown_out}.
     *
     * @throws Mlx90632Exception if the EEPROM stays busy for 500 ms
     * @throws IOException on a bus error
     */
    public synchronized void init() throws IOException {
        initDevice();
    }

    protected void waitNewData() throws IOException {
        for (long waited = 0; ; waited += POLL_MS) {
            if ((readWord(REG_STATUS) & STAT_NEW_DATA) != 0) return;
            if (waited >= NEW_DATA_TIMEOUT_MS) throw new Mlx90632Exception("MLX90632 new-data timeout");
            sleep(POLL_MS);
        }
    }

    protected int[] ram() throws IOException {
        int[] w = extended ? readWords(RAM_BASE + 51, 9) : readWords(RAM_BASE + 3, 6);
        for (int i = 0; i < w.length; i++) w[i] = (short) w[i];
        return w;
    }

    protected void clearNewDataInternal() throws IOException {
        writeWord(REG_STATUS, readWord(REG_STATUS) & ~STAT_NEW_DATA);
    }

    /** One RAM set: {@code [position, ram...]}. */
    protected int[] acquire() throws IOException {
        waitNewData();
        int position = (readWord(REG_STATUS) >> 2) & 0x1F;
        int[] ram = ram();
        clearNewDataInternal();
        int[] out = new int[ram.length + 1];
        out[0] = position;
        System.arraycopy(ram, 0, out, 1, ram.length);
        return out;
    }

    protected double[] compute(int[] set) {
        int pos = set[0];
        double ambRaw = set[3], refRaw = set[6], s, f;
        if (extended) {
            s = (set[1] - set[2] - set[4] + set[5]) / 2.0 + set[7] + set[8];
            f = fa / 2;
        } else {
            s = pos == 2 ? (set[4] + set[5]) / 2.0 : (set[1] + set[2]) / 2.0;
            f = fa;
        }
        double vrTa = refRaw + gb * (ambRaw / 12);
        double amb = ((ambRaw / 12) / vrTa) * 524288;
        double d = amb - pR;
        double ambientC = pO + d / pG + pT * d * d;
        double vrTo = refRaw + ka * (ambRaw / 12);
        double sto = ((s / 12) / vrTo) * 524288;
        double taDut = (amb - eb) / ea + 25;
        double taK4 = Math.pow(taDut + 273.15, 4);
        double to = 25;
        for (int i = 0; i < ITERATIONS; i++) {
            double alpha = emissivity * f * ha * (1 + ga * (to - 25) + fb * (taDut - 25));
            to = Math.sqrt(Math.sqrt(sto / alpha + taK4)) - 273.15 - hb;
        }
        return new double[]{to, ambientC};
    }

    /**
     * Reads the object and ambient temperature: waits for {@code new_data}, reads
     * {@code cycle_position} and the RAM words, clears {@code new_data} and converts.
     *
     * @return {objectC, ambientC} in °C
     * @throws Mlx90632Exception if no new data arrives within 7 s
     * @throws IOException on a bus error
     */
    public synchronized double[] read() throws IOException {
        return compute(acquire());
    }
}
