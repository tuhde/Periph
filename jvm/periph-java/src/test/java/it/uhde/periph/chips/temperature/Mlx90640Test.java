package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The EEPROM holds the calibration words of datasheet Table 12 and every pixel word of pixel
 * (12, 16); the RAM holds the input data of Table 11. The datasheet prints To = 80.36 °C for pixel
 * (12, 16), but that number uses pix_OS_CP_SP1 = 21.63, an arithmetic slip (its formula gives
 * 25.78); with the pixel's own subpage-0 compensation pixel the same steps give 80.153 °C.
 */
class Mlx90640Test {

    static final int[] CAL = {0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
            0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
            0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
            0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
            0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
            0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889};
    static final int PIXEL_WORD = 0x08A0, FAILED = 5, OUTLIER = 100, EXAMPLE = 11 * 32 + 15;
    static final double EXAMPLE_TO = 80.153;

    /** MLX90640 model: clearing new_data makes the other subpage available. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = new HashMap<>();
        final List<int[]> writes = new ArrayList<>();
        boolean autoNewData = true;
        int maxRead;

        WordMock() {
            setAddressWidth(2);
            int[][] w = {{0x240C, 0x1901}, {0x240F, 0xBE33}, {0x800D, 0x1901}, {0x8000, 0x0008},
                    {0x0700, 0x4BF2}, {0x0708, 0xFFCA}, {0x070A, 0x1881}, {0x0720, 0x06AF}, {0x0728, 0xFFC8}, {0x072A, 0xCCC5}};
            for (int i = 0; i < CAL.length; i++) words.put(0x2410 + i, CAL[i]);
            for (int p = 0; p < 768; p++) { words.put(0x2440 + p, PIXEL_WORD); words.put(0x0400 + p, 609); }
            words.put(0x2440 + FAILED, 0);
            words.put(0x2440 + OUTLIER, PIXEL_WORD | 1);
            for (int[] e : w) words.put(e[0], e[1]);
        }

        int w(int a) { return words.getOrDefault(a, 0); }

        int[] ram() {
            int[] r = new int[832];
            for (int i = 0; i < 832; i++) r[i] = (short) w(0x0400 + i);
            return r;
        }

        @Override
        public void write(byte[] d) throws IOException {
            if (d.length != 4) return;
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
            int v = ((d[2] & 0xFF) << 8) | (d[3] & 0xFF);
            writes.add(new int[]{reg, v});
            if (reg == 0x8000) {
                int old = w(0x8000);
                if ((v & 8) == 0 && (old & 8) != 0) words.put(0x8000, ((old ^ 1) & 7) | (autoNewData ? 8 : 0));
                return;
            }
            words.put(reg, v);
        }

        @Override
        public byte[] writeRead(byte[] d, int n) {
            maxRead = Math.max(maxRead, n);
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
            byte[] out = new byte[n];
            for (int i = 0; i < n / 2; i++) {
                int v = w(reg + i);
                out[2 * i] = (byte) (v >> 8);
                out[2 * i + 1] = (byte) v;
            }
            return out;
        }

        int[] last() { return writes.get(writes.size() - 1); }
    }

    static Mlx90640Full full(WordMock c) throws IOException {
        Mlx90640Full f = new Mlx90640Full(c) { @Override protected void sleep(long ms) {} };
        f.init();
        return f;
    }

    static long valid(double[] v) {
        long n = 0;
        for (double t : v) if (!Double.isNaN(t)) n++;
        return n;
    }

    @Test
    void calibrationAndWorkedExample() throws IOException {
        WordMock c = new WordMock();
        Mlx90640Minimal m = new Mlx90640Minimal(c) { @Override protected void sleep(long ms) {} };
        assertEquals(0, c.maxRead);
        m.init();
        assertTrue(c.maxRead <= 64 && c.writes.isEmpty());
        double[] vt = m.vddTa(c.ram(), 0x1901);
        assertEquals(3.3186237, vt[0], 1e-6);
        assertEquals(39.184, vt[1], 1e-3);
        assertEquals(-3168, m.kVdd);
        assertEquals(-13056, m.vdd25);
        assertEquals(42.25, m.ktPtat);
        assertEquals(12273, m.vPtat25);
        assertEquals(9, m.alphaPtat);
        double[] pp = m.pixelParams(EXAMPLE);
        assertEquals(-75, pp[0]);
        assertEquals(1.26223312690854e-07, pp[1], 1e-15);
        assertEquals(0.005126953125, pp[2]);
        assertEquals(0.5, pp[3]);
        assertEquals(6383, m.gainEe);
        assertEquals(1, m.tgc);
        assertEquals(-0.001953125, m.ksTa);
        assertEquals(2, m.resEe);
        assertArrayEquals(new double[]{-40, 0, 160, 320}, m.ct);
        assertEquals(-0.00080108642578125, m.ksTo[1], 1e-12);
        assertArrayEquals(new double[]{-75, -77}, m.offsetCp);
        assertEquals(4.07453626394272e-09, m.alphaCp[0], 1e-18);
        assertEquals(3.85171006200835e-09, m.alphaCp[1], 1e-18);
        assertEquals(0.00457763671875, m.ktaCp);
        assertEquals(0.5, m.kvCp);
        assertArrayEquals(new double[]{1.25, 3, 0.125}, m.ilChess);
        assertTrue(m.calChess);

        double[] frame = m.readFrame();
        assertEquals(768, frame.length);
        assertEquals(EXAMPLE_TO, frame[EXAMPLE], 0.01);
        assertTrue(Double.isNaN(frame[FAILED]));
        assertEquals(767, valid(frame));
        assertEquals(2, c.writes.stream().filter(x -> x[0] == 0x8000 && (x[1] & 8) == 0).count());
        assertTrue(c.maxRead <= 64);
        assertEquals(39.184, m.readAmbient(), 1e-3);
        c.autoNewData = false;
        c.words.put(0x8000, 0);
        assertThrows(Mlx90640Minimal.Mlx90640Exception.class, m::readFrame);
    }

    @Test
    void subpagesPixelRaw() throws IOException {
        WordMock c = new WordMock();
        Mlx90640Full f = full(c);
        Mlx90640Full.Subpage s = f.readSubpage();
        assertEquals(0, s.subpage);
        assertTrue(Double.isNaN(s.values[EXAMPLE - 1]));
        assertEquals(EXAMPLE_TO, s.values[EXAMPLE], 0.01);
        s = f.readSubpage();
        assertEquals(1, s.subpage);
        assertFalse(Double.isNaN(s.values[EXAMPLE - 1]));
        assertTrue(Double.isNaN(s.values[EXAMPLE]));
        assertEquals(EXAMPLE_TO, f.readPixel(11, 15), 0.01);
        assertThrows(IllegalArgumentException.class, () -> f.readPixel(24, 0));
        int[] raw = f.readRaw();
        assertEquals(832, raw.length);
        assertEquals(-13115, raw[810]);
        assertEquals(609, raw[367]);

        c.words.put(0x8000, 0x0009);
        assertTrue(f.dataReady());
        f.clearDataReady();
        assertArrayEquals(new int[]{0x8000, 0x0001}, c.last());
        c.words.put(0x8000, 0);
        assertFalse(f.dataReady());
    }

    @Test
    void controlRegister() throws IOException {
        WordMock c = new WordMock();
        Mlx90640Full f = full(c);
        f.setRefreshRate(4);
        assertEquals(0x1981, c.w(0x800D));
        assertEquals(4, f.getRefreshRate());
        assertThrows(IllegalArgumentException.class, () -> f.setRefreshRate(3));
        f.setRefreshRate(2);
        f.setResolution(16);
        assertEquals(0x1101, c.w(0x800D));
        assertEquals(16, f.getResolution());
        assertEquals((4.0 * -13115 + 13056) / -3168 + 3.3, f.vddTa(c.ram(), 0x1101)[0], 1e-9);
        assertThrows(IllegalArgumentException.class, () -> f.setResolution(20));
        f.setResolution(18);
        f.setChessMode(false);
        assertEquals(0x0901, c.w(0x800D));
        f.setChessMode(true);
        f.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE1);
        assertEquals(0x1919, c.w(0x800D));
        f.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0);
        assertEquals(0x1909, c.w(0x800D));
        f.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE);
        assertEquals(0x1901, c.w(0x800D));
        c.words.put(0x8000, 0);
        f.stepMeasurement();
        assertArrayEquals(new int[]{0x8000, 0x0020}, c.last());
    }

    @Test
    void emissivityReflectedBadPixels() throws IOException {
        WordMock c = new WordMock();
        Mlx90640Full f = full(c);
        assertThrows(IllegalArgumentException.class, () -> f.setEmissivity(0.05));
        assertThrows(IllegalArgumentException.class, () -> f.setEmissivity(1.1));
        f.setEmissivity(0.95);
        assertEquals(0.95, f.getEmissivity());
        c.words.put(0x8000, 0x0008);
        assertTrue(f.readSubpage().values[EXAMPLE] > EXAMPLE_TO + 0.5);
        f.setEmissivity(0.9);
        f.setReflectedTemperature(60.0);
        c.words.put(0x8000, 0x0008);
        double hot = f.readSubpage().values[EXAMPLE];
        f.setReflectedTemperature(null);
        c.words.put(0x8000, 0x0008);
        assertTrue(hot < f.readSubpage().values[EXAMPLE]);
        f.setEmissivity(1.0);

        assertEquals(List.of(FAILED, OUTLIER), f.badPixels());
        c.words.put(0x8000, 0x0008);
        double[] plain = f.readFrame();
        f.correctBadPixels(true);
        c.words.put(0x8000, 0x0008);
        double[] fixed = f.readFrame();
        assertEquals((plain[FAILED - 1] + plain[FAILED + 1] + plain[FAILED + 32]) / 3, fixed[FAILED], 1e-9);
        assertFalse(Double.isNaN(plain[OUTLIER]));
        assertEquals((plain[OUTLIER - 32] + plain[OUTLIER + 32] + plain[OUTLIER - 1] + plain[OUTLIER + 1]) / 4, fixed[OUTLIER], 1e-9);
    }

    @Test
    void addressAndRegisters() throws IOException {
        WordMock c = new WordMock();
        Mlx90640Full f = full(c);
        assertThrows(IllegalStateException.class, () -> f.setI2cAddress(0x34, false));
        assertThrows(IllegalArgumentException.class, () -> f.setI2cAddress(0x80, true));
        c.writes.clear();
        f.setI2cAddress(0x34, true);
        assertEquals(2, c.writes.size());
        assertArrayEquals(new int[]{0x240F, 0x0000}, c.writes.get(0));
        assertArrayEquals(new int[]{0x240F, 0xBE34}, c.writes.get(1));
        assertEquals(0x1901, f.readRegister(0x800D));
        f.writeRegister(0x800D, 0x1981);
        assertEquals(0x1981, c.w(0x800D));
        assertThrows(IllegalArgumentException.class, () -> f.writeRegister(0x2410, 0));
        assertThrows(IllegalArgumentException.class, () -> f.writeRegister(0x800D, 0x10000));
    }
}
