package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.RegisterConnection;

import java.io.IOException;
import java.util.Arrays;

/**
 * MLX90640 32 × 24 far-infrared thermal array (Melexis) — minimal interface.
 *
 * <p>Factory-calibrated 768-pixel thermal camera. The chip measures two chess-pattern subpages
 * alternately; the driver reads the raw RAM words and computes every pixel temperature from the
 * EEPROM calibration data (datasheet section 11). Registers are 16-bit big-endian words at 16-bit
 * addresses: the connection must use a register width of 2.
 *
 * <p>The calculation is a port of the Melexis reference library mlx90640-library
 * (https://github.com/melexis/mlx90640-library, Apache License 2.0, functions/MLX90640_API.c at
 * commit f6be7ca), checked against the worked example of datasheet section 11.2. Where the two
 * differ the driver follows the datasheet formulas: emissivity before the gradient (TGC)
 * compensation, the compensation pixel chosen by the pixel pattern, and the range-specific
 * recalculation only outside 0 °C…CT3. The 832 EEPROM words are cached and the per-pixel
 * parameters derived from them on the fly.
 *
 * <p>The constructor makes no bus access. {@link #init()} waits the start-up time (80 ms plus one
 * refresh period) and reads the EEPROM; the chip stays at its EEPROM defaults (chess pattern, 2 Hz
 * per subpage, 18-bit ADC); emissivity 1.0, reflected temperature Ta − 8 °C.
 */
public class Mlx90640Minimal {

    /** MLX90640 error: no subpage within three refresh periods. */
    public static class Mlx90640Exception extends IOException {
        /** @param message description */
        public Mlx90640Exception(String message) { super(message); }
    }

    /** Default 7-bit I²C address (programmable in EEPROM 0x240F). */
    public static final int I2C_ADDR = 0x33;
    /** Pixels in a frame (24 rows × 32 columns). */
    public static final int PIXELS = 768;
    /** RAM words (pixels plus auxiliary data). */
    public static final int RAM_WORDS = 832;

    protected static final int RAM_BASE = 0x0400;
    protected static final int EE_BASE = 0x2400;
    protected static final int EE_LAST = 0x273F;
    protected static final int EE_WORDS = 832;
    protected static final int EE_I2C_ADDRESS = 0x240F;
    protected static final int REG_STATUS = 0x8000;
    protected static final int REG_CONTROL1 = 0x800D;
    protected static final int STAT_START = 0x0020;
    protected static final int STAT_NEW_DATA = 0x0008;
    protected static final int STAT_SUBPAGE = 0x0007;
    protected static final int CTRL_CHESS = 0x1000;
    protected static final int CTRL_RES_MASK = 0x0C00;
    protected static final int CTRL_RATE_MASK = 0x0380;
    protected static final int CTRL_SELECT_MASK = 0x0070;
    protected static final int CTRL_REPEAT = 0x0008;
    protected static final int CTRL_SUBPAGES = 0x0001;
    protected static final int ROWS = 24;
    protected static final int COLUMNS = 32;
    protected static final int CHUNK_WORDS = 32;
    protected static final long POLL_MS = 5;
    protected static final long STARTUP_MS = 80;
    protected static final long EEPROM_WRITE_MS = 5;
    protected static final double TA_SHIFT = 8;

    protected final RegisterConnection connection;
    protected double emissivity = 1.0;
    /** Reflected temperature in °C, or null for Ta − 8 °C. */
    protected Double tr;
    protected boolean correct;
    protected double[] frame;
    protected int[] ee = new int[EE_WORDS];

    protected double kVdd, vdd25, kvPtat, ktPtat, vPtat25, alphaPtat, gainEe, tgc, ksTa;
    protected int resEe;
    protected double[] ct = new double[4], ksTo = new double[4], alphaCorr = new double[4];
    protected double[] alphaCp = new double[2], offsetCp = new double[2];
    protected double ktaCp, kvCp;
    protected boolean calChess;
    protected double[] ilChess = new double[3];
    protected int[] occRow = new int[ROWS], occCol = new int[COLUMNS], accRow = new int[ROWS], accCol = new int[COLUMNS];
    protected int[] occScales = new int[3], accScales = new int[3];
    protected double offsetRef, alphaRef, alphaDiv, ktaScale1, ktaScale2, kvScale;
    protected double[] ktaRc = new double[4], kvT = new double[4];

