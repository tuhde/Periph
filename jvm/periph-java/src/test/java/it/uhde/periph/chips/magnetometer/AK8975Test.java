package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AK8975Test {

    /** Driver that skips its waits (the elapsed time is still counted). */
    static class FastAK8975 extends AK8975Full {
        FastAK8975(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) { elapsedMs += ms; }
    }

    static MockConnection mock(int asax, int asay, int asaz, int wia) {
        MockConnection c = new MockConnection();
        c.setRegister(0x00, wia);
        c.setRegister(0x10, asax, asay, asaz);
        return c;
    }

    static void put(MockConnection c, int x, int y, int z, int st1, int st2) {
        c.setRegister(0x02, st1);
        c.setRegister(0x03, x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF, z & 0xFF, (z >> 8) & 0xFF, st2);
    }

    static FastAK8975 chip(MockConnection c) throws IOException {
        FastAK8975 f = new FastAK8975(c);
        f.init();
        return f;
    }

    static List<List<Integer>> regWrites(MockConnection c, int... regs) {
        List<List<Integer>> out = new ArrayList<>();
        for (byte[] w : c.writes()) {
            if (w.length != 2) continue;
            for (int r : regs) if ((w[0] & 0xFF) == r) out.add(List.of(w[0] & 0xFF, w[1] & 0xFF));
        }
        return out;
    }

    @Test
    void initSequenceAndSensitivity() throws IOException {
        MockConnection c = mock(128, 160, 96, 0x48);
        FastAK8975 f = new FastAK8975(c);
        assertTrue(c.writes().isEmpty());
        f.init();
        assertEquals(List.of(List.of(0x0A, 0x00), List.of(0x0A, 0x0F), List.of(0x0A, 0x00)), regWrites(c, 0x0A));
        assertArrayEquals(new int[]{128, 160, 96}, f.readSensitivity());
    }

    @Test
    void wrongWiaIsRejected() {
        FastAK8975 f = new FastAK8975(mock(128, 128, 128, 0x49));
        assertThrows(AK8975Minimal.AK8975Exception.class, f::init);
    }

    @Test
    void readFieldAppliesSensitivity() throws IOException {
        MockConnection c = mock(128, 160, 96, 0x48);
        FastAK8975 f = chip(c);
        put(c, 100, -200, 1000, 1, 0);
        c.writes().clear();
        double[] v = f.readField();
        assertArrayEquals(new byte[]{0x0A, 0x01}, c.writes().get(0));
        assertEquals(30.0, v[0], 1e-9);
        assertEquals(-200 * 1.125 * 0.3, v[1], 1e-9);
        assertEquals(1000 * 0.875 * 0.3, v[2], 1e-9);
        put(c, 0x0FFF, 1, -1, 1, 0);
        assertEquals(4095 * 0.3, f.readField()[0], 1e-9);
    }

    @Test
    void errorsAreReported() throws IOException {
        MockConnection c = mock(128, 128, 128, 0x48);
        FastAK8975 f = chip(c);
        put(c, 0, 0, 0, 1, 0x08);
        assertThrows(AK8975Minimal.AK8975Exception.class, f::readField);
        put(c, 0, 0, 0, 1, 0x04);
        assertThrows(AK8975Minimal.AK8975Exception.class, f::readField);
        put(c, 0, 0, 0, 0, 0);
        assertThrows(AK8975Minimal.AK8975Exception.class, f::readField);
    }

    @Test
    void rawStatusIdentityAndOffset() throws IOException {
        MockConnection c = mock(130, 128, 126, 0x48);
        FastAK8975 f = chip(c);
        c.setRegister(0x01, 0x5A);
        assertEquals(0x48, f.whoAmI());
        assertEquals(0x5A, f.info());
        put(c, 10, 20, 30, 1, 0);
        assertArrayEquals(new int[]{10, 20, 30}, f.readRaw());
        f.setOffset(1, 2, -3);
        assertArrayEquals(new double[]{1, 2, -3}, f.getOffset());
        put(c, 100, 100, 100, 1, 0);
        double[] v = f.readField();
        assertEquals(100 * (1 + 2 * 0.5 / 128) * 0.3 - 1, v[0], 1e-9);
        assertEquals(100 * 0.3 - 2, v[1], 1e-9);
        assertEquals(100 * (1 - 2 * 0.5 / 128) * 0.3 + 3, v[2], 1e-9);
        f.setOffset(0, 0, 0);
        put(c, 0, 0, 0, 1, 0x0C);
        assertArrayEquals(new boolean[]{true, true, true}, f.readStatus());
        put(c, 0, 0, 0, 0, 0);
        assertArrayEquals(new boolean[]{false, false, false}, f.readStatus());
        assertFalse(f.pollInterrupt());
        put(c, 0, 0, 0, 1, 0);
        assertTrue(f.pollInterrupt());
    }

    @Test
    void headingQuadrants() throws IOException {
        MockConnection c = mock(128, 128, 128, 0x48);
        FastAK8975 f = chip(c);
        int[][] cases = {{100, 0}, {0, 100}, {-100, 0}, {0, -100}};
        double[] want = {0, 90, 180, 270};
        for (int i = 0; i < cases.length; i++) {
            put(c, cases[i][0], cases[i][1], 0, 1, 0);
            assertEquals(want[i], f.heading(), 1e-9);
        }
        put(c, 0, -100, 0, 1, 0);
        assertEquals(280, f.heading(10), 1e-9);
        put(c, 100, 0, 0, 1, 0);
        assertEquals(350, f.heading(-10), 1e-9);
    }

    @Test
    void selfTestSequenceAndVerdict() throws IOException {
        MockConnection c = mock(128, 128, 128, 0x48);
        FastAK8975 f = chip(c);
        put(c, 10, -20, -500, 1, 0);
        c.writes().clear();
        double[] r = f.selfTest();
        assertEquals(1.0, r[0]);
        assertEquals(10.0, r[1]);
        assertEquals(-500.0, r[3]);
        assertEquals(List.of(List.of(0x0A, 0x00), List.of(0x0C, 0x40), List.of(0x0A, 0x08), List.of(0x0C, 0x00)),
                regWrites(c, 0x0A, 0x0C));
        put(c, 10, -20, -200, 1, 0);
        assertEquals(0.0, f.selfTest()[0]);
        put(c, 101, 0, -500, 1, 0);
        assertEquals(0.0, f.selfTest()[0]);
        put(c, 0, 0, -500, 1, 0x08);
        assertThrows(AK8975Minimal.AK8975Exception.class, f::selfTest);
        assertArrayEquals(new byte[]{0x0C, 0x00}, c.writes().get(c.writes().size() - 1));
    }

    @Test
    void powerDownDisableAndCalibrate() throws IOException {
        MockConnection c = mock(128, 128, 128, 0x48);
        FastAK8975 f = chip(c);
        c.writes().clear();
        f.powerDown();
        assertArrayEquals(new byte[]{0x0A, 0x00}, c.writes().get(0));
        assertThrows(IllegalArgumentException.class, () -> f.disableI2c(false));
        c.writes().clear();
        f.disableI2c(true);
        assertArrayEquals(new byte[]{0x0F, 0x1B}, c.writes().get(0));
        put(c, 100, 50, 20, 1, 0);
        double[] o = f.calibrate(0.05);
        assertEquals(30.0, o[0], 1e-9);
        assertEquals(15.0, o[1], 1e-9);
        assertEquals(6.0, o[2], 1e-9);
        assertArrayEquals(o, f.getOffset());
    }

    @Test
    void interruptDeliversAndRestarts() throws IOException {
        MockConnection c = mock(128, 128, 128, 0x48);
        FastAK8975 f = chip(c);
        List<double[]> got = new ArrayList<>();
        // MockConnection has no int pin: a polling thread delivers.
        put(c, 100, 0, 0, 1, 0);
        f.onInterrupt((x, y, z) -> got.add(new double[]{x, y, z}));
        long deadline = System.currentTimeMillis() + 2000;
        while (got.isEmpty() && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(10); } catch (InterruptedException e) { break; }
        }
        f.offInterrupt();
        assertFalse(got.isEmpty());
        assertEquals(30.0, got.get(0)[0], 1e-9);
        assertArrayEquals(new byte[]{0x0A, 0x00}, c.writes().get(c.writes().size() - 1));
    }
}
