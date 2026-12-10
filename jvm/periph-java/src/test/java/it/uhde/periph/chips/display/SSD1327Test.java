package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSD1327Test {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    private static byte[] last(MockConnection c) {
        return c.writes().get(c.writes().size() - 1);
    }

    private static byte[] payload(List<byte[]> writes) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] w : writes) o.write(w, 1, w.length - 1);
        return o.toByteArray();
    }

    private static final byte[] SETUP = bytes(0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00,
            0xAB, 0x01, 0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4);
    private static final byte[] WINDOW = bytes(0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F);

    @Test
    void initSequence() throws Exception {
        MockConnection c = new MockConnection();
        SSD1327Minimal lcd = new SSD1327Minimal(c);
        assertEquals(128, lcd.width());
        assertEquals(128, lcd.height());
        assertArrayEquals(SETUP, c.writes().get(0));
        assertArrayEquals(WINDOW, c.writes().get(1));
        List<byte[]> data = c.writes().subList(2, c.writes().size() - 1);
        for (byte[] w : data) {
            assertEquals(0x40, w[0]);
            for (int k = 1; k < w.length; k++) assertEquals(0, w[k]);
        }
        assertEquals(8192, payload(data).length);
        assertEquals(32, data.get(0).length);
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
    }

    @Test
    void optionsAndValidation() throws Exception {
        MockConnection c = new MockConnection();
        new SSD1327Minimal(c, 128, 96, 0x51);
        assertEquals(0xA8, c.writes().get(0)[4] & 0xFF);
        assertEquals(0x5F, c.writes().get(0)[5]);
        assertEquals(0x51, c.writes().get(0)[11]);
        assertEquals(6144, payload(c.writes().subList(2, c.writes().size() - 1)).length);
        assertThrows(IllegalArgumentException.class, () -> new SSD1327Minimal(new MockConnection(), 127, 128, 0));
        assertThrows(IllegalArgumentException.class, () -> new SSD1327Minimal(new MockConnection(), 130, 128, 0));
        assertThrows(IllegalArgumentException.class, () -> new SSD1327Minimal(new MockConnection(), 128, 8, 0));
        assertThrows(IllegalArgumentException.class, () -> new SSD1327Minimal(new MockConnection(), 128, 129, 0));
    }

    @Test
    void pixelsAndShow() throws Exception {
        MockConnection c = new MockConnection();
        SSD1327Full lcd = new SSD1327Full(c);
        int n0 = c.writes().size();
        lcd.setPixel(0, 0, 5);
        lcd.setPixel(1, 0, 9);
        lcd.setPixel(127, 127, 15);
        lcd.setPixel(128, 0, 15);
        lcd.setPixel(-1, 5, 15);
        assertEquals(n0, c.writes().size());
        lcd.show();
        assertArrayEquals(WINDOW, c.writes().get(n0));
        byte[] p = payload(c.writes().subList(n0 + 1, c.writes().size()));
        assertEquals(8192, p.length);
        assertEquals((byte) 0x95, p[0]);
        assertEquals((byte) 0xF0, p[8191]);
        lcd.setPixel(1, 0, 3);
        assertEquals(3, lcd.getPixel(1, 0));
        assertEquals(5, lcd.getPixel(0, 0));
        lcd.clear(15);
        assertEquals(15, lcd.getPixel(127, 127));
        lcd.clear();
        assertEquals(0, lcd.getPixel(10, 10));
    }

    @Test
    void drawing() throws Exception {
        SSD1327Full f = new SSD1327Full(new MockConnection());
        f.setPixel(10, 4, 7);
        assertEquals(7, f.getPixel(10, 4));
        assertEquals(0, f.getPixel(-1, 0));
        f.fill(15);
        assertEquals(15, f.getPixel(127, 127));
        f.clear();
        f.drawLine(0, 0, 3, 3, 9);
        for (int i = 0; i < 4; i++) assertEquals(9, f.getPixel(i, i));
        f.clear();
        f.drawRect(2, 2, 4, 3, 8, false);
        assertEquals(8, f.getPixel(2, 2));
        assertEquals(8, f.getPixel(5, 4));
        assertEquals(0, f.getPixel(3, 3));
        f.drawRect(10, 10, 3, 3, 6, true);
        assertEquals(6, f.getPixel(11, 11));
        f.clear();
        f.blit(0, 0, bytes(0b10100000), 3, 1, 12);
        assertEquals(12, f.getPixel(0, 0));
        assertEquals(0, f.getPixel(1, 0));
        assertEquals(12, f.getPixel(2, 0));
        f.blitGray(4, 0, bytes(0x21, 0x03), 3, 1);
        assertEquals(1, f.getPixel(4, 0));
        assertEquals(2, f.getPixel(5, 0));
        assertEquals(3, f.getPixel(6, 0));
        assertThrows(IllegalArgumentException.class, () -> f.blit(0, 0, new byte[0], 8, 1, 1));
    }

    @Test
    void showRegion() throws Exception {
        MockConnection c = new MockConnection();
        SSD1327Full f = new SSD1327Full(c);
        f.setPixel(5, 2, 15);
        int n0 = c.writes().size();
        f.showRegion(5, 2, 2, 1);
        assertArrayEquals(bytes(0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02), c.writes().get(n0));
        assertArrayEquals(bytes(0x40, 0xF0, 0x00), c.writes().get(n0 + 1));
    }

    @Test
    void commands() throws Exception {
        MockConnection c = new MockConnection();
        SSD1327Full f = new SSD1327Full(c);
        f.setContrast(0x40);
        assertArrayEquals(bytes(0x00, 0x81, 0x40), last(c));
        f.setDisplay(false);
        assertArrayEquals(bytes(0x00, 0xAE), last(c));
        f.setDisplay(true);
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
        f.setInvert(true);
        assertArrayEquals(bytes(0x00, 0xA7), last(c));
        f.setInvert(false);
        assertArrayEquals(bytes(0x00, 0xA4), last(c));
        f.setAllOn(1);
        assertArrayEquals(bytes(0x00, 0xA5), last(c));
        f.setAllOn(2);
        assertArrayEquals(bytes(0x00, 0xA6), last(c));
        f.setAllOn(0);
        assertArrayEquals(bytes(0x00, 0xA4), last(c));
        f.setFlip(true, false);
        assertArrayEquals(bytes(0x00, 0xA0, 0x03), last(c));
        f.setFlip(false, true);
        assertArrayEquals(bytes(0x00, 0xA0, 0x10), last(c));
        f.setFlip(true, true);
        assertArrayEquals(bytes(0x00, 0xA0, 0x13), last(c));
        f.setRemap(0x51);
        assertArrayEquals(bytes(0x00, 0xA0, 0x51), last(c));
        f.setFlip(false, false);
        assertArrayEquals(bytes(0x00, 0xA0, 0x40), last(c));
        f.setStartLine(20);
        assertArrayEquals(bytes(0x00, 0xA1, 20), last(c));
        f.setDisplayOffset(16);
        assertArrayEquals(bytes(0x00, 0xA2, 16), last(c));
        f.setMultiplex(96);
        assertArrayEquals(bytes(0x00, 0xA8, 95), last(c));
        f.setClock(2, 9);
        assertArrayEquals(bytes(0x00, 0xB3, 0x91), last(c));
        f.setPhaseLength(3, 5);
        assertArrayEquals(bytes(0x00, 0xB1, 0x53), last(c));
        f.setSecondPrecharge(true, 6);
        assertArrayEquals(bytes(0x00, 0xD5, 0x62), c.writes().get(c.writes().size() - 2));
        assertArrayEquals(bytes(0x00, 0xB6, 6), last(c));
        f.setExternalVsl(true);
        assertArrayEquals(bytes(0x00, 0xD5, 0x63), last(c));
        f.setPrechargeVoltage(7);
        assertArrayEquals(bytes(0x00, 0xBC, 7), last(c));
        f.setVcomh(4);
        assertArrayEquals(bytes(0x00, 0xBE, 4), last(c));
        f.setGrayTable(new int[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15});
        assertArrayEquals(bytes(0x00, 0xB8, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), last(c));
        f.setGrayTable(null);
        assertArrayEquals(bytes(0x00, 0xB9), last(c));
        f.setVddRegulator(false);
        assertArrayEquals(bytes(0x00, 0xAB, 0x00), last(c));
        f.setVddRegulator(true);
        assertArrayEquals(bytes(0x00, 0xAB, 0x01), last(c));
        f.setGpio(3);
        assertArrayEquals(bytes(0x00, 0xB5, 3), last(c));
        f.setCommandLock(true);
        assertArrayEquals(bytes(0x00, 0xFD, 0x16), last(c));
        f.setCommandLock(false);
        assertArrayEquals(bytes(0x00, 0xFD, 0x12), last(c));
        f.setScrollHorizontal(true, 0, 127, 2);
        assertArrayEquals(bytes(0x00, 0x26, 0, 0, 2, 127, 0, 63, 0), last(c));
        f.setScrollHorizontal(false, 8, 40, 4, 2, 30);
        assertArrayEquals(bytes(0x00, 0x27, 0, 8, 4, 40, 2, 30, 0), last(c));
        f.scrollStart();
        assertArrayEquals(bytes(0x00, 0x2F), last(c));
        f.sendCommand(0x84, 0x85);
        assertArrayEquals(bytes(0x00, 0x84, 0x85), last(c));
    }

    @Test
    void validation() throws Exception {
        SSD1327Full f = new SSD1327Full(new MockConnection());
        assertThrows(IllegalArgumentException.class, () -> f.setAllOn(3));
        assertThrows(IllegalArgumentException.class, () -> f.setMultiplex(8));
        assertThrows(IllegalArgumentException.class, () -> f.setClock(17, 0));
        assertThrows(IllegalArgumentException.class, () -> f.setPhaseLength(0, 1));
        assertThrows(IllegalArgumentException.class, () -> f.setSecondPrecharge(true, 16));
        assertThrows(IllegalArgumentException.class, () -> f.setPrechargeVoltage(9));
        assertThrows(IllegalArgumentException.class, () -> f.setVcomh(8));
        assertThrows(IllegalArgumentException.class, () -> f.setGpio(4));
        assertThrows(IllegalArgumentException.class, () -> f.setScrollHorizontal(true, 0, 1, 8));
        assertThrows(IllegalArgumentException.class, () -> f.setGrayTable(new int[] {1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> f.setGrayTable(new int[15]));
        assertThrows(IllegalArgumentException.class,
                () -> f.setGrayTable(new int[] {50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64}));
    }

    @Test
    void scrollStopAndSleep() throws Exception {
        MockConnection c = new MockConnection();
        SSD1327Full f = new SSD1327Full(c);
        int n0 = c.writes().size();
        f.scrollStop();
        assertArrayEquals(bytes(0x00, 0x2E), c.writes().get(n0));
        assertArrayEquals(WINDOW, c.writes().get(n0 + 1));
        assertEquals(8192, payload(c.writes().subList(n0 + 2, c.writes().size())).length);
        f.sleep();
        assertArrayEquals(bytes(0x00, 0xAE), c.writes().get(c.writes().size() - 2));
        assertArrayEquals(bytes(0x00, 0xAB, 0x00), last(c));
        f.wake();
        assertArrayEquals(bytes(0x00, 0xAB, 0x01), c.writes().get(c.writes().size() - 2));
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
        f.sleep(false);
        assertArrayEquals(bytes(0x00, 0xAE), last(c));
        f.wake();
        assertArrayEquals(bytes(0x00, 0xAE), c.writes().get(c.writes().size() - 2));
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
    }

    @Test
    void spi() throws Exception {
        MockDisplayConnection dc = new MockDisplayConnection();
        SSD1327SpiMinimal lcd = new SSD1327SpiMinimal(dc);
        assertEquals("reset", dc.events().get(0));
        List<Integer> cmds = dc.commands();
        for (int i = 0; i < cmds.size(); i++) assertEquals(0, dc.commandData(i).length);
        for (int i = 0; i < 25; i++) assertEquals(SETUP[i + 1] & 0xFF, cmds.get(i));
        assertEquals(List.of(0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F), cmds.subList(25, 31));
        assertEquals(0xAF, cmds.get(cmds.size() - 1));
        int total = 0;
        for (String e : dc.events()) if (e.startsWith("data:")) total += (e.length() - 5) / 2;
        assertEquals(8192, total);
        lcd.setPixel(0, 0, 4);
        int n = dc.events().size();
        lcd.show();
        List<String> shown = dc.events().subList(n, dc.events().size());
        assertTrue(shown.get(6).startsWith("data:04"));
        assertEquals(128 * 2, shown.get(6).length() - "data:".length());
        MockDisplayConnection dc2 = new MockDisplayConnection();
        SSD1327SpiFull sf = new SSD1327SpiFull(dc2);
        int m = dc2.commands().size();
        sf.setScrollHorizontal(true, 0, 127, 0);
        assertEquals(List.of(0x26, 0, 0, 0, 127, 0, 63, 0), dc2.commands().subList(m, dc2.commands().size()));
    }
}
