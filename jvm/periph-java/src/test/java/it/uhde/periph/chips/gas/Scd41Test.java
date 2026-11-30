package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Scd41Test {

    /** Driver on a fake clock: sleeps advance the clock instead of waiting. */
    static class FastScd41 extends Scd41Full {
        long clock;
        FastScd41(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) { clock += ms; }
        @Override protected long nowMs() { return clock; }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    static byte[] word(int v) {
        byte[] r = b(v >> 8, v);
        return b(v >> 8, v, Scd41Minimal.crc8(r, 0, 2));
    }

    static byte[] words(int... ws) {
        byte[] out = new byte[3 * ws.length];
        for (int i = 0; i < ws.length; i++) System.arraycopy(word(ws[i]), 0, out, 3 * i, 3);
        return out;
    }

    static byte[] cmd(int c) { return b(c >> 8, c); }

    static byte[] cmd(int c, int a) {
        byte[] w = word(a);
        return b(c >> 8, c, w[0], w[1], w[2]);
    }

    static final byte[] STOP = cmd(0x3F86);
    static final byte[] START = cmd(0x21B1);
    static final byte[] START_LP = cmd(0x21AC);

    static void expect(MockConnection c, byte[]... want) {
        List<byte[]> w = new ArrayList<>(c.writes());
        assertEquals(want.length, w.size(), "write count");
        for (int i = 0; i < want.length; i++) assertArrayEquals(want[i], w.get(i), "write " + i);
        c.writes().clear();
    }

    static byte[] last(MockConnection c, int k) { return c.writes().get(c.writes().size() - k); }

    static FastScd41 full(MockConnection c) throws IOException {
        FastScd41 s = new FastScd41(c);
        assertTrue(c.writes().isEmpty());
        c.queueRead(words(0x1234, 0x5678, 0x9ABC));
        s.init();
        expect(c, STOP, cmd(0x3682), START);
        return s;
    }

    @Test
    void crc() {
        assertEquals(0x92, Scd41Minimal.crc8(b(0xBE, 0xEF), 0, 2));
        assertEquals(0x48, Scd41Minimal.crc8(b(0x07, 0xE6), 0, 2));
    }

    @Test
    void readPollsAndConverts() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        c.queueRead(word(0));
        c.queueRead(word(0x8000));
        c.queueRead(word(0x8006));
        c.queueRead(b(0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C));
        Scd41Minimal.Measurement m = s.read();
        assertEquals(500.0, m.co2Ppm());
        assertEquals(25.0, m.temperatureC(), 0.01);
        assertEquals(37.0, m.humidityRh(), 0.01);
        expect(c, cmd(0xE4B8), cmd(0xE4B8), cmd(0xE4B8), cmd(0xEC05));

        c.queueRead(word(1)); c.queueRead(words(812, 0x6667, 0x5EB9));
        assertEquals(812.0, s.readCo2());
        c.queueRead(word(1)); c.queueRead(words(400, 0, 0x5EB9));
        assertEquals(-45.0, s.readTemperature());
        c.queueRead(word(1)); c.queueRead(words(400, 0x6667, 0x8000));
        assertEquals(50.0, s.readHumidity());
        c.queueRead(word(0x07FF));
        assertTrue(s.dataReady());
        c.queueRead(word(0xF800));
        assertFalse(s.dataReady());
        c.writes().clear();
        c.queueRead(words(1000, 0x6667, 0x5EB9));
        assertEquals(1000.0, s.readMeasurement().co2Ppm());
        expect(c, cmd(0xEC05));
    }

    @Test
    void errorsAndTimeout() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        byte[] bad = words(1, 2, 3);
        bad[8] ^= 1;
        c.queueRead(bad);
        assertThrows(Scd41Minimal.Scd41Exception.class, s::readMeasurement);
        c.queueRead(b(0, 1));
        assertThrows(Scd41Minimal.Scd41Exception.class, () -> s.readWord(0xE4B8));
        s.clock = 0;
        for (int i = 0; i < 80; i++) c.queueRead(word(0));
        assertThrows(Scd41Minimal.Scd41Exception.class, s::read);
        assertTrue(s.clock >= 6000 && s.clock < 6300, "timeout after " + s.clock);
    }

    @Test
    void settingsStopAndRestart() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        s.setTemperatureOffset(5.4);
        expect(c, STOP, cmd(0x241D, 0x07E6), START);
        c.queueRead(word(1498));
        assertEquals(4.0, s.getTemperatureOffset(), 0.01);
        assertThrows(IllegalArgumentException.class, () -> s.setTemperatureOffset(-0.5));
        assertThrows(IllegalArgumentException.class, () -> s.setTemperatureOffset(175.0));
        c.writes().clear();
        s.setAltitude(520);
        expect(c, STOP, cmd(0x2427, 520), START);
        c.queueRead(word(520));
        assertEquals(520, s.getAltitude());
        assertThrows(IllegalArgumentException.class, () -> s.setAltitude(65536));
        c.writes().clear();
        s.setAmbientPressure(101325);
        s.setAmbientPressure(101350);
        expect(c, cmd(0xE000, 1013), cmd(0xE000, 1014));
        assertThrows(IllegalArgumentException.class, () -> s.setAmbientPressure(-1));
        assertThrows(IllegalArgumentException.class, () -> s.setAmbientPressure(6553550));
        s.setAutoCalibration(false);
        s.setAutoCalibration(true);
        expect(c, STOP, cmd(0x2416, 0), START, STOP, cmd(0x2416, 1), START);
        c.queueRead(word(1));
        assertTrue(s.getAutoCalibration());
        c.queueRead(word(0));
        assertFalse(s.getAutoCalibration());
    }

    @Test
    void forcedRecalibration() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        c.queueRead(word(0x8000 - 20));
        assertEquals(-20, s.forceRecalibration(420));
        expect(c, STOP, cmd(0x362F, 420), START);
        c.queueRead(word(0xFFFF));
        assertThrows(Scd41Minimal.Scd41Exception.class, () -> s.forceRecalibration(420));
        assertArrayEquals(START, last(c, 1));
        assertThrows(IllegalArgumentException.class, () -> s.forceRecalibration(65536));
    }

    @Test
    void maintenance() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        c.queueRead(words(0x1234, 0x5678, 0x9ABC));
        assertEquals(0x123456789ABCL, s.serialNumber());
        c.queueRead(word(0));
        assertTrue(s.selfTest());
        c.queueRead(word(1));
        assertFalse(s.selfTest());
        c.writes().clear();
        s.persistSettings();
        s.factoryReset();
        s.reinit();
        expect(c, STOP, cmd(0x3615), START, STOP, cmd(0x3632), START, STOP, cmd(0x3646), START);
    }

    @Test
    void modes() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        s.startLowPowerPeriodic();
        s.setAltitude(0);
        expect(c, STOP, START_LP, STOP, cmd(0x2427, 0), START_LP);
        s.stopPeriodic();
        s.setAltitude(100);
        s.startPeriodic();
        expect(c, STOP, cmd(0x2427, 100), START);
    }

    @Test
    void singleShot() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        c.queueRead(words(650, 0x6667, 0x5EB9));
        s.clock = 0;
        Scd41Minimal.Measurement m = s.measureSingleShot();
        assertEquals(650.0, m.co2Ppm());
        assertEquals(25.0, m.temperatureC(), 0.01);
        assertEquals(37.0, m.humidityRh(), 0.01);
        assertTrue(s.clock >= 5500);
        expect(c, STOP, cmd(0x219D), cmd(0xEC05), START);
        c.queueRead(words(0, 0x6667, 0x8000));
        Scd41Full.RhtMeasurement r = s.measureSingleShotRhtOnly();
        assertEquals(25.0, r.temperatureC(), 0.01);
        assertEquals(50.0, r.humidityRh());
        expect(c, STOP, cmd(0x2196), cmd(0xEC05), START);
        s.stopPeriodic();
        c.writes().clear();
        c.queueRead(words(700, 0x6667, 0x5EB9));
        assertEquals(700.0, s.measureSingleShot().co2Ppm());
        expect(c, cmd(0x219D), cmd(0xEC05));
        byte[] bad = words(1, 2, 3);
        bad[2] ^= 1;
        c.queueRead(bad);
        assertThrows(Scd41Minimal.Scd41Exception.class, s::measureSingleShot);
    }

    @Test
    void rawAccess() throws IOException {
        MockConnection c = new MockConnection();
        FastScd41 s = full(c);
        c.queueRead(word(0xBEEF));
        assertEquals(0xBEEF, s.readWord(0x1234));
        s.writeWord(0x2427, 0xBEEF);
        expect(c, cmd(0x1234), b(0x24, 0x27, 0xBE, 0xEF, 0x92));
        assertThrows(IllegalArgumentException.class, () -> s.writeWord(0x10000, 0));
        assertThrows(IllegalArgumentException.class, () -> s.readWord(-1));
    }
}
