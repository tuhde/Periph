package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SH1107Test {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    private static byte[] last(MockConnection c) {
        return c.writes().get(c.writes().size() - 1);
    }

    private static final byte[] SETUP = bytes(0x00, 0xAE, 0xD5, 0x50, 0xA8, 0x7F, 0xD3, 0x00, 0xDC, 0x00, 0xA0, 0xC0,
            0x81, 0x80, 0xD9, 0x22, 0xDB, 0x35, 0x20, 0xA4, 0xA6);

    @Test
    void initSequence() throws Exception {
        MockConnection c = new MockConnection();
        SH1107Minimal lcd = new SH1107Minimal(c);
        assertEquals(128, lcd.width());
        assertEquals(128, lcd.height());
        assertArrayEquals(SETUP, c.writes().get(0));
        assertArrayEquals(bytes(0x00, 0xAD, 0x81), c.writes().get(1));
        assertArrayEquals(bytes(0x00, 0xB0, 0x00, 0x10), c.writes().get(2));
        int[] sizes = {31, 31, 31, 31, 4};
        for (int i = 0; i < 5; i++) {
            byte[] w = c.writes().get(3 + i);
            assertEquals(0x40, w[0]);
            assertEquals(sizes[i] + 1, w.length);
            for (int k = 1; k < w.length; k++) assertEquals(0, w[k]);
        }
        assertEquals(2 + 16 * 6 + 1, c.writes().size());
        assertArrayEquals(bytes(0x00, 0xBF, 0x00, 0x10), c.writes().get(2 + 15 * 6));
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
    }

    @Test
    void pixelsAndShow() throws Exception {
        MockConnection c = new MockConnection();
        SH1107Minimal lcd = new SH1107Minimal(c);
        int n0 = c.writes().size();
        lcd.setPixel(3, 10, true);
        lcd.setPixel(127, 127, true);
        lcd.setPixel(128, 0, true);
        lcd.setPixel(-1, 5, true);
        assertEquals(n0, c.writes().size());
        lcd.show();
        assertEquals(96, c.writes().size() - n0);
        assertArrayEquals(bytes(0x00, 0xB1, 0x00, 0x10), c.writes().get(n0 + 6));
        assertEquals(0x04, c.writes().get(n0 + 7)[1 + 3]);
        byte[] lastChunk = c.writes().get(n0 + 95);
        assertEquals((byte) 0x80, lastChunk[lastChunk.length - 1]);
        lcd.clear();
        n0 = c.writes().size();
        lcd.show();
        for (byte[] w : c.writes().subList(n0, c.writes().size())) {
            if (w[0] == 0x40) for (int k = 1; k < w.length; k++) assertEquals(0, w[k]);
        }
    }

    @Test
    void optionsAndValidation() throws Exception {
        MockConnection o = new MockConnection();
        new SH1107Minimal(o, 128, 64, false);
        assertArrayEquals(bytes(0x00, 0xAD, 0x80), o.writes().get(1));
        assertEquals((byte) 0xA8, o.writes().get(0)[4]);
        assertEquals(0x3F, o.writes().get(0)[5]);
        for (int[] a : new int[][] {{129, 128}, {128, 60}, {128, 136}, {0, 128}}) {
            MockConnection bad = new MockConnection();
            assertThrows(IllegalArgumentException.class, () -> new SH1107Minimal(bad, a[0], a[1], true));
            assertTrue(bad.writes().isEmpty());
        }
    }

    @Test
    void commands() throws Exception {
        MockConnection fc = new MockConnection();
        SH1107Full f = new SH1107Full(fc);
        f.setContrast(0x55);
        assertArrayEquals(bytes(0x00, 0x81, 0x55), last(fc));
        f.setDisplay(false);
        assertArrayEquals(bytes(0x00, 0xAE), last(fc));
        f.setDisplay(true);
        assertArrayEquals(bytes(0x00, 0xAF), last(fc));
        f.sleep();
        assertArrayEquals(bytes(0x00, 0xAE), last(fc));
        f.wake();
        assertArrayEquals(bytes(0x00, 0xAF), last(fc));
        f.setInvert(true);
        assertArrayEquals(bytes(0x00, 0xA7), last(fc));
        f.setInvert(false);
        assertArrayEquals(bytes(0x00, 0xA6), last(fc));
        f.setAllOn(true);
        assertArrayEquals(bytes(0x00, 0xA5), last(fc));
        f.setAllOn(false);
        assertArrayEquals(bytes(0x00, 0xA4), last(fc));
        f.setFlip(true, true);
        assertArrayEquals(bytes(0x00, 0xA1, 0xC8), last(fc));
        f.setFlip(false, true);
        assertArrayEquals(bytes(0x00, 0xA0, 0xC8), last(fc));
        f.setFlip(false, false);
        assertArrayEquals(bytes(0x00, 0xA0, 0xC0), last(fc));
        f.setStartLine(100);
        assertArrayEquals(bytes(0x00, 0xDC, 100), last(fc));
        f.setDisplayOffset(90);
        assertArrayEquals(bytes(0x00, 0xD3, 90), last(fc));
        f.setMultiplex(128);
        assertArrayEquals(bytes(0x00, 0xA8, 127), last(fc));
        f.setClock(3, 8);
        assertArrayEquals(bytes(0x00, 0xD5, 0x82), last(fc));
        f.setPrecharge(2, 5);
        assertArrayEquals(bytes(0x00, 0xD9, 0x52), last(fc));
        f.setVcomDeselect(0x40);
        assertArrayEquals(bytes(0x00, 0xDB, 0x40), last(fc));
        f.setDcdc(false);
        assertArrayEquals(bytes(0x00, 0xAD, 0x80), last(fc));
        f.setDcdc(true);
        assertArrayEquals(bytes(0x00, 0xAD, 0x81), last(fc));
        f.setDcdc(true, 5);
        assertArrayEquals(bytes(0x00, 0xAD, 0x8B), last(fc));
        assertThrows(IllegalArgumentException.class, () -> f.setDcdc(true, 8));
        f.setAddressingMode(true);
        assertArrayEquals(bytes(0x00, 0x21), last(fc));
        int v0 = fc.writes().size();
        f.setPixel(2, 9, true);
        f.show();
        assertEquals(128 * 2, fc.writes().size() - v0);
        assertArrayEquals(bytes(0x00, 0xB0, 0x02, 0x10), fc.writes().get(v0 + 4));
        byte[] col = fc.writes().get(v0 + 5);
        assertEquals(17, col.length);
        assertEquals(0x02, col[1 + 1]);
        f.setAddressingMode(false);
        assertArrayEquals(bytes(0x00, 0x20), last(fc));
        f.sendCommand(0xE3, 0xE3);
        assertArrayEquals(bytes(0x00, 0xE3, 0xE3), last(fc));
        int n0 = fc.writes().size();
        f.showPage(2);
        assertArrayEquals(bytes(0x00, 0xB2, 0x00, 0x10), fc.writes().get(n0));
        assertEquals(6, fc.writes().size() - n0);
        f.showPage(16);
        assertEquals(6, fc.writes().size() - n0);
    }

    @Test
    void drawing() throws Exception {
        SH1107Full f = new SH1107Full(new MockConnection());
        f.fill(true);
        assertTrue(f.getPixel(0, 0) && f.getPixel(127, 127));
        f.fill(false);
        assertFalse(f.getPixel(0, 0) || f.getPixel(-1, 0) || f.getPixel(0, 128));
        f.drawLine(0, 0, 9, 9, true);
        assertTrue(f.getPixel(0, 0) && f.getPixel(5, 5) && f.getPixel(9, 9) && !f.getPixel(5, 6));
        f.fill(false);
        f.drawRect(10, 20, 5, 4, true, false);
        assertTrue(f.getPixel(10, 20) && f.getPixel(14, 23) && f.getPixel(12, 20) && !f.getPixel(12, 21));
        f.fill(false);
        f.drawRect(10, 20, 3, 3, true, true);
        assertTrue(f.getPixel(11, 21) && f.getPixel(12, 22) && !f.getPixel(13, 22));
        f.fill(false);
        f.blit(4, 8, bytes(0xFF, 0x0F, 0x01, 0x80), 2);
        assertTrue(f.getPixel(4, 8) && f.getPixel(4, 15) && f.getPixel(5, 8) && !f.getPixel(5, 12)
                && f.getPixel(5, 11) && f.getPixel(4, 16) && f.getPixel(5, 23) && !f.getPixel(4, 17));
        assertThrows(IllegalArgumentException.class, () -> f.blit(4, 3, bytes(1, 2), 1));
    }

    @Test
    void reads() throws Exception {
        MockConnection rc = new MockConnection();
        SH1107Full c = new SH1107Full(rc);
        rc.queueRead(bytes(0x47));
        assertEquals(0x47, c.readStatus());
        assertArrayEquals(bytes(0x00), last(rc));
        rc.queueRead(bytes(0xEE, 0x11, 0x22, 0x33));
        int k = rc.writes().size();
        assertArrayEquals(bytes(0x11, 0x22, 0x33), c.readPage(2, 5, 3));
        assertArrayEquals(bytes(0x00, 0xB2, 0x05, 0x10), rc.writes().get(k));
        assertArrayEquals(bytes(0x40), rc.writes().get(k + 1));
    }

    @Test
    void spi() throws Exception {
        MockDisplayConnection dc = new MockDisplayConnection();
        SH1107SpiMinimal lcd = new SH1107SpiMinimal(dc);
        assertEquals("reset", dc.events().get(0));
        List<Integer> cmds = dc.commands();
        for (int i = 0; i < 20; i++) assertEquals(SETUP[i + 1] & 0xFF, cmds.get(i));
        assertEquals(List.of(0xAD, 0x81), cmds.subList(20, 22));
        assertEquals(0xAF, cmds.get(cmds.size() - 1));
        for (int i = 0; i < cmds.size(); i++) assertEquals(0, dc.commandData(i).length);
        assertEquals(16, dc.events().stream().filter(e -> e.startsWith("data:")).count());
        int n = dc.events().size();
        lcd.setPixel(5, 0, true);
        lcd.show();
        List<String> shown = dc.events().subList(n, dc.events().size());
        assertTrue(shown.get(0).startsWith("command:b0"));
        assertTrue(shown.get(1).startsWith("command:00"));
        assertTrue(shown.get(2).startsWith("command:10"));
        assertTrue(shown.get(3).startsWith("data:"));
        assertEquals(128 * 2, shown.get(3).length() - "data:".length());
        MockDisplayConnection dc2 = new MockDisplayConnection();
        SH1107SpiFull c = new SH1107SpiFull(dc2);
        assertThrows(UnsupportedOperationException.class, c::readStatus);
        assertThrows(UnsupportedOperationException.class, () -> c.readPage(0, 0, 2));
        int m = dc2.commands().size();
        c.setContrast(0x20);
        assertEquals(List.of(0x81, 0x20), dc2.commands().subList(m, dc2.commands().size()));
    }
}