    /**
     * Creates the driver; no bus access.
     *
     * @param connection register connection (two register-address bytes), default address 0x33
     */
    public Mlx90640Minimal(RegisterConnection connection) {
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

    /** Two's complement of the low {@code bits} bits of {@code value}. */
    protected static int sbits(int value, int bits) {
        int v = value & ((1 << bits) - 1);
        return v >= 1 << (bits - 1) ? v - (1 << bits) : v;
    }

    private static double root4(double x) {
        return x >= 0 ? Math.sqrt(Math.sqrt(x)) : Double.NaN;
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

    protected long periodMs() throws IOException {
        return 2000L >> ((readWord(REG_CONTROL1) & CTRL_RATE_MASK) >> 7);
    }

    /**
     * Waits the start-up time (80 ms plus one refresh period), reads the whole EEPROM (832 words)
     * and restores the calibration parameters.
     *
     * @throws IOException on a bus error
     */
    public synchronized void init() throws IOException {
        sleep(STARTUP_MS + periodMs());
        ee = readWords(EE_BASE, EE_WORDS);
        extract();
    }

    /** Restores the common calibration parameters (datasheet 11.1). */
    protected void extract() {
        kVdd = sbits(ee[0x33] >> 8, 8) * 32;
        vdd25 = ((ee[0x33] & 0xFF) - 256) * 32 - 8192;
        kvPtat = sbits(ee[0x32] >> 10, 6) / 4096.0;
        ktPtat = sbits(ee[0x32], 10) / 8.0;
        vPtat25 = (short) ee[0x31];
        alphaPtat = (ee[0x10] >> 12) / 4.0 + 8;
        gainEe = (short) ee[0x30];
        tgc = sbits(ee[0x3C], 8) / 32.0;
        resEe = (ee[0x38] >> 12) & 0x3;
        ksTa = sbits(ee[0x3C] >> 8, 8) / 8192.0;
        double step = ((ee[0x3F] >> 12) & 0x3) * 10;
        double ct3 = ((ee[0x3F] >> 4) & 0xF) * step;
        double ct4 = ct3 + ((ee[0x3F] >> 8) & 0xF) * step;
        ct = new double[]{-40, 0, ct3, ct4};
        double scale = Math.pow(2, (ee[0x3F] & 0xF) + 8);
        ksTo = new double[]{sbits(ee[0x3D], 8) / scale, sbits(ee[0x3D] >> 8, 8) / scale,
                sbits(ee[0x3E], 8) / scale, sbits(ee[0x3E] >> 8, 8) / scale};
        alphaCorr = new double[]{1 / (1 + ksTo[0] * 40), 1, 1 + ksTo[1] * ct3,
                (1 + ksTo[1] * ct3) * (1 + ksTo[2] * (ct4 - ct3))};
        double a0 = sbits(ee[0x39], 10) / Math.pow(2, (ee[0x20] >> 12) + 27);
        alphaCp = new double[]{a0, a0 * (1 + sbits(ee[0x39] >> 10, 6) / 128.0)};
        double off0 = sbits(ee[0x3A], 10);
        offsetCp = new double[]{off0, off0 + sbits(ee[0x3A] >> 10, 6)};
        int kta1 = ((ee[0x38] >> 4) & 0xF) + 8;
        int kvs = (ee[0x38] >> 8) & 0xF;
        ktaCp = sbits(ee[0x3B], 8) / Math.pow(2, kta1);
        kvCp = sbits(ee[0x3B] >> 8, 8) / Math.pow(2, kvs);
        calChess = (ee[0x0A] & 0x0800) == 0;
        ilChess = new double[]{sbits(ee[0x35], 6) / 16.0, sbits(ee[0x35] >> 6, 5) / 2.0, sbits(ee[0x35] >> 11, 5) / 8.0};
        for (int i = 0; i < ROWS; i++) {
            occRow[i] = sbits(ee[0x12 + (i >> 2)] >> (4 * (i % 4)), 4);
            accRow[i] = sbits(ee[0x22 + (i >> 2)] >> (4 * (i % 4)), 4);
        }
        for (int j = 0; j < COLUMNS; j++) {
            occCol[j] = sbits(ee[0x18 + (j >> 2)] >> (4 * (j % 4)), 4);
            accCol[j] = sbits(ee[0x28 + (j >> 2)] >> (4 * (j % 4)), 4);
        }
        occScales = new int[]{(ee[0x10] >> 8) & 0xF, (ee[0x10] >> 4) & 0xF, ee[0x10] & 0xF};
        accScales = new int[]{(ee[0x20] >> 8) & 0xF, (ee[0x20] >> 4) & 0xF, ee[0x20] & 0xF};
        offsetRef = (short) ee[0x11];
        alphaRef = ee[0x21];
        alphaDiv = Math.pow(2, (ee[0x20] >> 12) + 30);
        ktaRc = new double[]{sbits(ee[0x36] >> 8, 8), sbits(ee[0x37] >> 8, 8), sbits(ee[0x36], 8), sbits(ee[0x37], 8)};
        ktaScale1 = Math.pow(2, kta1);
        ktaScale2 = Math.pow(2, ee[0x38] & 0xF);
        kvT = new double[]{sbits(ee[0x34] >> 12, 4), sbits(ee[0x34] >> 4, 4), sbits(ee[0x34] >> 8, 4), sbits(ee[0x34], 4)};
        kvScale = Math.pow(2, kvs);
    }

    /** Offset, alpha, Kta and Kv of pixel index {@code p} (datasheet 11.1.3–11.1.6). */
    protected double[] pixelParams(int p) {
        int w = ee[0x40 + p];
        int i = p / COLUMNS, j = p % COLUMNS;
        double offset = offsetRef + occRow[i] * Math.pow(2, occScales[0]) + occCol[j] * Math.pow(2, occScales[1])
                + sbits(w >> 10, 6) * Math.pow(2, occScales[2]);
        double alpha = (alphaRef + accRow[i] * Math.pow(2, accScales[0]) + accCol[j] * Math.pow(2, accScales[1])
                + sbits(w >> 4, 6) * Math.pow(2, accScales[2])) / alphaDiv;
        int split = 2 * (i % 2) + (j % 2);
        double kta = (ktaRc[split] + sbits(w >> 1, 3) * ktaScale2) / ktaScale1;
        double kv = kvT[split] / kvScale;
        return new double[]{offset, alpha, kta, kv};
    }

    protected int waitNewData() throws IOException {
        long timeout = 3 * periodMs() + 100;
        for (long waited = 0; ; waited += POLL_MS) {
            int status = readWord(REG_STATUS);
            if ((status & STAT_NEW_DATA) != 0) return status;
            if (waited >= timeout) throw new Mlx90640Exception("MLX90640 new-data timeout");
            sleep(POLL_MS);
        }
    }

    protected void clearNewData() throws IOException {
        writeWord(REG_STATUS, readWord(REG_STATUS) & ~(STAT_NEW_DATA | STAT_START) & 0xFFFF);
    }

    protected int[] readRam() throws IOException {
        int[] ram = readWords(RAM_BASE, RAM_WORDS);
        for (int i = 0; i < ram.length; i++) ram[i] = (short) ram[i];
        return ram;
    }

    /** Waits for a subpage, reads RAM and control register 1, clears new_data: {@code {subpage, control}}. */
    protected int[] acquire(int[][] ramOut) throws IOException {
        int status = waitNewData();
        ramOut[0] = readRam();
        clearNewData();
        int control = readWord(REG_CONTROL1);
        return new int[]{status & STAT_SUBPAGE, control};
    }

    /** {@code {vdd, ta}} from the auxiliary RAM words. */
    protected double[] vddTa(int[] ram, int control) {
        double resCorr = Math.pow(2, resEe) / Math.pow(2, (control & CTRL_RES_MASK) >> 10);
        double vdd = (resCorr * ram[810] - vdd25) / kVdd + 3.3;
        double ptat = ram[800];
        double ptatArt = (ptat / (ptat * alphaPtat + ram[768])) * 262144;
        double ta = (ptatArt / (1 + kvPtat * (vdd - 3.3)) - vPtat25) / ktPtat + 25;
        return new double[]{vdd, ta};
    }

    /** Computes To of the pixels measured in {@code subpage} into {@code out} (datasheet 11.2.2); returns Ta. */
    protected double compute(int subpage, int[] ram, int control, double[] out) {
        double[] vt = vddTa(ram, control);
        double ta = vt[1], dta = ta - 25, dvdd = vt[0] - 3.3;
        double gain = gainEe / ram[778];
        boolean chess = (control & CTRL_CHESS) != 0;
        boolean sameMode = chess == calChess;
        double cpScale = (1 + ktaCp * dta) * (1 + kvCp * dvdd);
        double[] cp = {ram[776] * gain - offsetCp[0] * cpScale,
                ram[808] * gain - (offsetCp[1] + (sameMode ? 0 : ilChess[0])) * cpScale};
        double trc = tr == null ? ta - TA_SHIFT : tr;
        double ta4 = Math.pow(ta + 273.15, 4), tr4 = Math.pow(trc + 273.15, 4);
        double taTr = tr4 - (tr4 - ta4) / emissivity;
        double ks = 1 + ksTa * dta;
        double ks2 = ksTo[1];
        for (int p = 0; p < PIXELS; p++) {
            int il = (p / COLUMNS) % 2;
            int pattern = chess ? il ^ (p % 2) : il;
            if (pattern != subpage) continue;
            if (ee[0x40 + p] == 0) {
                out[p] = Double.NaN;
                continue;
            }
            double[] pp = pixelParams(p);
            double ir = ram[p] * gain - pp[0] * (1 + pp[2] * dta) * (1 + pp[3] * dvdd);
            if (!sameMode) {
                int conv = ((p + 2) / 4 - (p + 3) / 4 + (p + 1) / 4 - p / 4) * (1 - 2 * il);
                ir += ilChess[2] * (2 * il - 1) - ilChess[1] * conv;
            }
            ir = ir / emissivity - tgc * cp[pattern];
            double a = (pp[1] - tgc * alphaCp[pattern]) * ks;
            double sx = ks2 * root4(a * a * a * ir + a * a * a * a * taTr);
            double to = root4(ir / (a * (1 - ks2 * 273.15) + sx) + taTr) - 273.15;
            if (to < 0 || to >= ct[2]) {
                int r = to < 0 ? 0 : (to < ct[3] ? 2 : 3);
                to = root4(ir / (a * alphaCorr[r] * (1 + ksTo[r] * (to - ct[r]))) + taTr) - 273.15;
            }
            out[p] = to;
        }
        return ta;
    }

    protected boolean isBad(int p) {
        int w = ee[0x40 + p];
        return w == 0 || (w & 1) == 1;
    }

    protected double[] correctFrame(double[] in) {
        double[] fixed = in.clone();
        int[][] dirs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (int p = 0; p < PIXELS; p++) {
            if (!isBad(p)) continue;
            int i = p / COLUMNS, j = p % COLUMNS, n = 0;
            double sum = 0;
            for (int[] d : dirs) {
                int r = i + d[0], c = j + d[1];
                if (r < 0 || r >= ROWS || c < 0 || c >= COLUMNS) continue;
                int q = r * COLUMNS + c;
                if (isBad(q) || Double.isNaN(in[q])) continue;
                sum += in[q];
                n++;
            }
            fixed[p] = n > 0 ? sum / n : Double.NaN;
        }
        return fixed;
    }

    /**
     * Reads a complete thermal image: waits for two subpages (clearing new_data after each) and
     * computes every pixel.
     *
     * @return 768 temperatures in °C, row-major (24 rows × 32 columns); failed pixels (EEPROM word
     *         0x0000) are NaN
     * @throws Mlx90640Exception if no subpage arrives within three refresh periods
     * @throws IOException       on a bus error
     */
    public synchronized double[] readFrame() throws IOException {
        double[] out = new double[PIXELS];
        Arrays.fill(out, Double.NaN);
        int[][] ram = new int[1][];
        for (int k = 0; k < 2; k++) {
            int[] sc = acquire(ram);
            compute(sc[0], ram[0], sc[1], out);
        }
        if (correct) out = correctFrame(out);
        frame = out;
        return out.clone();
    }

    /**
     * Reads the ambient (sensor) temperature from a new subpage.
     *
     * @return Ta in °C
     * @throws Mlx90640Exception if no subpage arrives within three refresh periods
     * @throws IOException       on a bus error
     */
    public synchronized double readAmbient() throws IOException {
        int[][] ram = new int[1][];
        int[] sc = acquire(ram);
        return vddTa(ram[0], sc[1])[1];
    }
}
