package it.uhde.periph.chips.magnetometer;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.OutputPin;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IST8310Test {

    /** Driver that skips its waits (the elapsed time is still counted). */
    static class FastIST8310 extends IST8310Full {
        FastIST8310(MockConnection c) { super(c); }
        FastIST8310(MockConnection c, OutputPin p) { super(c, p); }
        @Override protected void sleep(long ms) { elapsedMs += ms; }
    }

    static class FastMinimal extends IST8310Minimal {
        FastMinimal(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) { elapsedMs += ms; }
    }

    static class LogPin implements OutputPin {
        final List<Boolean> log = new ArrayList<>();
        @Override public void set(boolean high) { log.add(high); }
        @Override public void close() {}
    }

    static MockConnection mock(int wai) {
        MockConnection c = new MockConnection();
        c.setRegister(0x00, wai);
        return c;
    }

    static void put(MockConnection c, int x, int y, int z, int stat1) {
        c.setRegister(0x02, stat1);
        c.setRegister(0x03, x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF, z & 0xFF, (z >> 8) & 0xFF);
    }

    static FastIST8310 chip(MockConnection c) throws IOException {
        FastIST8310 f = new FastIST8310(c);
        f.init();
        return f;
    }

    static List<List<Integer>> regWrites(MockConnection c) {
        List<List<Integer>> out = new ArrayList<>();
        for (byte[] w : c.writes()) {
            if (w.length == 2) out.add(List.of(w[0] & 0xFF, w[1] & 0xFF));
        }
        return out;
    }

    static List<Integer> last(MockConnection c) {
        byte[] w = c.writes().get(c.writes().size() - 1);
        return List.of(w[0] & 0xFF, w[1] & 0xFF);
    }

    @Test
    void initAppliesDefaults() throws IOException {
        MockConnection c = mock(0x10);
        FastMinimal m = new FastMinimal(c);
        assertTrue(c.writes().isEmpty());
        m.init();
        assertEquals(List.of(List.of(0x41, 0x24), List.of(0x42, 0xC0)), regWrites(c));
    }

    @Test
    void wrongWaiIsRejected() {
        FastMinimal m = new FastMinimal(mock(0x48));
        assertThrows(IST8310Minimal.IST8310Exception.class, m::init);
    }

    @Test
    void readFieldConvertsLittleEndian() throws IOException {
        MockConnection c = mock(0x10);
        FastMinimal m = new FastMinimal(c);
        m.init();
        put(c, 330, -660, 3300, 0x01);
        c.writes().clear();
        double[] f = m.readField();
        assertEquals(List.of(0x0A, 0x01), List.of(c.writes().get(0)[0] & 0xFF, c.writes().get(0)[1] & 0xFF));
        assertEquals(100.0, f[0], 1e-9);
        assertEquals(-200.0, f[1], 1e-9);
        assertEquals(1000.0, f[2], 1e-9);
        put(c, 32767, -32768, -1, 0x01);
        f = m.readField();
        assertEquals(32767 / 3.3, f[0], 1e-9);
        assertEquals(-32768 / 3.3, f[1], 1e-9);
        assertEquals(-1 / 3.3, f[2], 1e-9);
    }

    @Test
    void drdyTimeout() throws IOException {
        MockConnection c = mock(0x10);
        FastMinimal m = new FastMinimal(c);
        put(c, 0, 0, 0, 0x00);
        assertThrows(IST8310Minimal.IST8310Exception.class, m::readField);
    }

    @Test
    void fullRawIdentityAndOffset() throws IOException {
        MockConnection c = mock(0x10);
        FastIST8310 f = chip(c);
        assertEquals(0x10, f.whoAmI());
        put(c, 10, 20, -30, 0x01);
        assertArrayEquals(new int[]{10, 20, -30}, f.readRaw());
        f.setOffset(1.0, 2.0, -3.0);
        assertArrayEquals(new double[]{1.0, 2.0, -3.0}, f.getOffset());
        put(c, 330, 330, 330, 0x01);
        assertArrayEquals(new double[]{99.0, 98.0, 103.0}, f.readField(), 1e-9);
    }

    @Test
    void statusFlags() throws IOException {
        MockConnection c = mock(0x10);
        FastIST8310 f = chip(c);
        c.setRegister(0x02, 0x00);
        assertFalse(f.dataReady());
        assertFalse(f.dataOverrun());
        c.setRegister(0x02, 0x02);
        assertFalse(f.dataReady());
        assertTrue(f.dataOverrun());
        c.setRegister(0x02, 0x01);
        assertTrue(f.dataReady());
        assertFalse(f.dataOverrun());
    }

    @Test
    void averagingCodes() throws IOException {
        MockConnection c = mock(0x10);
        FastIST8310 f = chip(c);
        f.setAveraging(1, 1);
        assertEquals(List.of(0x41, 0x00), last(c));
        f.setAveraging(16, 2);
        assertEquals(List.of(0x41, 0x0C), last(c));
        f.setAveraging(4, 8);
        assertEquals(List.of(0x41, 0x1A), last(c));
        assertThrows(IllegalArgumentException.class, () -> f.setAveraging(3, 1));
        assertThrows(IllegalArgumentException.class, () -> f.setAveraging(1, 32));
    }

    @Test
    void softReset() throws IOException {
        MockConnection c = mock(0x10);
        FastIST8310 f = chip(c);
        c.writes().clear();
        f.softReset();
        assertEquals(List.of(List.of(0x0B, 0x01), List.of(0x41, 0x24), List.of(0x42, 0xC0)), regWrites(c));
        assertThrows(IllegalStateException.class, f::resetPin);
    }

    @Test
    void resetPinPulsesRstn() throws IOException {
        MockConnection c = mock(0x10);
        LogPin pin = new LogPin();
        FastIST8310 f = new FastIST8310(c, pin);
        assertEquals(List.of(true), pin.log);
        f.init();
        c.writes().clear();
        f.resetPin();
        assertEquals(List.of(true, false, true), pin.log);
        assertEquals(List.of(List.of(0x41, 0x24), List.of(0x42, 0xC0)), regWrites(c));
    }

    @Test
    void headingQuadrants() throws IOException {
        MockConnection c = mock(0x10);
        FastIST8310 f = chip(c);
        int[][] cases = {{100, 0, 0, 0}, {0, 100, 0, 90}, {-100, 0, 0, 180}, {0, -100, 0, 270}, {0, -100, 10, 280}, {100, 0, -10, 350}};
        for (int[] tc : cases) {
            put(c, tc[0], tc[1], 0, 0x01);
            assertEquals(tc[3], f.heading(tc[2]), 1e-9);
        }
    }

    @Test
    void calibrateConstantField() throws IOException {
        MockConnection c = mock(0x10);
        FastIST8310 f = chip(c);
        put(c, 99, 33, 66, 0x01);
        double[] off = f.calibrate(0.05);
        assertArrayEquals(new double[]{30.0, 10.0, 20.0}, off, 1e-9);
        assertArrayEquals(off, f.getOffset());
    }
}
