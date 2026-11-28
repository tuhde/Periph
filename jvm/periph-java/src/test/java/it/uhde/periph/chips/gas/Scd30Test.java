package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Scd30Test {

    static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    static byte[] word(int v) {
        byte[] r = b(v >> 8, v);
        return b(v >> 8, v, Scd30Minimal.crc8(r, 0, 2));
    }

    static byte[] cmd(int c) { return b(c >> 8, c); }

    static byte[] cmd(int c, int a) {
        byte[] w = word(a);
        return b(c >> 8, c, w[0], w[1], w[2]);
    }

    static byte[] meas(float co2, float t, float rh) {
        byte[] out = new byte[18];
        float[] f = {co2, t, rh};
        for (int i = 0; i < 3; i++) {
            int bits = Float.floatToIntBits(f[i]);
            System.arraycopy(word(bits >>> 16), 0, out, 6 * i, 3);
            System.arraycopy(word(bits & 0xFFFF), 0, out, 6 * i + 3, 3);
        }
        return out;
    }

    static byte[] last(MockConnection c) { return c.writes().get(c.writes().size() - 1); }

    static Scd30Full full(MockConnection c) throws IOException {
        Scd30Full s = new Scd30Full(c);
        s.readDelayMs = 0;
        s.pollMs = 0;
        s.resetMs = 0;
        c.queueRead(word(0x0342));
        c.queueRead(word(2));
        s.init();
        return s;
    }

    @Test
    void crc() {
        assertEquals(0x92, Scd30Minimal.crc8(b(0xBE, 0xEF), 0, 2));
        assertEquals(0x81, Scd30Minimal.crc8(b(0, 0), 0, 2));
    }

    @Test
    void initSequenceAndRead() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Minimal m = new Scd30Minimal(c);
        assertTrue(c.writes().isEmpty());
        m.readDelayMs = 0;
        m.pollMs = 0;
        c.queueRead(word(0x0342));
        c.queueRead(word(2));
        m.init();
        List<byte[]> w = c.writes();
        assertArrayEquals(cmd(0xD100), w.get(0));
        assertArrayEquals(cmd(0x4600), w.get(1));
        assertArrayEquals(cmd(0x0010, 0), w.get(2));
        c.writes().clear();
        c.queueRead(word(0));
        c.queueRead(word(1));
        c.queueRead(meas(812.5f, 23.25f, 45.5f));
        assertEquals(new Scd30Minimal.Measurement(812.5, 23.25, 45.5), m.read());
        assertEquals(3, c.writes().size());
        assertArrayEquals(cmd(0x0300), last(c));
    }

    @Test
    void singleValues() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Full s = full(c);
        c.queueRead(word(1)); c.queueRead(meas(400f, 20f, 50f));
        assertEquals(400.0, s.readCo2());
        c.queueRead(word(1)); c.queueRead(meas(400f, -5.5f, 50f));
        assertEquals(-5.5, s.readTemperature());
        c.queueRead(word(1)); c.queueRead(meas(400f, 20f, 61.25f));
        assertEquals(61.25, s.readHumidity());
        c.queueRead(word(1));
        assertTrue(s.dataReady());
        c.queueRead(word(0));
        assertFalse(s.dataReady());
        c.writes().clear();
        c.queueRead(meas(1000f, 21f, 40f));
        assertEquals(1000.0, s.readMeasurement().co2Ppm());
        assertEquals(1, c.writes().size());
    }

    @Test
    void errors() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Full s = full(c);
        byte[] bad = meas(1f, 2f, 3f);
        bad[17] ^= 1;
        c.queueRead(bad);
        assertThrows(Scd30Minimal.Scd30Exception.class, s::readMeasurement);
        c.failNextReads(1);
        assertThrows(IOException.class, () -> s.readWord(0x0202));
        s.interval = 0;
        s.marginMs = 0;
        c.queueRead(word(0));
        assertThrows(Scd30Minimal.Scd30Exception.class, s::read);
    }

    @Test
    void startStop() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Full s = full(c);
        s.start(101325);
        assertArrayEquals(cmd(0x0010, 1013), last(c));
        s.start(70049);
        assertArrayEquals(cmd(0x0010, 700), last(c));
        s.start(70050);
        assertArrayEquals(cmd(0x0010, 701), last(c));
        s.start();
        assertArrayEquals(cmd(0x0010, 0), last(c));
        int n = c.writes().size();
        assertThrows(IllegalArgumentException.class, () -> s.start(69999));
        assertThrows(IllegalArgumentException.class, () -> s.start(140001));
        assertEquals(n, c.writes().size());
        s.stop();
        assertArrayEquals(cmd(0x0104), last(c));
    }

    @Test
    void settings() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Full s = full(c);
        s.setInterval(5);
        assertArrayEquals(cmd(0x4600, 5), last(c));
        c.queueRead(word(5));
        assertEquals(5, s.getInterval());
        assertThrows(IllegalArgumentException.class, () -> s.setInterval(1));
        assertThrows(IllegalArgumentException.class, () -> s.setInterval(1801));
        s.setAutoCalibration(true);
        assertArrayEquals(cmd(0x5306, 1), last(c));
        s.setAutoCalibration(false);
        assertArrayEquals(cmd(0x5306, 0), last(c));
        c.queueRead(word(1));
        assertTrue(s.getAutoCalibration());
        s.setForcedCalibration(420);
        assertArrayEquals(cmd(0x5204, 420), last(c));
        c.queueRead(word(400));
        assertEquals(400, s.getForcedCalibration());
        assertThrows(IllegalArgumentException.class, () -> s.setForcedCalibration(399));
        assertThrows(IllegalArgumentException.class, () -> s.setForcedCalibration(2001));
        s.setTemperatureOffset(1.5);
        assertArrayEquals(cmd(0x5403, 150), last(c));
        s.setTemperatureOffset(0.014);
        assertArrayEquals(cmd(0x5403, 1), last(c));
        c.queueRead(word(275));
        assertEquals(2.75, s.getTemperatureOffset(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> s.setTemperatureOffset(-0.5));
        assertThrows(IllegalArgumentException.class, () -> s.setTemperatureOffset(655.36));
        assertThrows(IllegalArgumentException.class, () -> s.setTemperatureOffset(Double.NaN));
        s.setAltitude(520);
        assertArrayEquals(cmd(0x5102, 520), last(c));
        c.queueRead(word(520));
        assertEquals(520, s.getAltitude());
        assertThrows(IllegalArgumentException.class, () -> s.setAltitude(65536));
        c.queueRead(word(0x0342));
        assertArrayEquals(new int[] {3, 66}, s.firmwareVersion());
    }

    @Test
    void rawAndSoftReset() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Full s = full(c);
        c.queueRead(word(0xBEEF));
        assertEquals(0xBEEF, s.readWord(0x1234));
        assertArrayEquals(cmd(0x1234), last(c));
        s.writeWord(0x5102, 0xBEEF);
        assertArrayEquals(b(0x51, 0x02, 0xBE, 0xEF, 0x92), last(c));
        assertThrows(IllegalArgumentException.class, () -> s.writeWord(0x10000, 0));
        s.start(95000);
        c.writes().clear();
        s.softReset();
        assertEquals(2, c.writes().size());
        assertArrayEquals(cmd(0x0010, 950), last(c));
        s.stop();
        c.writes().clear();
        s.softReset();
        assertEquals(1, c.writes().size());
    }

    @Test
    void badStoredIntervalFallsBack() throws IOException {
        MockConnection c = new MockConnection();
        Scd30Full s = new Scd30Full(c);
        s.readDelayMs = 0;
        c.queueRead(word(0x0342));
        c.queueRead(word(0));
        s.init();
        assertEquals(2, s.interval);
    }
}
