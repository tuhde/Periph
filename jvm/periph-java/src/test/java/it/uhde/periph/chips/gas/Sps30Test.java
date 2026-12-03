package it.uhde.periph.chips.gas;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Sps30Test {

    /** Driver that records its waits instead of sleeping. */
    static class FastSps30 extends Sps30Full {
        final List<Long> waits = new ArrayList<>();
        FastSps30(MockConnection c) { super(c); }
        @Override protected void sleep(long ms) { waits.add(ms); }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length];
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i];
        return r;
    }

    /** Splits data into 2-byte words, each followed by its CRC. */
    static byte[] words(byte[] data) {
        byte[] out = new byte[data.length / 2 * 3];
        for (int i = 0; i < data.length / 2; i++) {
            out[3 * i] = data[2 * i];
            out[3 * i + 1] = data[2 * i + 1];
            out[3 * i + 2] = (byte) Sps30Minimal.crc8(data, 2 * i, 2);
        }
        return out;
    }

    static byte[] ptr(int p, byte... data) {
        byte[] w = words(data);
        byte[] out = new byte[2 + w.length];
        out[0] = (byte) (p >> 8);
        out[1] = (byte) p;
        System.arraycopy(w, 0, out, 2, w.length);
        return out;
    }

    static byte[] string(String s) {
        byte[] raw = new byte[32];
        byte[] t = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(t, 0, raw, 0, t.length);
        return words(raw);
    }

    static byte[] measured() {
        ByteBuffer bb = ByteBuffer.allocate(40);
        for (float v : new float[] {1.5f, 2.25f, 3.0f, 4.75f, 10.0f, 12.5f, 13.0f, 13.5f, 14.0f, 0.5f}) bb.putFloat(v);
        return words(bb.array());
    }

    static final byte[] READY = words(b(0x00, 0x01));
    static final byte[] NOT_READY = words(b(0x00, 0x00));
    static final byte[] START = b(0x00, 0x10, 0x03, 0x00, 0xAC);

    static void expect(MockConnection c, byte[]... want) {
        List<byte[]> w = new ArrayList<>(c.writes());
        assertEquals(want.length, w.size(), "write count");
        for (int i = 0; i < want.length; i++) assertArrayEquals(want[i], w.get(i), "write " + i);
        c.writes().clear();
    }

    static FastSps30 full(MockConnection c) throws IOException {
        FastSps30 s = new FastSps30(c);
        assertTrue(c.writes().isEmpty());
        c.queueRead(string("00080000"));
        s.init();
        expect(c, ptr(0xD025), START);
        assertEquals(List.of(20L), s.waits);
        s.waits.clear();
        return s;
    }

    @Test
    void crc() {
        assertEquals(0x92, Sps30Minimal.crc8(b(0xBE, 0xEF), 0, 2));
        assertEquals(0xAC, Sps30Minimal.crc8(b(0x03, 0x00), 0, 2));
        assertEquals(0x81, Sps30Minimal.crc8(b(0x00, 0x00), 0, 2));
    }

    @Test
    void read() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        c.queueRead(READY);
        c.queueRead(measured());
        assertEquals(new Sps30Minimal.Mass(1.5, 2.25, 3.0, 4.75), s.read());
        expect(c, ptr(0x0202), ptr(0x0300));
        assertTrue(s.waits.isEmpty());

        c.queueRead(NOT_READY);
        c.queueRead(NOT_READY);
        c.queueRead(READY);
        c.queueRead(measured());
        s.read();
        expect(c, ptr(0x0202), ptr(0x0202), ptr(0x0202), ptr(0x0300));
        assertEquals(List.of(100L, 100L), s.waits);
    }

    @Test
    void readErrors() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        for (int i = 0; i < 40; i++) c.queueRead(NOT_READY);
        assertThrows(Sps30Minimal.Sps30Exception.class, s::read);
        assertEquals(4000L, s.waits.stream().mapToLong(Long::longValue).sum());
        byte[] bad = measured();
        bad[58] ^= 0x01;
        c.queueRead(READY);
        c.queueRead(bad);
        assertThrows(Sps30Minimal.Sps30Exception.class, s::read);
        c.queueRead(READY);
        c.queueRead(new byte[30]);
        assertThrows(Sps30Minimal.Sps30Exception.class, s::read);
    }

    @Test
    void initCrcErrorDoesNotStart() {
        MockConnection c = new MockConnection();
        FastSps30 s = new FastSps30(c);
        byte[] bad = string("00080000");
        bad[2] ^= (byte) 0xFF;
        c.queueRead(bad);
        assertThrows(Sps30Minimal.Sps30Exception.class, s::init);
        assertEquals(1, c.writes().size());
    }

    @Test
    void readAllAndNumber() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        c.queueRead(READY);
        c.queueRead(measured());
        Sps30Minimal.Measurement m = s.readAll();
        assertEquals(new Sps30Minimal.Mass(1.5, 2.25, 3.0, 4.75), m.mass());
        assertEquals(new Sps30Minimal.NumberConcentration(10.0, 12.5, 13.0, 13.5, 14.0), m.number());
        assertEquals(0.5, m.typicalSizeUm());
        c.queueRead(READY);
        c.queueRead(measured());
        assertEquals(new Sps30Minimal.NumberConcentration(10.0, 12.5, 13.0, 13.5, 14.0), s.readNumberConcentration());
    }

    @Test
    void dataReady() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        c.queueRead(READY);
        c.queueRead(NOT_READY);
        c.queueRead(words(b(0x01, 0x00)));
        assertTrue(s.dataReady());
        assertFalse(s.dataReady());
        assertFalse(s.dataReady());
        expect(c, ptr(0x0202), ptr(0x0202), ptr(0x0202));
    }

    @Test
    void startStop() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        s.stop();
        s.start();
        expect(c, ptr(0x0104), START);
        assertEquals(List.of(20L, 20L), s.waits);
    }

    @Test
    void cleaningInterval() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        s.setCleaningInterval(345600);
        s.setCleaningInterval(0xFFFFFFFFL);
        s.setCleaningInterval(0);
        expect(c, ptr(0x8004, b(0x00, 0x05, 0x46, 0x00)), ptr(0x8004, b(0xFF, 0xFF, 0xFF, 0xFF)), ptr(0x8004, b(0, 0, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> s.setCleaningInterval(1L << 32));
        assertThrows(IllegalArgumentException.class, () -> s.setCleaningInterval(-1));
        c.queueRead(words(b(0x00, 0x09, 0x3A, 0x80)));
        assertEquals(604800L, s.getCleaningInterval());
        c.queueRead(words(b(0xFF, 0xFF, 0xFF, 0xFF)));
        assertEquals(0xFFFFFFFFL, s.getCleaningInterval());
        expect(c, ptr(0x8004), ptr(0x8004));
    }

    @Test
    void fanCleaningAndReset() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        s.startFanCleaning();
        s.reset();
        expect(c, ptr(0x5607), ptr(0xD304));
        assertEquals(List.of(10000L, 100L), s.waits);
    }

    @Test
    void identity() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        c.queueRead(string("00080000"));
        c.queueRead(string("AB12CD34EF56GH78"));
        c.queueRead(words("X".repeat(32).getBytes(StandardCharsets.US_ASCII)));
        assertEquals("00080000", s.articleCode());
        assertEquals("AB12CD34EF56GH78", s.serialNumber());
        assertEquals("X".repeat(32), s.serialNumber());
        expect(c, ptr(0xD025), ptr(0xD033), ptr(0xD033));
    }

    @Test
    void raw() throws IOException {
        MockConnection c = new MockConnection();
        FastSps30 s = full(c);
        c.queueRead(words(b(0xBE, 0xEF)));
        assertArrayEquals(b(0xBE, 0xEF), s.readWord(0x0202));
        c.queueRead(b(0xBE, 0xEF, 0x00));
        assertThrows(Sps30Minimal.Sps30Exception.class, () -> s.readWord(0x0202));
        assertThrows(IllegalArgumentException.class, () -> s.readWord(0x10000));
        s.writeCommand(0x0010, b(0x03, 0x00));
        s.writeCommand(0x0104);
        assertThrows(IllegalArgumentException.class, () -> s.writeCommand(0x0010, b(0x03)));
        expect(c, ptr(0x0202), ptr(0x0202), START, b(0x01, 0x04));
    }
}
