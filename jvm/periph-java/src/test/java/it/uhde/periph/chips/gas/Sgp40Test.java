package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Sgp40Test {

    /** Driver that records its waits instead of sleeping. */
    static class FastSgp40 extends Sgp40Full {
        final List<Long> waits = new ArrayList<>();
        FastSgp40(MockConnection c) { super(c); }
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
            out[3 * i + 2] = (byte) Sgp40Minimal.crc8(out, 3 * i, 2);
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

    static FastSgp40 full(MockConnection c) throws IOException {
        FastSgp40 s = new FastSgp40(c);
        assertTrue(c.writes().isEmpty());
        c.queueRead(words(0x0000, 0x0123, 0x4567));
        s.init();
        expect(c, cmd(0x3682));
        s.waits.clear();
        return s;
    }

    static final byte[] DEFAULT_CMD = cmd(0x260F, 0x8000, 0x6666);

    @Test
    void crc() {
        assertEquals(0x92, Sgp40Minimal.crc8(b(0xBE, 0xEF), 0, 2));
        assertEquals(0xA2, Sgp40Minimal.crc8(b(0x80, 0x00), 0, 2));
        assertEquals(0x93, Sgp40Minimal.crc8(b(0x66, 0x66), 0, 2));
        assertEquals(0x81, Sgp40Minimal.crc8(b(0x00, 0x00), 0, 2));
        assertEquals(0xAC, Sgp40Minimal.crc8(b(0xFF, 0xFF), 0, 2));
    }

    @Test
    void readAndErrors() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp40 s = full(c);
        c.queueRead(words(30000));
        assertEquals(new Sgp40Minimal.Measurement(30000, 0), s.read());
        expect(c, DEFAULT_CMD);
        assertEquals(List.of(30L), s.waits);
        byte[] bad = words(31000);
        bad[2] ^= 0xFF;
        c.queueRead(bad);
        assertThrows(Sgp40Minimal.Sgp40Exception.class, s::read);
        c.queueRead(b(0x79, 0x18));
        assertThrows(Sgp40Minimal.Sgp40Exception.class, s::read);
    }

    @Test
    void gasIndexAlgorithm() {
        Sgp40Minimal.GasIndexAlgorithm a = new Sgp40Minimal.GasIndexAlgorithm();
        for (int i = 0; i < 46; i++) assertEquals(0, a.process(30000), "blackout " + i);
        for (int i = 0; i < 300; i++) {
            int v = a.process(30000);
            assertTrue(v >= 1 && v <= 500, "index " + v);
        }
        Sgp40Minimal.GasIndexAlgorithm b = new Sgp40Minimal.GasIndexAlgorithm();
        for (int i = 0; i < 1500; i++) b.process(30000);
        int steady = b.process(30000);
        assertTrue(steady >= 50 && steady <= 150, "steady state " + steady);
        int drop = 0;
        for (int i = 0; i < 120; i++) drop = b.process(25000);
        assertTrue(drop > steady, "a VOC event must raise the index");
        b.reset();
        assertEquals(0, b.process(30000));
    }

    @Test
    void compensation() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp40 s = full(c);
        c.queueRead(words(31000));
        assertEquals(31000, s.readRaw());
        expect(c, DEFAULT_CMD);
        c.queueRead(words(31000));
        s.readRaw(50, 25);
        c.queueRead(words(31000));
        s.readRaw(100, 130);
        c.queueRead(words(31000));
        s.readRaw(0, -45);
        c.queueRead(words(31000));
        s.readRaw(150, 200);
        c.queueRead(words(31000));
        s.readRaw(45, 22.5);
        expect(c, DEFAULT_CMD, cmd(0x260F, 0xFFFF, 0xFFFF), cmd(0x260F, 0, 0), cmd(0x260F, 0xFFFF, 0xFFFF),
                cmd(0x260F, 29491, 25278));

        s.setCompensation(45, 22.5);
        c.queueRead(words(31000));
        s.readRaw();
        c.queueRead(words(31000));
        s.read();
        c.queueRead(words(31000));
        s.readVocIndex();
        byte[] live = cmd(0x260F, 29491, 25278);
        expect(c, live, live, live);
        s.clearCompensation();
        c.queueRead(words(31000));
        s.readRaw();
        expect(c, DEFAULT_CMD);
    }

    @Test
    void indexBlackoutAndReset() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp40 s = full(c);
        for (int i = 0; i < 46; i++) {
            c.queueRead(words(30000));
            assertEquals(0, s.readVocIndex(), "blackout " + i);
        }
        c.queueRead(words(30000));
        int v = s.readVocIndex();
        assertTrue(v >= 1 && v <= 500);
        c.queueRead(words(30000));
        v = s.readVocIndex(50, 25);
        assertTrue(v >= 1 && v <= 500);
        s.resetAlgorithm();
        c.queueRead(words(30000));
        assertEquals(0, s.readVocIndex());
    }

    @Test
    void diagnosticsAndReset() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp40 s = full(c);
        c.queueRead(words(0xD400));
        assertTrue(s.selfTest());
        assertEquals(320L, s.waits.get(0));
        c.queueRead(words(0x4B00));
        assertFalse(s.selfTest());
        c.queueRead(words(0xD4FF));
        assertTrue(s.selfTest());
        s.heaterOff();
        c.queueRead(words(0x0000, 0x0123, 0x4567));
        assertEquals(0x000001234567L, s.serialNumber());
        c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF));
        assertEquals(0xFFFFFFFFFFFFL, s.serialNumber());
        expect(c, cmd(0x280E), cmd(0x280E), cmd(0x280E), cmd(0x3615), cmd(0x3682), cmd(0x3682));
        MockConnection gc = new MockConnection();
        s.softReset(gc);
        expect(gc, b(0x06));
        expect(c);
        assertThrows(Sgp40Minimal.Sgp40Exception.class, () -> s.softReset(null));
    }

    @Test
    void rawAccess() throws IOException {
        MockConnection c = new MockConnection();
        FastSgp40 s = full(c);
        c.queueRead(words(0xBEEF));
        assertEquals(0xBEEF, s.readWord(0x3682));
        s.writeCommand(0x260F, b(0xBE, 0xEF));
        s.writeCommand(0x3615, new byte[0]);
        expect(c, cmd(0x3682), b(0x26, 0x0F, 0xBE, 0xEF, 0x92), b(0x36, 0x15));
        assertThrows(IllegalArgumentException.class, () -> s.writeCommand(0x260F, b(1)));
        assertThrows(IllegalArgumentException.class, () -> s.readWord(0x10000));
    }
}
