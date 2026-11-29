package it.uhde.periph.chips.comms;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TEA5767Test {

    // Bit constants mirrored from TEA5767Minimal (protected there, re-declared
    // here to build expected values).
    private static final int MUTE = 0x80, SM = 0x40;
    private static final int SUD = 0x80, MS = 0x08, MR = 0x04, ML = 0x02;
    private static final int STBY = 0x40, BL = 0x20, SMUTE = 0x08, HCC = 0x04, SNC = 0x02;
    private static final int PLLREF = 0x80, DTC = 0x40;
    private static final int RF = 0x80, BLF = 0x40, STEREO = 0x80;

    // Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
    private static final int[] INIT = {0x2F, 0xCA, 0x50, 0x1E, 0x00};
    private static final int[] INIT_UP = {0x2F, 0xCA, SUD | 0x50, 0x1E, 0x00};

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] status(int pll, boolean rf, boolean blf, boolean stereo, int ifCount, int level) {
        return b((rf ? RF : 0) | (blf ? BLF : 0) | ((pll >> 8) & 0x3F), pll & 0xFF,
                (stereo ? STEREO : 0) | ifCount, level << 4, 0);
    }

    private static byte[] ok(int pll) {
        return status(pll, true, false, false, 0x37, 0);
    }

    private static byte[] withPll(int[] w, int pll) {
        int[] o = w.clone();
        o[0] = (o[0] & 0xC0) | (pll >> 8);
        o[1] = pll & 0xFF;
        return b(o);
    }

    private record Fixture(MockConnection conn, TEA5767Full fm) {
        byte[] last() {
            return conn.writes().get(conn.writes().size() - 1);
        }
    }

    private static Fixture make() throws IOException {
        MockConnection conn = new MockConnection();
        conn.queueRead(ok(0x2FCA));
        return new Fixture(conn, new TEA5767Full(conn));
    }

    @Test
    void pllConversion() {
        assertEquals(12234, TEA5767Minimal.freqToPll(100.0, true, TEA5767Minimal.CLOCK_32K));
        assertEquals(10709, TEA5767Minimal.freqToPll(87.5, true, TEA5767Minimal.CLOCK_32K));
        assertEquals(12247, TEA5767Minimal.freqToPll(100.1, true, TEA5767Minimal.CLOCK_32K));
        assertEquals(8018, TEA5767Minimal.freqToPll(100.0, true, TEA5767Minimal.CLOCK_13M));
        assertEquals(12180, TEA5767Minimal.freqToPll(100.0, false, TEA5767Minimal.CLOCK_32K));
        assertEquals(101.1, TEA5767Minimal.pllToFreq(12369, true, TEA5767Minimal.CLOCK_32K), 1e-9);
    }

    @Test
    void initAndFrequency() throws IOException {
        Fixture f = make();
        assertEquals(1, f.conn().writes().size());
        assertArrayEquals(b(INIT), f.conn().writes().get(0));
        f.conn().queueRead(ok(0x2FCA));
        assertEquals(100.0, f.fm().frequency(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> new TEA5767Minimal(new MockConnection(), 75.0));
    }

    @Test
    void setFrequency() throws IOException {
        Fixture f = make();
        f.conn().queueRead(ok(10709));
        f.fm().setFrequency(87.5);
        assertArrayEquals(withPll(INIT, 10709), f.last());
        int n = f.conn().writes().size();
        assertThrows(IllegalArgumentException.class, () -> f.fm().setFrequency(110.0));
        assertEquals(n, f.conn().writes().size());
    }

    @Test
    void mute() throws IOException {
        Fixture f = make();
        f.fm().mute(true);
        assertArrayEquals(b(0x2F | MUTE, 0xCA, 0x50, 0x1E, 0x00), f.last());
        f.fm().mute(false);
        assertArrayEquals(b(INIT), f.last());
    }

    @Test
    void seekUpFound() throws IOException {
        Fixture f = make();
        f.conn().queueRead(ok(12369));
        f.conn().queueRead(ok(12369));
        Double found = f.fm().seek(true);
        int start = 12247; // 100.1 MHz
        assertArrayEquals(b(SM | MUTE | (start >> 8), start & 0xFF, SUD | 0x50, 0x1E, 0x00), f.conn().writes().get(1));
        assertArrayEquals(withPll(INIT_UP, 12369), f.conn().writes().get(2));
        assertEquals(101.1, found, 1e-9);
    }

    @Test
    void seekDown() throws IOException {
        Fixture f = make();
        f.conn().queueRead(ok(12369));
        f.conn().queueRead(ok(12369));
        f.fm().seek(false);
        int start = 12222; // 99.9 MHz
        assertArrayEquals(b(SM | MUTE | (start >> 8), start & 0xFF, 0x50, 0x1E, 0x00), f.conn().writes().get(1));
    }

    @Test
    void seekBandLimit() throws IOException {
        Fixture f = make();
        f.conn().queueRead(status(13211, true, true, false, 0x37, 0));
        f.conn().queueRead(ok(0x2FCA));
        assertNull(f.fm().seek(true));
        assertArrayEquals(b(INIT_UP), f.last());
    }

    @Test
    void seekKeepsMute() throws IOException {
        Fixture f = make();
        f.fm().mute(true);
        f.conn().queueRead(ok(12369));
        f.conn().queueRead(ok(12369));
        f.fm().seek(true);
        assertTrue((f.last()[0] & MUTE) != 0);
    }

    @Test
    void configureClocks() throws IOException {
        Fixture f = make();
        f.conn().queueRead(ok(8018));
        f.fm().configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_13M, true,
                TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID);
        assertArrayEquals(b(8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, 0x00), f.last());
        f.conn().queueRead(ok(8018));
        assertEquals(100.0, f.fm().frequency(), 1e-9);
        f.conn().queueRead(ok(8018));
        f.fm().configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_6M5, true,
                TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID);
        assertArrayEquals(b(8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, PLLREF), f.last());
    }

    @Test
    void configureLowSideJapan() throws IOException {
        Fixture f = make();
        f.conn().queueRead(ok(12180));
        f.fm().configure(TEA5767Full.BAND_JAPAN, TEA5767Full.CLOCK_32K, false,
                TEA5767Full.DE_EMPHASIS_75US, TEA5767Full.SSL_HIGH);
        assertArrayEquals(b(12180 >> 8, 12180 & 0xFF, 0x60, 0x1E | BL, DTC), f.last());
        f.conn().queueRead(ok(12180));
        assertEquals(100.0, f.fm().frequency(), 1e-9);
        int n = f.conn().writes().size();
        assertThrows(IllegalArgumentException.class, () -> f.fm().configure(0, 0, true, 0, 0));
        assertEquals(n, f.conn().writes().size());
    }

    @Test
    void audioSetters() throws IOException {
        Fixture f = make();
        int[] w = INIT.clone();
        f.fm().setMono(true);
        w[2] |= MS;
        assertArrayEquals(b(w), f.last());
        f.fm().setChannelMute(true, false);
        w[2] |= ML;
        assertArrayEquals(b(w), f.last());
        f.fm().setChannelMute(false, true);
        w[2] = (w[2] & ~ML) | MR;
        assertArrayEquals(b(w), f.last());
        f.fm().setSoftMute(false);
        w[3] &= ~SMUTE;
        assertArrayEquals(b(w), f.last());
        f.fm().setHighCutControl(false);
        w[3] &= ~HCC;
        assertArrayEquals(b(w), f.last());
        f.fm().setStereoNoiseCancel(false);
        w[3] &= ~SNC;
        assertArrayEquals(b(w), f.last());
    }

    @Test
    void portsAndIndicator() throws IOException {
        Fixture f = make();
        f.fm().setPort(1, true);
        assertArrayEquals(b(0x2F, 0xCA, 0x51, 0x1E, 0x00), f.last());
        f.fm().setPort(2, true);
        assertArrayEquals(b(0x2F, 0xCA, 0x51, 0x9E, 0x00), f.last());
        f.fm().setSearchIndicator(true);
        assertArrayEquals(b(0x2F, 0xCA, 0x51, 0x9F, 0x00), f.last());
        assertThrows(IllegalArgumentException.class, () -> f.fm().setPort(3, true));
    }

    @Test
    void standbyCycle() throws IOException {
        Fixture f = make();
        f.fm().standby(true);
        assertArrayEquals(b(0x2F, 0xCA, 0x50, 0x1E | STBY, 0x00), f.last());
        f.conn().queueRead(ok(0x2FCA));
        f.fm().standby(false);
        assertArrayEquals(b(INIT), f.last());
    }

    @Test
    void statusAccessors() throws IOException {
        Fixture f = make();
        f.conn().queueRead(status(0x2FCA, false, false, false, 0x37, 0));
        assertFalse(f.fm().isReady());
        f.conn().queueRead(status(0x2FCA, true, true, false, 0x37, 0));
        assertTrue(f.fm().bandLimitReached());
        f.conn().queueRead(status(0x2FCA, true, false, true, 0x37, 0));
        assertTrue(f.fm().isStereo());
        f.conn().queueRead(status(0x2FCA, true, false, false, 0x37, 11));
        assertEquals(11, f.fm().signalLevel());
        f.conn().queueRead(status(0x2FCA, true, false, false, 0x36, 0));
        assertEquals(0x36, f.fm().ifCounter());
        f.conn().queueRead(status(12369, true, false, true, 0x38, 9));
        TEA5767Full.Status s = f.fm().readStatus();
        assertEquals(101.1, s.frequencyMhz(), 1e-9);
        assertTrue(s.ready());
        assertFalse(s.bandLimit());
        assertTrue(s.stereo());
        assertEquals(9, s.signalLevel());
        assertEquals(0x38, s.ifCounter());
    }
}
