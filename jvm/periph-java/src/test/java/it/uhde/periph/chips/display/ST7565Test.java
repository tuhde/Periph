package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ST7565Test {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    /** Command bytes (as hex pairs) among the events from index {@code from}. */
    private static String commands(MockDisplayConnection c, int from) {
        StringBuilder s = new StringBuilder();
        for (String e : c.events().subList(from, c.events().size())) {
            if (e.startsWith("command:")) s.append(e, 8, 10);
        }
        return s.toString();
    }

    private static List<byte[]> data(MockDisplayConnection c, int from) {
        List<byte[]> out = new ArrayList<>();
        for (String e : c.events().subList(from, c.events().size())) {
            if (e.startsWith("data:")) out.add(HexFormat.of().parseHex(e.substring(5)));
        }
        return out;
    }

    private interface Action {
        void run() throws Exception;
    }

    private static String sent(MockDisplayConnection c, Action action) throws Exception {
        int n = c.events().size();
        action.run();
        return commands(c, n);
    }

    @Test
    void initialisationOverSpi() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        ST7565Minimal lcd = new ST7565Minimal(c);
        assertEquals(128, lcd.width());
        assertEquals(64, lcd.height());
        assertEquals("reset", c.events().get(0));
        String all = commands(c, 0);
        assertTrue(all.startsWith("aea2a0c840a6a4f800278116" + "2c2e2f" + "b01000"), all);
        assertTrue(all.endsWith("b81000af"), all);
        List<byte[]> blocks = data(c, 0);
        assertEquals(9, blocks.size());
        for (byte[] b : blocks) assertArrayEquals(new byte[132], b);
    }

    @Test
    void showUsesTheColumnMapping() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        ST7565Minimal lcd = new ST7565Minimal(c);
        lcd.setPixel(3, 10);
        lcd.setPixel(127, 63);
        lcd.setPixel(128, 0);
        int n = c.events().size();
        lcd.show();
        assertTrue(commands(c, n).startsWith("b01004"));
        List<byte[]> blocks = data(c, n);
        assertEquals(8, blocks.size());
        assertEquals(0x04, blocks.get(1)[3]);
        assertEquals((byte) 0x80, blocks.get(7)[127]);
    }

    @Test
    void optionsAndValidation() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        ST7565Full lcd = new ST7565Full(c, 128, 64, 4, 7, 3.0, 0, 6, true, false);
        assertTrue(commands(c, 0).startsWith("aea3a1c040a6a4f803208100"));
        assertTrue(sent(c, lcd::show).startsWith("b01000"));
        double[][] bad = {{133, 64, 4, 9, 6.5, 22, 4}, {128, 60, 4, 9, 6.5, 22, 4}, {128, 64, 5, 9, 6.5, 22, 4},
                {128, 64, 4, 8, 6.5, 22, 4}, {128, 64, 4, 9, 4.2, 22, 4}, {128, 64, 4, 9, 6.5, 64, 4},
                {128, 64, 4, 9, 6.5, 22, 3}};
        for (double[] a : bad) {
            MockDisplayConnection b = new MockDisplayConnection();
            assertThrows(IllegalArgumentException.class, () -> new ST7565Minimal(b, (int) a[0], (int) a[1],
                    (int) a[2], (int) a[3], a[4], (int) a[5], (int) a[6], false, true));
            assertTrue(b.events().isEmpty());
        }
        assertThrows(IllegalArgumentException.class,
                () -> new ST7567SpiMinimal(new MockDisplayConnection(), 128, 64, 0, 9, 5.0, 32, 6, false, true));
    }

    @Test
    void i2cInitialisation() throws Exception {
        MockConnection c = new MockConnection();
        new ST7567Minimal(c);
        assertArrayEquals(bytes(0x00, 0xE2), c.writes().get(0));
        assertArrayEquals(bytes(0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32),
                c.writes().get(1));
        assertArrayEquals(bytes(0x00, 0x2C, 0x2E, 0x2F), c.writes().get(2));
        assertArrayEquals(bytes(0x00, 0xB0, 0x10, 0x00), c.writes().get(3));
        int[] sizes = {31, 31, 31, 31, 8};
        for (int i = 0; i < 5; i++) {
            assertEquals(0x40, c.writes().get(4 + i)[0]);
            assertEquals(sizes[i] + 1, c.writes().get(4 + i).length);
        }
        assertEquals(3 + 9 * 6 + 1, c.writes().size());
        assertArrayEquals(bytes(0x00, 0xAF), c.writes().get(c.writes().size() - 1));
    }

    @Test
    void driveAndModeCommands() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        ST7565Full lcd = new ST7565Full(c);
        assertEquals("813f", sent(c, () -> lcd.setContrast(63)));
        assertEquals("25", sent(c, () -> lcd.setRegulationRatio(5.5)));
        assertEquals("a3", sent(c, () -> lcd.setBias(7)));
        assertEquals("a2", sent(c, () -> lcd.setBias(9)));
        assertEquals("f803", sent(c, () -> lcd.setBooster(6)));
        assertEquals("2d", sent(c, () -> lcd.setPower(true, false, true)));
        assertEquals("ae", sent(c, () -> lcd.setDisplay(false)));
        assertEquals("af", sent(c, () -> lcd.setDisplay(true)));
        assertEquals("aea5", sent(c, lcd::sleep));
        assertEquals("a4af", sent(c, lcd::wake));
        assertEquals("a5", sent(c, () -> lcd.setAllOn(true)));
        lcd.sleep();
        assertEquals("a5af", sent(c, lcd::wake));
        assertEquals("a4", sent(c, () -> lcd.setAllOn(false)));
        assertEquals("a7", sent(c, () -> lcd.setInvert(true)));
        assertEquals("a6", sent(c, () -> lcd.setInvert(false)));
        assertEquals("68", sent(c, () -> lcd.setStartLine(40)));
        assertTrue(sent(c, () -> lcd.setFlip(true, true)).startsWith("a1c0b01000"));
        assertTrue(sent(c, () -> lcd.setFlip(false, false)).startsWith("a0c8b01004"));
        assertEquals("e3e3", sent(c, () -> lcd.sendCommand(0xE3, 0xE3)));
        assertEquals("b21004", sent(c, () -> lcd.showPage(2)));
        assertEquals("", sent(c, () -> lcd.showPage(8)));
        byte[] icons = new byte[128];
        for (int i = 0; i < 128; i++) icons[i] = (byte) (i % 2 == 0 ? 0xFF : 0x02);
        int n = c.events().size();
        lcd.writeIcons(icons);
        assertEquals("b81004", commands(c, n));
        assertArrayEquals(bytes(1, 0), java.util.Arrays.copyOf(data(c, n).get(0), 2));
        assertThrows(IllegalArgumentException.class, () -> lcd.setContrast(64));
        assertThrows(IllegalArgumentException.class, () -> lcd.setRegulationRatio(5.25));
        assertThrows(IllegalArgumentException.class, () -> lcd.setBias(8));
        assertThrows(IllegalArgumentException.class, () -> lcd.setBooster(7));
        assertThrows(IllegalArgumentException.class, () -> lcd.writeIcons(new byte[10]));
        assertThrows(IllegalArgumentException.class, () -> lcd.blit(0, 3, new byte[] {1}, 1));
    }

    @Test
    void refreshResendsTheCachedSettings() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        ST7565Full lcd = new ST7565Full(c);
        lcd.setBooster(6);
        lcd.setRegulationRatio(5.5);
        lcd.setContrast(10);
        lcd.setInvert(true);
        lcd.setStartLine(3);
        lcd.setDisplay(false);
        String s = sent(c, lcd::refresh);
        assertTrue(s.startsWith("e2a2a0c843a7a4f80325810a2f"), s);
        assertTrue(s.endsWith("ae"), s);
    }

    @Test
    void framebufferDrawing() throws Exception {
        ST7565Full lcd = new ST7565Full(new MockDisplayConnection());
        lcd.fill(true);
        assertTrue(lcd.getPixel(0, 0) && lcd.getPixel(127, 63));
        lcd.fill(false);
        lcd.drawLine(0, 0, 9, 9, true);
        lcd.drawRect(10, 20, 3, 3, true, true);
        assertTrue(lcd.getPixel(5, 5) && !lcd.getPixel(5, 6) && lcd.getPixel(12, 22) && !lcd.getPixel(13, 22));
        lcd.fill(false);
        lcd.blit(4, 8, bytes(0xFF, 0x01), 1);
        assertTrue(lcd.getPixel(4, 15) && lcd.getPixel(5, 8) && !lcd.getPixel(5, 9));
    }

    @Test
    void st7567aMethods() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        ST7567SpiFull lcd = new ST7567SpiFull(c);
        assertTrue(commands(c, 0).startsWith("aea2a0c840a6a4f800248120"));
        assertEquals("850c", sent(c, () -> lcd.setNLine(13)));
        assertEquals("ff6bfe", sent(c, () -> lcd.setHighPower(true)));
        assertTrue(sent(c, lcd::refresh).contains("850cff6bfe2f"));
        assertEquals("ff64fe", sent(c, () -> lcd.setHighPower(false)));
        assertEquals("84", sent(c, () -> lcd.setNLine(0)));
        assertThrows(IllegalArgumentException.class, () -> lcd.setNLine(33));
        assertThrows(IllegalArgumentException.class, () -> lcd.setBooster(6));
    }
}
