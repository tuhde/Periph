package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSD1315Test {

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

    private static byte[] setup(boolean ext, int... iref) {
        int pump = ext ? 0x10 : 0x14;
        int[] base = {0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, pump, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12,
                0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20};
        int[] tail = {0xA4, 0xA6};
        int[] all = new int[base.length + iref.length + tail.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(iref, 0, all, base.length, iref.length);
        System.arraycopy(tail, 0, all, base.length + iref.length, tail.length);
        return bytes(all);
    }

    private static final byte[] SETUP = setup(false);

    @Test
    void initSequence() throws Exception {
        MockConnection c = new MockConnection();
        SSD1315Minimal lcd = new SSD1315Minimal(c);
        assertEquals(128, lcd.width());
        assertEquals(64, lcd.height());
        assertArrayEquals(SETUP, c.writes().get(0));
        assertEquals(1 + 8 * 6 + 1, c.writes().size());
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
        MockConnection i19 = new MockConnection();
        new SSD1315Minimal(i19, 128, 64, false, SSD1315Minimal.IREF_19_UA);
        assertArrayEquals(setup(false, 0xAD, 0x10), i19.writes().get(0));
        MockConnection i30 = new MockConnection();
        new SSD1315Minimal(i30, 128, 64, false, SSD1315Minimal.IREF_30_UA);
        assertArrayEquals(setup(false, 0xAD, 0x30), i30.writes().get(0));
        MockConnection ext = new MockConnection();
        new SSD1315Minimal(ext, 128, 64, true, SSD1315Minimal.IREF_EXTERNAL);
        assertArrayEquals(setup(true), ext.writes().get(0));
        assertThrows(IllegalArgumentException.class, () -> new SSD1315Minimal(new MockConnection(), 128, 64, false, 5));
        assertThrows(IllegalArgumentException.class, () -> new SSD1315Minimal(new MockConnection(), 129, 64, false, -1));
    }

    @Test
    void overrides() throws Exception {
        MockConnection c = new MockConnection();
        SSD1315Full f = new SSD1315Full(c);
        cmd(c, () -> f.setContrast(0x55), 0x81, 0x55);
        cmd(c, () -> f.setContrast(0), 0x81, 0x01);
        cmd(c, () -> f.setPrecharge(4, 10), 0xD9, 0x52);
        cmd(c, () -> f.setPrecharge(3, 5), 0xD9, 0x32);
        cmd(c, () -> f.setPrecharge(30, 30), 0xD9, 0xFF);
        cmd(c, () -> f.setVcomh(0xFF), 0xDB, 0x30);
        cmd(c, () -> f.setChargePump(true), 0x8D, 0x14);
        cmd(c, () -> f.setChargePump(true, SSD1315Full.PUMP_8V5), 0x8D, 0x94);
        cmd(c, () -> f.setChargePump(true, SSD1315Full.PUMP_9V0), 0x8D, 0x95);
        cmd(c, () -> f.setChargePump(false), 0x8D, 0x10);
        assertThrows(IllegalArgumentException.class, () -> f.setChargePump(true, 6.0));
        cmd(c, () -> f.setScrollHorizontal(true, 0, 7, 7), 0x26, 0x00, 0, 7, 7, 0x00, 0x7F);
        cmd(c, () -> f.setScrollHorizontal(false, 1, 3, 4, 8, 120), 0x27, 0x00, 1, 4, 3, 8, 120);
        cmd(c, () -> f.setScrollVertical(true, 0, 7, 6, 5), 0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F);
        cmd(c, () -> f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100), 0x2A, 0x00, 2, 0, 4, 1, 4, 100);
    }

    @Test
    void newCommands() throws Exception {
        MockConnection c = new MockConnection();
        SSD1315Full f = new SSD1315Full(c);
        cmd(c, () -> f.setInternalIref(true, 19), 0xAD, 0x10);
        cmd(c, () -> f.setInternalIref(true, 30), 0xAD, 0x30);
        cmd(c, () -> f.setInternalIref(false, 19), 0xAD, 0x00);
        cmd(c, () -> f.scrollContent(false, 2, 5, 8, 120), 0x2D, 0x00, 2, 0x01, 5, 8, 120);
        cmd(c, () -> f.scrollContent(true, 0, 7, 0, 127), 0x2C, 0x00, 0, 0x01, 7, 0, 127);
        cmd(c, () -> f.setFade(SSD1315Full.FADE_FADE, 3), 0x23, 0x23);
        cmd(c, () -> f.setFade(SSD1315Full.FADE_BLINK, 15), 0x23, 0x3F);
        cmd(c, () -> f.setFade(SSD1315Full.FADE_OFF, 0), 0x23, 0x00);
        assertThrows(IllegalArgumentException.class, () -> f.setFade(3, 0));
        cmd(c, () -> f.setZoom(true), 0xD6, 0x01);
        cmd(c, () -> f.setZoom(false), 0xD6, 0x00);
        cmd(c, () -> f.setComConfig(false, false), 0xDA, 0x02);
        assertThrows(IllegalStateException.class, () -> f.setZoom(true));
        cmd(c, () -> f.setComConfig(true, false), 0xDA, 0x12);
        cmd(c, () -> f.setZoom(true), 0xD6, 0x01);
        SSD1315Full f32 = new SSD1315Full(new MockConnection(), 128, 32, false, -1);
        assertThrows(IllegalStateException.class, () -> f32.setZoom(true));
        cmd(c, () -> f.setDisplay(true), 0xAF);
        f.setPixel(3, 10, true);
        assertTrue(f.getPixel(3, 10));
    }

    @Test
    void spi() throws Exception {
        MockDisplayConnection dc = new MockDisplayConnection();
        SSD1315SpiMinimal lcd = new SSD1315SpiMinimal(dc);
        assertEquals("reset", dc.events().get(0));
        List<Integer> cmds = dc.commands();
        for (int i = 0; i < SETUP.length - 1; i++) assertEquals(SETUP[i + 1] & 0xFF, cmds.get(i));
        assertEquals(0xAF, cmds.get(cmds.size() - 1));
        lcd.setPixel(5, 0, true);
        lcd.show();
        MockDisplayConnection dc2 = new MockDisplayConnection();
        SSD1315SpiFull c = new SSD1315SpiFull(dc2, 128, 64, false, SSD1315Minimal.IREF_EXTERNAL);
        int m = dc2.commands().size();
        c.setZoom(true);
        assertEquals(List.of(0xD6, 0x01), dc2.commands().subList(m, dc2.commands().size()));
    }
}
