package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSD1309Test {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    private static byte[] last(MockConnection c) {
        return c.writes().get(c.writes().size() - 1);
    }

    /** Run call and check the single command stream it writes. */
    private static void cmd(MockConnection c, Runnable0 call, int... want) throws Exception {
        int n = c.writes().size();
        call.run();
        assertEquals(n + 1, c.writes().size());
        int[] w = new int[want.length + 1];
        System.arraycopy(want, 0, w, 1, want.length);
        assertArrayEquals(bytes(w), last(c));
    }

    interface Runnable0 {
        void run() throws Exception;
    }

    private static final byte[] SETUP = bytes(0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0,
            0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6);

    @Test
    void initSequence() throws Exception {
        MockConnection c = new MockConnection();
        SSD1309Minimal lcd = new SSD1309Minimal(c);
        assertEquals(128, lcd.width());
        assertArrayEquals(SETUP, c.writes().get(0));
        assertEquals(1 + 8 * 6 + 1, c.writes().size());
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
        assertThrows(IllegalArgumentException.class, () -> new SSD1309Minimal(new MockConnection(), 128, 64, false));
        assertThrows(IllegalArgumentException.class, () -> new SSD1309Full(new MockConnection(), 128, 64, false));
    }

    @Test
    void overrides() throws Exception {
        MockConnection c = new MockConnection();
        SSD1309Full f = new SSD1309Full(c);
        cmd(c, () -> f.setContrast(0), 0x81, 0x00);
        cmd(c, () -> f.setPrecharge(2, 5), 0xD9, 0x52);
        cmd(c, () -> f.setVcomh(0xFF), 0xDB, 0x3C);
        int n = c.writes().size();
        f.setChargePump(false);
        assertEquals(n, c.writes().size());
        assertThrows(UnsupportedOperationException.class, () -> f.setChargePump(true));
        assertEquals(n, c.writes().size());
        cmd(c, () -> f.setScrollHorizontal(true, 0, 7, 7), 0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F);
        cmd(c, () -> f.setScrollHorizontal(false, 1, 3, 4, 8, 120), 0x27, 0x00, 1, 4, 3, 0x00, 8, 120);
        cmd(c, () -> f.setScrollVertical(true, 0, 7, 6, 5), 0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F);
        cmd(c, () -> f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100), 0x2A, 0x00, 2, 0, 4, 1, 4, 100);
    }

    @Test
    void newCommands() throws Exception {
        MockConnection c = new MockConnection();
        SSD1309Full f = new SSD1309Full(c);
        cmd(c, () -> f.scrollContent(false, 2, 5, 8, 120), 0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120);
        cmd(c, () -> f.scrollContent(true, 0, 7, 0, 127), 0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127);
        cmd(c, () -> f.setGpio(3), 0xDC, 0x03);
        cmd(c, () -> f.setCommandLock(true), 0xFD, 0x16);
        cmd(c, () -> f.setCommandLock(false), 0xFD, 0x12);
        cmd(c, () -> f.setDisplay(true), 0xAF);
    }

    @Test
    void spi() throws Exception {
        MockDisplayConnection dc = new MockDisplayConnection();
        SSD1309SpiMinimal lcd = new SSD1309SpiMinimal(dc);
        assertEquals("reset", dc.events().get(0));
        List<Integer> cmds = dc.commands();
        for (int i = 0; i < SETUP.length - 1; i++) assertEquals(SETUP[i + 1] & 0xFF, cmds.get(i));
        assertEquals(0xAF, cmds.get(cmds.size() - 1));
        lcd.setPixel(5, 0, true);
        lcd.show();
        MockDisplayConnection dc2 = new MockDisplayConnection();
        SSD1309SpiFull c = new SSD1309SpiFull(dc2, 128, 64, true);
        int m = dc2.commands().size();
        c.setGpio(2);
        assertEquals(List.of(0xDC, 0x02), dc2.commands().subList(m, dc2.commands().size()));
    }
}
