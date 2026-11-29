package it.uhde.periph.chips.light;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Tsl2591Test {

    @BeforeAll
    static void noWait() {
        Tsl2591Minimal.waitPercent = 0;   // skip the waits
    }

    static double ref(double ch0, double ch1, double again, double ms) {
        return (ch0 - ch1) * (1 - ch1 / ch0) / (ms * again / 408);
    }

    static void counts(MockConnection c, int ch0, int ch1) {
        c.setRegister(0xB4, ch0 & 0xFF, ch0 >> 8, ch1 & 0xFF, ch1 >> 8);
    }

    static MockConnection mock() {
        MockConnection c = new MockConnection();
        c.setRegister(0xB2, 0x50, 0x01);
        return c;
    }

    static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    static List<byte[]> regWrites(MockConnection c) {
        List<byte[]> out = new ArrayList<>();
        for (byte[] w : c.writes()) if (w.length > 1) out.add(w);
        return out;
    }

    static byte[] last(MockConnection c) {
        List<byte[]> w = regWrites(c);
        return w.get(w.size() - 1);
    }

    static void assertWrites(MockConnection c, byte[]... expected) {
        List<byte[]> w = regWrites(c);
        assertEquals(expected.length, w.size());
        for (int i = 0; i < expected.length; i++) assertArrayEquals(expected[i], w.get(i));
    }

    /** Counts follow the CONFIG gain: the light level is fixed. */
    static class LightMock extends MockConnection {
        final double base;
        LightMock(double base) { this.base = base; setRegister(0xB2, 0x50, 0x01); }

        @Override
        public byte[] writeRead(byte[] data, int n) throws IOException {
            if ((data[0] & 0xFF) == 0xB4) {
                double f = new double[]{1, 25, 428, 9876}[(registers().getOrDefault(0xA1, 0) >> 4) & 3];
                counts(this, (int) Math.min(65535, Math.floor(base * f)), (int) Math.min(65535, Math.floor(base * f * 0.2)));
            }
            return super.writeRead(data, n);
        }
    }

    static class FakePin implements InputPin {
        EdgeHandler handler;
        @Override public void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h; }
        @Override public void offEdge(EdgeHandler h) { if (handler == h) handler = null; }
        @Override public boolean isHigh() { return false; }
        @Override public void close() {}
    }

    @Test
    void initSequence() throws Exception {
        MockConnection c = mock();
        Tsl2591Full chip = new Tsl2591Full(c);
        assertWrites(c, b(0xA1, 0x10), b(0xA0, 0x03));
        assertEquals(Tsl2591Minimal.GAIN_MEDIUM, chip.getGain());
        assertEquals(0, chip.getIntegrationTime());
        MockConnection bad = new MockConnection();
        bad.setRegister(0xB2, 0x00, 0x01);
        assertThrows(IOException.class, () -> new Tsl2591Minimal(bad));
        MockConnection slow = new MockConnection();
        slow.setRegister(0xB2, 0x50, 0x00);
        assertThrows(IOException.class, () -> new Tsl2591Minimal(slow));
    }

    @Test
    void readAndFormula() throws Exception {
        MockConnection c = mock();
        counts(c, 1000, 200);
        Tsl2591Full chip = new Tsl2591Full(c);
        double lux = chip.read();
        assertEquals(ref(1000, 200, 25, 100), lux, 1e-9);
        assertEquals(104.448, lux, 1e-3);
        assertEquals(lux, chip.readLux(), 1e-12);
        assertArrayEquals(new int[]{1000, 200}, chip.readRaw());
        counts(c, 0, 0);
        assertEquals(0.0, chip.read());
        counts(c, 36863, 100);
        Tsl2591Minimal.SaturatedException e = assertThrows(Tsl2591Minimal.SaturatedException.class, chip::read);
        assertEquals(36863, e.ch0);
        counts(c, 1000, 36863);
        assertThrows(Tsl2591Minimal.SaturatedException.class, chip::read);
        counts(c, 40000, 100);
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_200MS);
        assertTrue(chip.read() > 0);
        counts(c, 65535, 100);
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_600MS);
        assertThrows(Tsl2591Minimal.SaturatedException.class, chip::read);
        assertEquals(36863, Tsl2591Minimal.saturationCount(0));
        assertEquals(65535, Tsl2591Minimal.saturationCount(5));
        double[] f = {1, 25, 428, 9876};
        for (int g = 0; g < 4; g++)
            for (int a = 0; a < 6; a++)
                assertEquals(ref(5000, 1200, f[g], (a + 1) * 100), Tsl2591Minimal.calculateLux(5000, 1200, g << 4, a), 1e-9);
        assertEquals(104.448, chip.luxFromRaw(1000, 200, Tsl2591Minimal.GAIN_MEDIUM, 0), 1e-3);
        assertThrows(IllegalArgumentException.class, () -> Tsl2591Minimal.calculateLux(1, 0, 0x40, 0));
        assertThrows(IllegalArgumentException.class, () -> Tsl2591Minimal.calculateLux(1, 0, 0, 6));
    }

    @Test
    void gainAndIntegration() throws Exception {
        MockConnection c = mock();
        Tsl2591Full chip = new Tsl2591Full(c);
        c.writes().clear();
        chip.setGain(Tsl2591Minimal.GAIN_HIGH);
        assertWrites(c, b(0xA1, 0x20), b(0xA0, 0x01), b(0xA0, 0x03));
        assertEquals(Tsl2591Minimal.GAIN_HIGH, chip.getGain());
        assertThrows(IllegalArgumentException.class, () -> chip.setGain(0x15));
        c.writes().clear();
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_300MS);
        assertArrayEquals(b(0xA1, 0x22), regWrites(c).get(0));
        assertEquals(2, chip.getIntegrationTime());
        assertEquals(0.3, chip.integrationTime(), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> chip.setIntegrationTime(6));
        chip.disable();
        c.writes().clear();
        chip.setGain(Tsl2591Minimal.GAIN_LOW);
        assertWrites(c, b(0xA1, 0x02));
    }

    @Test
    void autoGain() throws Exception {
        assertEquals(Tsl2591Minimal.GAIN_HIGH, new Tsl2591Full(new LightMock(0.5)).autoGain());
        assertEquals(Tsl2591Minimal.GAIN_LOW, new Tsl2591Full(new LightMock(2000)).autoGain());
        assertEquals(Tsl2591Minimal.GAIN_MEDIUM, new Tsl2591Full(new LightMock(100)).autoGain());
        assertEquals(Tsl2591Minimal.GAIN_MAX, new Tsl2591Full(new LightMock(0.001)).autoGain());
        assertEquals(Tsl2591Minimal.GAIN_LOW, new Tsl2591Full(new LightMock(1e6)).autoGain());
        assertEquals(Tsl2591Minimal.GAIN_LOW, new Tsl2591Full(new LightMock(10)).autoGain(10, 100));
    }

    @Test
    void powerStatusThresholds() throws Exception {
        MockConnection c = mock();
        Tsl2591Full chip = new Tsl2591Full(c);
        c.writes().clear();
        chip.disable();
        chip.enable();
        assertWrites(c, b(0xA0, 0x00), b(0xA0, 0x03));
        assertTrue(chip.dataValid());
        c.setRegister(0xB3, 0x00);
        assertFalse(chip.dataValid());
        c.setRegister(0xB3, 0x31);
        Tsl2591Full.Status st = chip.status();
        assertTrue(st.avalid && st.aint && st.npintr);
        c.setRegister(0xB3, 0x10);
        st = chip.status();
        assertTrue(!st.avalid && st.aint && !st.npintr);
        assertEquals(0x50, chip.deviceId());
        chip.setThresholds(0x1234, 0xABCD);
        assertArrayEquals(b(0xA4, 0x34, 0x12, 0xCD, 0xAB), last(c));
        chip.setThresholds(100, 200, true);
        assertArrayEquals(b(0xA8, 100, 0, 200, 0), last(c));
        assertThrows(IllegalArgumentException.class, () -> chip.setThresholds(-1, 10));
        assertThrows(IllegalArgumentException.class, () -> chip.setThresholds(0, 0x10000));
        int[][] persist = {{3, 3}, {60, 15}, {4, 3}, {12, 5}};
        for (int[] p : persist) {
            chip.setPersistence(p[0]);
            assertArrayEquals(b(0xAC, p[1]), last(c));
        }
        assertThrows(IllegalArgumentException.class, () -> chip.setPersistence(61));
        chip.setSleepAfterInterrupt(true);
        assertArrayEquals(b(0xA0, 0x43), last(c));
        chip.setSleepAfterInterrupt(false);
        assertArrayEquals(b(0xA0, 0x03), last(c));
    }

    @Test
    void interrupts() throws Exception {
        MockConnection c = mock();
        Tsl2591Full chip = new Tsl2591Full(c);
        chip.enableInterrupt(Tsl2591Full.SOURCE_ALS);
        assertArrayEquals(b(0xA0, 0x13), last(c));
        chip.enableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST);
        assertArrayEquals(b(0xA0, 0x93), last(c));
        chip.disable();
        assertArrayEquals(b(0xA0, 0x90), last(c));
        chip.enable();
        chip.disableInterrupt(Tsl2591Full.SOURCE_ALS | Tsl2591Full.SOURCE_NO_PERSIST);
        assertArrayEquals(b(0xA0, 0x03), last(c));
        c.writes().clear();
        chip.forceInterrupt();
        chip.clearInterrupt();
        chip.clearInterrupt(true, false);
        chip.clearInterrupt(false, true);
        assertEquals(4, c.writes().size());
        int[] cmds = {0xE4, 0xE6, 0xEA, 0xE7};
        for (int i = 0; i < 4; i++) assertArrayEquals(b(cmds[i]), c.writes().get(i));
        int[][] polls = {{0x01, 0x00, -1}, {0x11, 0x10, 0xE6}, {0x21, 0x20, 0xEA}, {0x31, 0x30, 0xE7}};
        for (int[] p : polls) {
            c.setRegister(0xB3, p[0]);
            c.writes().clear();
            assertEquals(p[1], chip.pollInterrupt());
            List<byte[]> single = new ArrayList<>();
            for (byte[] w : c.writes()) if (w.length == 1 && (w[0] & 0xFF) >= 0xE0) single.add(w);
            if (p[2] < 0) assertTrue(single.isEmpty());
            else {
                assertEquals(1, single.size());
                assertArrayEquals(b(p[2]), single.get(0));
            }
        }
        FakePin pin = new FakePin();
        List<Integer> seen = new ArrayList<>();
        chip.onInterrupt(seen::add, pin);
        c.setRegister(0xB3, 0x11);
        pin.handler.onEdge();
        c.setRegister(0xB3, 0x01);
        pin.handler.onEdge();
        assertEquals(List.of(0x10), seen);
        chip.offInterrupt();
        assertNull(pin.handler);
    }

    @Test
    void resetReappliesDefaults() throws Exception {
        MockConnection c = mock();
        Tsl2591Full chip = new Tsl2591Full(c);
        chip.setGain(Tsl2591Minimal.GAIN_MAX);
        chip.enableInterrupt(Tsl2591Full.SOURCE_ALS);
        c.writes().clear();
        c.failNextWrites(1, 0);
        chip.reset();
        List<byte[]> w = regWrites(c);
        assertArrayEquals(b(0xA1, 0x80), w.get(0));
        assertArrayEquals(b(0xA1, 0x10), w.get(1));
        assertArrayEquals(b(0xA0, 0x03), w.get(2));
        assertEquals(Tsl2591Minimal.GAIN_MEDIUM, chip.getGain());
        assertEquals(0, chip.getIntegrationTime());
    }
}
