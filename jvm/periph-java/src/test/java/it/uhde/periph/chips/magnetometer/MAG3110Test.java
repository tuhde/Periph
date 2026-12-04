package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MAG3110Test {

    /** Drivers that skip their waits. */
    static class FastFull extends MAG3110Full {
        FastFull(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) {}
    }

    static class FastMinimal extends MAG3110Minimal {
        FastMinimal(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) {}
    }

    static class FakePin implements InputPin {
        EdgeHandler handler;
        @Override public void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h; }
        @Override public void offEdge(EdgeHandler h) { handler = null; }
        @Override public boolean isHigh() { return false; }
        @Override public void close() {}
    }

    static MockConnection mock(int who) {
        MockConnection c = new MockConnection();
        c.setRegister(0x07, who);
        return c;
    }

    static void put(MockConnection c, int x, int y, int z, int status) {
        c.setRegister(0x00, status);
        c.setRegister(0x01, (x >> 8) & 0xFF, x & 0xFF, (y >> 8) & 0xFF, y & 0xFF, (z >> 8) & 0xFF, z & 0xFF);
    }

    static int reg(MockConnection c, int r) {
        return c.registers().getOrDefault(r, 0);
    }

    static List<List<Integer>> writesTo(MockConnection c, int r) {
        List<List<Integer>> out = new ArrayList<>();
        for (byte[] w : c.writes()) {
            if (w.length >= 2 && (w[0] & 0xFF) == r) {
                List<Integer> d = new ArrayList<>();
                for (int i = 1; i < w.length; i++) d.add(w[i] & 0xFF);
                out.add(d);
            }
        }
        return out;
    }

    static FastFull chip(MockConnection c) throws IOException {
        FastFull f = new FastFull(c);
        f.init();
        return f;
    }

    @Test
    void initAndRead() throws IOException {
        MockConnection c = mock(0xC4);
        FastMinimal m = new FastMinimal(c);
        assertTrue(c.writes().isEmpty());
        m.init();
        assertEquals(List.of(List.of(0x80)), writesTo(c, 0x11));
        assertEquals(0x01, reg(c, 0x10));
        put(c, 4660, -1000, 10000, 0x0F);
        double[] f = m.readField();
        assertEquals(466.0, f[0], 1e-9);
        assertEquals(-100.0, f[1], 1e-9);
        assertEquals(1000.0, f[2], 1e-9);
        put(c, 32767, -32768, -1, 0x08);
        assertArrayEquals(new int[]{32767, -32768, -1}, m.readRaw());
        put(c, 0, 0, 0, 0x07);
        assertThrows(MAG3110Minimal.MAG3110Exception.class, m::readField);
        assertThrows(MAG3110Minimal.MAG3110Exception.class, () -> new FastMinimal(mock(0x48)).init());
    }

    @Test
    void rate() throws IOException {
        MockConnection c = mock(0xC4);
        FastFull f = chip(c);
        c.writes().clear();
        f.setRate(0.63, 32);
        assertEquals(List.of(List.of(0x00), List.of(0xC9)), writesTo(c, 0x10));
        double[] r = f.getRate();
        assertEquals(0.625, r[0], 1e-9);
        assertEquals(32, (int) r[1]);
        assertTrue(f.timeoutMs >= 3200);
        f.setRate(5, 128);
        assertEquals((1 << 5) | (3 << 3) | 0x01, reg(c, 0x10));
        assertThrows(IllegalArgumentException.class, () -> f.setRate(10, 48));
        assertThrows(IllegalArgumentException.class, () -> f.setRate(0));
        f.setRate(80);
        assertEquals(0x01, reg(c, 0x10));
    }

    @Test
    void modes() throws IOException {
        MockConnection c = mock(0xC4);
        FastFull f = chip(c);
        f.standby();
        assertEquals(0, reg(c, 0x10) & 0x01);
        f.active();
        assertEquals(1, reg(c, 0x10) & 0x01);
        put(c, 100, 200, 300, 0x08);
        c.writes().clear();
        double[] t = f.trigger();
        List<List<Integer>> w = writesTo(c, 0x10);
        assertEquals(List.of(0x02), w.get(w.size() - 1));
        assertArrayEquals(new double[]{10, 20, 30}, t, 1e-9);
        f.active();
        f.setFastRead(true);
        assertEquals(0x05, reg(c, 0x10));
        c.setRegister(0x00, 0x08);
        c.setRegister(0x01, 0x12, 0xFE, 0x7F); // FR: the burst skips the LSB registers
        assertArrayEquals(new int[]{0x12 * 256, -2 * 256, 0x7F * 256}, f.readRaw());
        f.setFastRead(false);
        assertEquals(0x01, reg(c, 0x10));
        f.setRawMode(true);
        assertEquals(0xA0, reg(c, 0x11));
        f.setRawMode(false);
        assertEquals(0x80, reg(c, 0x11));
    }

    @Test
    void offsetsAndCalibration() throws IOException {
        MockConnection c = mock(0xC4);
        FastFull f = chip(c);
        f.setOffsets(1000, -1, -10000);
        byte[] last = c.writes().get(c.writes().size() - 1);
        assertArrayEquals(new byte[]{0x09, 0x07, (byte) 0xD0, (byte) 0xFF, (byte) 0xFE, (byte) 0xB1, (byte) 0xE0}, last);
        assertArrayEquals(new int[]{1000, -1, -10000}, f.getOffsets());
        assertThrows(IllegalArgumentException.class, () -> f.setOffsets(10001, 0, 0));
        put(c, 300, -50, 21, 0x08);
        c.writes().clear();
        assertArrayEquals(new int[]{300, -50, 21}, f.calibrateOffsets(3));
        assertEquals(List.of(List.of(0xA0), List.of(0x80)), writesTo(c, 0x11));
        assertArrayEquals(new int[]{300, -50, 21}, f.getOffsets());
        assertThrows(IllegalArgumentException.class, () -> f.calibrateOffsets(0));
    }

    @Test
    void statusTemperatureResetHeading() throws IOException {
        MockConnection c = mock(0xC4);
        FastFull f = chip(c);
        assertEquals(0xC4, f.whoAmI());
        c.setRegister(0x0F, 0xF6);
        assertEquals(-10.0, f.readTemperature());
        c.setRegister(0x00, 0x88);
        assertEquals(0x88, f.readStatus());
        assertTrue(f.pollInterrupt());
        c.setRegister(0x00, 0x07);
        assertFalse(f.pollInterrupt());
        c.writes().clear();
        assertThrows(MAG3110Minimal.MAG3110Exception.class, f::sensorReset);
        assertEquals(List.of(0x90), writesTo(c, 0x11).get(0));
        int[][] xy = {{100, 0}, {0, 100}, {-100, 0}, {0, -100}};
        double[] want = {0, 90, 180, 270};
        for (int i = 0; i < 4; i++) {
            put(c, xy[i][0], xy[i][1], 0, 0x08);
            assertEquals(want[i], f.heading(), 1e-9);
        }
    }

    @Test
    void interrupt() throws IOException {
        MockConnection c = mock(0xC4);
        FastFull f = chip(c);
        FakePin pin = new FakePin();
        List<double[]> got = new ArrayList<>();
        f.onInterrupt((x, y, z) -> got.add(new double[]{x, y, z}), pin);
        assertNotNull(pin.handler);
        put(c, 10, 20, 30, 0x08);
        pin.handler.onEdge();
        assertEquals(1, got.size());
        assertArrayEquals(new double[]{1, 2, 3}, got.get(0), 1e-9);
        f.offInterrupt();
        assertNull(pin.handler);
    }
}
