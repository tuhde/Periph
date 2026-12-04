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

class Mlx90632Test {

    /** MLX90632 model: 16-bit words at 16-bit addresses, status/control side effects, EEPROM unlock. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = new HashMap<>();
        final List<int[]> eeWrites = new ArrayList<>();
        boolean unlocked, violation, autoNewData = true;
        int resets, socCount;

        WordMock() {
            setAddressWidth(2);
            int[][] s32 = {{0x240C, 0x00587F5B}, {0x240E, 0x04A10289}, {0x2410, -432392}, {0x2412, 0x1E0F},
                    {0x2424, 4859535}, {0x2426, 5686508}, {0x2428, 53855361}, {0x242A, 42874149}, {0x242C, -14556410}};
            for (int[] e : s32) s32(e[0], e[1]);
            int[][] w = {{0x242E, 9728}, {0x242F, 10752}, {0x2481, 16384}, {0x2482, 0}, {0x2405, 0x1111},
                    {0x2406, 0x2222}, {0x2407, 0x3333}, {0x2409, 0x0105}, {0x24E1, 0x820D}, {0x24E2, 0x821D},
                    {0x3001, 0x0006}, {0x3FFF, 0}};
            for (int[] e : w) words.put(e[0], e[1]);
        }

        void s32(int a, int v) { words.put(a, v & 0xFFFF); words.put(a + 1, (v >>> 16) & 0xFFFF); }
        int w(int a) { return words.getOrDefault(a, 0); }
        void setRam(int n, int... vals) { for (int i = 0; i < vals.length; i++) words.put(0x4000 + n - 1 + i, vals[i] & 0xFFFF); }
        void setStatus(int pos) { words.put(0x3FFF, (w(0x3FFF) & ~0x7C) | 1 | (pos << 2)); }

        @Override
        public void write(byte[] d) throws IOException {
            if (d.length != 4) return;
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
            int v = ((d[2] & 0xFF) << 8) | (d[3] & 0xFF);
            if (reg == 0x3005) {
                if (v == 0x0006) { resets++; words.put(0x3001, 0x0006); words.put(0x3FFF, w(0x3FFF) & ~0x0100); }
                else if (v == 0x554C) unlocked = true;
                return;
            }
            if (reg >= 0x2400 && reg <= 0x24FF) {
                if (!unlocked || (w(0x3001) & 6) != 0) violation = true;
                unlocked = false;
                eeWrites.add(new int[]{reg, v});
            } else if (reg == 0x3001 && (v & 0x0008) != 0) {
                socCount++;
                v &= ~0x0008;
                if (autoNewData) words.put(0x3FFF, w(0x3FFF) | 1);
            }
            words.put(reg, v);
        }

        @Override
        public byte[] writeRead(byte[] d, int n) {
            int reg = ((d[0] & 0xFF) << 8) | (d[1] & 0xFF);
            byte[] out = new byte[n];
            for (int i = 0; i < n / 2; i++) {
                int v = w(reg + i);
                out[2 * i] = (byte) (v >> 8);
                out[2 * i + 1] = (byte) v;
            }
            return out;
        }
    }

    static final int RAM6 = 19874, RAM9 = 23030;
    static final double FA = 53855361 / Math.pow(2, 46);

    static double pre(double num, double amb, double ref, double k) { return ((num / 12) / (ref + k * amb / 12)) * 524288; }
    static double amb() { return pre(RAM6, RAM6, RAM9, 9.5); }
    static double taExp() {
        double d = amb() - 0x00587F5B / 256.0;
        return 0x1E0F / 256.0 + d / (0x04A10289 / 1048576.0) + (-432392 / Math.pow(2, 44)) * d * d;
    }
    static double rawS(double to, double eps, double fa) {
        double taDut = (amb() - 5686508 / 256.0) / (4859535 / 65536.0) + 25;
        double alpha = eps * fa * (1 + (-14556410 / Math.pow(2, 36)) * (to - 25) + (42874149 / Math.pow(2, 36)) * (taDut - 25));
        double sto = alpha * (Math.pow(to + 273.15, 4) - Math.pow(taDut + 273.15, 4));
        return sto / 524288 * 12 * (RAM9 + 10.5 * RAM6 / 12);
    }

    static Mlx90632Full full(WordMock c) { return new Mlx90632Full(c) { @Override protected void sleep(long ms) {} }; }
    static Mlx90632Minimal minimal(WordMock c) { return new Mlx90632Minimal(c) { @Override protected void sleep(long ms) {} }; }

    @Test
    void workedExample() throws IOException {
        assertEquals(24086.738, pre(22500, 22500, 23000, 9.5), 0.001);
        WordMock c = new WordMock();
        c.s32(0x240C, 0); c.s32(0x240E, 1 << 20); c.s32(0x2410, 0); c.s32(0x2412, 0);
        c.setRam(4, 0, 0, 22500, 0, 0, 23000);
        Mlx90632Minimal m = minimal(c);
        m.init();
        c.setStatus(1);
        assertEquals(24086.738, m.read()[1], 0.001);
    }

    @Test
    void minimalReadAndTimeouts() throws IOException {
        WordMock c = new WordMock();
        c.words.put(0x3FFF, 1);
        Mlx90632Minimal m = minimal(c);
        m.init();
        assertTrue((c.w(0x3FFF) & 0x0100) != 0 && (c.w(0x3FFF) & 1) == 0);
        assertEquals(-432392 / Math.pow(2, 44), m.pT, 1e-20);
        assertEquals(9.5, m.gb);
        assertEquals(10.5, m.ka);
        int s1 = (int) rawS(36.6, 1, FA), s2 = (int) rawS(60, 1, FA);
        c.setRam(4, s1, s1 + 1, RAM6, s2, s2 + 1, RAM9);
        c.setStatus(1);
        double[] r = m.read();
        assertEquals(36.6, r[0], 0.02);
        assertEquals(taExp(), r[1], 1e-9);
        assertEquals(0, c.w(0x3FFF) & 1);
        c.setStatus(2);
        assertEquals(60, m.read()[0], 0.02);
        c.autoNewData = false;
        assertThrows(Mlx90632Minimal.Mlx90632Exception.class, m::read);

        WordMock b = new WordMock();
        b.words.put(0x3FFF, 0x0200);
        assertThrows(Mlx90632Minimal.Mlx90632Exception.class, () -> minimal(b).init());
    }

    @Test
    void fullApi() throws IOException {
        WordMock c = new WordMock();
        Mlx90632Full f = full(c);
        f.init();
        int s1 = (int) rawS(36.6, 1, FA);
        c.setRam(4, s1, s1 + 1, RAM6, s1, s1 + 1, RAM9);
        c.setStatus(1);
        assertEquals(36.6, f.readObject(), 0.02);
        c.setStatus(1);
        assertEquals(taExp(), f.readAmbient(), 1e-9);
        assertArrayEquals(new int[]{s1, s1 + 1, RAM6, s1, s1 + 1, RAM9}, f.readRaw());
        c.setRam(4, -5);
        assertEquals(-5, f.readRaw()[0]);
        c.setStatus(2);
        assertTrue(f.newData());
        assertEquals(2, f.cyclePosition());
        f.clearNewData();
        assertFalse(f.newData());
        assertTrue((c.w(0x3FFF) & 0x0100) != 0);

        assertThrows(IllegalArgumentException.class, () -> f.setEmissivity(0.05));
        assertThrows(IllegalArgumentException.class, () -> f.setEmissivity(1.1));
        f.setEmissivity(0.95);
        int se = (int) rawS(36.6, 0.95, FA);
        c.setRam(4, se, se, RAM6, se, se, RAM9);
        c.setStatus(1);
        assertEquals(36.6, f.readObject(), 0.03);
        assertEquals(0.95, f.getEmissivity());
        f.setEmissivity(1.0);

        Mlx90632Full.Mode[] modes = Mlx90632Full.Mode.values();
        int[] bits = {0, 2, 4, 6};
        for (int i = 0; i < 4; i++) {
            f.setMode(modes[i]);
            assertEquals(bits[i], c.w(0x3001) & 6);
        }

        f.setMode(Mlx90632Full.Mode.STEP);
        c.setRam(4, s1, s1 + 1, RAM6, s1, s1 + 1, RAM9);
        c.socCount = 0;
        double[] r = f.measureOnce();
        assertEquals(2, c.socCount);
        assertEquals(36.6, r[0], 0.02);
        assertEquals(taExp(), r[1], 1e-9);
        assertEquals(4, c.w(0x3001) & 6);

        f.setMode(Mlx90632Full.Mode.CONTINUOUS);
        c.resets = 0;
        f.setMeasurementType(true);
        assertEquals(1, c.resets);
        assertEquals(0x11, (c.w(0x3001) >> 4) & 0x1F);
        assertEquals(6, c.w(0x3001) & 6);
        assertTrue((c.w(0x3FFF) & 0x0100) != 0);
        double sx = rawS(36.6, 1, FA / 2);
        int half = (int) (sx / 2);
        c.setRam(52, 200, 100, RAM6, 50, 150, RAM9, half, (int) sx - half - 100, 0);
        c.words.put(0x3FFF, c.w(0x3FFF) | 1);
        r = f.read();
        assertEquals(36.6, r[0], 0.02);
        assertEquals(taExp(), r[1], 1e-9);
        assertEquals(9, f.readRaw().length);
        f.setMeasurementType(false);
        assertEquals(0, (c.w(0x3001) >> 4) & 0x1F);
        assertEquals(6, f.readRaw().length);

        assertEquals(2.0, f.getRefreshRate());
        assertThrows(IllegalStateException.class, () -> f.setRefreshRate(8, false));
        assertTrue(c.eeWrites.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> f.setRefreshRate(3, true));
        f.setRefreshRate(8, true);
        assertEquals(4, c.eeWrites.size());
        assertArrayEquals(new int[]{0x24E1, 0}, c.eeWrites.get(0));
        assertArrayEquals(new int[]{0x24E1, 0x840D}, c.eeWrites.get(1));
        assertArrayEquals(new int[]{0x24E2, 0}, c.eeWrites.get(2));
        assertArrayEquals(new int[]{0x24E2, 0x841D}, c.eeWrites.get(3));
        assertFalse(c.violation);
        assertEquals(8.0, f.getRefreshRate());
        assertEquals(6, c.w(0x3001) & 6);
        c.eeWrites.clear();
        f.setRefreshRate(8, true);
        assertTrue(c.eeWrites.isEmpty());

        assertEquals(0x0105, f.productCode());
        assertArrayEquals(new int[]{0x1111, 0x2222, 0x3333}, f.chipId());
        c.resets = 0;
        c.words.put(0x3001, 0x0116);
        f.softReset();
        assertEquals(1, c.resets);
        assertEquals(0x0006, c.w(0x3001));
        assertTrue((c.w(0x3FFF) & 0x0100) != 0);
        assertEquals(0x0105, f.readRegister(0x2409));
        assertThrows(IllegalArgumentException.class, () -> f.writeRegister(0x24C0, 1));
        f.writeRegister(0x25C0, 0x1234);
        assertEquals(0x1234, c.w(0x25C0));
    }
}
