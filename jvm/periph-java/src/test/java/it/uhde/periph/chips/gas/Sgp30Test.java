package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Sgp30Test {

    /** Driver that records its waits instead of sleeping. */
    static class FastSgp30 extends Sgp30Full {
        final List<Long> waits = new ArrayList<>();
        FastSgp30(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) { waits.add(ms); }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    static byte[] words(int... ws) {
        byte[] out = new byte[3 * ws.length];
        for (int i = 0; i < ws.length; i++) {
            out[3 * i] = (byte) (ws[i] >> 8);
            out[3 * i + 1] = (byte) ws[i];
            out[3 * i + 2] = (byte) Sgp30Minimal.crc8(out, 3 * i, 2);
        }
        return out;
    }

    static byte[] cmd(int c, int... args) {
        byte[] w = words(args);
        byte[] out = new byte[2 + w.length];
        out[0] = (byte) (c >> 8);
        out[1] = (byte) c;
        System.arraycopy(w, 0, out, 2, w.length);
        return out;
    }

    static void expect(MockConnection c, byte[]... want) {
        List<byte[]> w = new ArrayList<>(c.writes());
        assertEquals(want.length, w.size(), "write count");
        for (int i = 0; i < want.length; i++) assertArrayEquals(want[i], w.get(i), "write " + i);
        c.writes().clear();
    }

    static FastSgp30 full(MockConnection c) throws IOException {
        FastSgp30 s = new FastSgp30(c);
        assertTrue(c.writes().isEmpty());
        c.queueRead(words(0x0000, 0x0123, 0x4567));
        s.init();
        expect(c, cmd(0x3682), cmd(0x2003));
        assertEquals(List.of(1L, 10L), s.waits);
        s.waits.clear();
        return s;
    }

    @Test
    void crc() {
        assertEquals(0x92, Sgp30Minimal.crc8(b(0xBE, 0xEF), 0, 2));
    }

    @Test
    void readAndErrors() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp30 s = full(c);
        c.queueRead(words(400, 0));
        assertEquals(new Sgp30Minimal.Measurement(400, 0), s.read());
        expect(c, cmd(0x2008));
        assertEquals(List.of(12L), s.waits);
        c.queueRead(words(60000, 5));
        assertEquals(60000, s.readCo2eq());
        c.queueRead(words(400, 60000));
        assertEquals(60000, s.readTvoc());
        byte[] bad = words(812, 1234);
        bad[5] ^= (byte) 0xFF;
        c.queueRead(bad);
        assertThrows(Sgp30Minimal.Sgp30Exception.class, s::read);
        c.queueRead(words(812));
        assertThrows(Sgp30Minimal.Sgp30Exception.class, s::read);
        c.writes().clear();
        c.queueRead(words(13600, 18200));
        assertEquals(new Sgp30Full.RawSignals(13600, 18200), s.readRaw());
        expect(c, cmd(0x2050));
    }

    @Test
    void baselineSwapsOrder() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp30 s = full(c);
        c.queueRead(words(0x8A3C, 0x91B2));
        Sgp30Full.Baseline base = s.getBaseline();
        assertEquals(new Sgp30Full.Baseline(0x8A3C, 0x91B2), base);
        s.setBaseline(base.co2eq(), base.tvoc());
        expect(c, cmd(0x2015), cmd(0x201E, 0x91B2, 0x8A3C));
        assertThrows(IllegalArgumentException.class, () -> s.setBaseline(0x10000, 0));
    }

    @Test
    void humidity() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp30 s = full(c);
        s.setHumidity(15.5);
        s.setHumidity(0);
        s.setHumidity(11.57);
        s.setHumidity(255.996);
        expect(c, cmd(0x2061, 0x0F80), cmd(0x2061, 0), cmd(0x2061, 0x0B92), cmd(0x2061, 0xFFFF));
        assertThrows(IllegalArgumentException.class, () -> s.setHumidity(256));
        assertThrows(IllegalArgumentException.class, () -> s.setHumidity(-1));
        double ah = Sgp30Minimal.absoluteHumidity(50, 25);
        assertEquals(11.5, ah, 0.1);
        assertEquals(ah, s.setHumidityFromRh(50, 25), 1e-12);
        expect(c, cmd(0x2061, (int) Math.floor(ah * 256 + 0.5)));
    }

    @Test
    void diagnosticsAndReset() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp30 s = full(c);
        s.initAirQuality();
        c.queueRead(words(0xD400));
        assertTrue(s.selfTest());
        c.queueRead(words(0));
        assertFalse(s.selfTest());
        assertEquals(220L, s.waits.get(1));
        c.queueRead(words(0x0020));
        assertEquals(0x0020, s.featureSet());
        c.queueRead(words(0x0000, 0x0123, 0x4567));
        assertEquals(0x000001234567L, s.serialId());
        c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF));
        assertEquals(0xFFFFFFFFFFFFL, s.serialId());
        expect(c, cmd(0x2003), cmd(0x2032), cmd(0x2032), cmd(0x202F), cmd(0x3682), cmd(0x3682));
        MockConnection gc = new MockConnection();
        s.softReset(gc);
        expect(gc, b(0x06));
        expect(c, cmd(0x2003));
        assertThrows(Sgp30Minimal.Sgp30Exception.class, () -> s.softReset(null));
    }

    @Test
    void rawAccess() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp30 s = full(c);
        c.queueRead(words(0xBEEF));
        assertEquals(0xBEEF, s.readWord(0x202F));
        s.writeCommand(0x2061, b(0xBE, 0xEF));
        s.writeCommand(0x2003, new byte[0]);
        expect(c, cmd(0x202F), b(0x20, 0x61, 0xBE, 0xEF, 0x92), b(0x20, 0x03));
        assertThrows(IllegalArgumentException.class, () -> s.writeCommand(0x2061, b(1)));
        assertThrows(IllegalArgumentException.class, () -> s.readWord(0x10000));
    }
}
