package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SSD1312Test {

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

    private static byte[] setup(boolean ext, boolean iref) {
        int pump = ext ? 0x10 : 0x12;
        int[] base = {0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, pump, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12,
                0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20};
        int[] ir = iref ? new int[] {0xAD, 0x50} : new int[0];
        int[] tail = {0xA4, 0xA6};
        int[] all = new int[base.length + ir.length + tail.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(ir, 0, all, base.length, ir.length);
        System.arraycopy(tail, 0, all, base.length + ir.length, tail.length);
        return bytes(all);
    }

    private static final byte[] SETUP = setup(false, false);

    @Test
    void initSequence() throws Exception {
        MockConnection c = new MockConnection();
        SSD1312Minimal lcd = new SSD1312Minimal(c);
        assertEquals(64, lcd.height());
        assertArrayEquals(SETUP, c.writes().get(0));
        assertEquals(1 + 8 * 6 + 1, c.writes().size());
        assertArrayEquals(bytes(0x00, 0xAF), last(c));
        MockConnection i = new MockConnection();
        new SSD1312Minimal(i, 128, 64, false, true);
        assertArrayEquals(setup(false, true), i.writes().get(0));
        MockConnection e = new MockConnection();
        new SSD1312Minimal(e, 128, 64, true, false);
        assertArrayEquals(setup(true, false), e.writes().get(0));
    }

    @Test
    void overrides() throws Exception {
        MockConnection c = new MockConnection();
        SSD1312Full f = new SSD1312Full(c);
        cmd(c, () -> f.setContrast(0), 0x81, 0x01);
        cmd(c, () -> f.setPrecharge(4, 10), 0xD9, 0x52);
        cmd(c, () -> f.setVcomh(0xFF), 0xDB, 0x30);
        cmd(c, () -> f.setChargePump(true), 0x8D, 0x12);
        cmd(c, () -> f.setChargePump(true, 8.0), 0x8D, 0x52);
        cmd(c, () -> f.setChargePump(true, 9.0), 0x8D, 0x72);
        cmd(c, () -> f.setChargePump(true, 10.0), 0x8D, 0x92);
        cmd(c, () -> f.setChargePump(false), 0x8D, 0x10);
        assertThrows(IllegalArgumentException.class, () -> f.setChargePump(true, 8.5));
        cmd(c, () -> f.setComConfig(true, false), 0xDA, 0x10);
        cmd(c, () -> f.setComConfig(false, false), 0xDA, 0x00);
        cmd(c, () -> f.setComConfig(true, true), 0xDA, 0x30);
    }

    @Test
    void addressingAndScroll() throws Exception {
        MockConnection c = new MockConnection();
        SSD1312Full f = new SSD1312Full(c);
        cmd(c, () -> f.setAddressingMode(SSD1312Full.ADDR_COM_PAGE), 0x20, 0x01);
        int n = c.writes().size();
        f.show();
        assertArrayEquals(bytes(0x00, 0x21, 0, 127, 0x22, 0, 7), c.writes().get(n));
        cmd(c, () -> f.setAddressingMode(SSD1312Full.ADDR_SEG_PAGE), 0x20, 0x09);
        int m = c.writes().size();
        assertThrows(UnsupportedOperationException.class, f::show);
        assertThrows(UnsupportedOperationException.class, () -> f.showPage(0));
        assertEquals(m, c.writes().size());
        cmd(c, () -> f.setAddressingMode(SSD1312Full.ADDR_PAGE_MODE), 0x20, 0x02);
        assertThrows(IllegalArgumentException.class, () -> f.setAddressingMode(SSD1312Full.ADDR_HORIZONTAL));
        int k = c.writes().size();
        assertThrows(UnsupportedOperationException.class, () -> f.setScrollHorizontal(true, 0, 7, 0));
        assertThrows(UnsupportedOperationException.class, () -> f.setScrollVertical(true, 0, 7, 0, 1));
        assertThrows(UnsupportedOperationException.class, () -> f.setScrollArea(0, 8));
        assertThrows(UnsupportedOperationException.class, f::scrollStart);
        assertThrows(UnsupportedOperationException.class, f::scrollStop);
        assertEquals(k, c.writes().size());
    }

    @Test
    void newCommands() throws Exception {
        MockConnection c = new MockConnection();
        SSD1312Full f = new SSD1312Full(c);
        cmd(c, () -> f.setInternalIref(true), 0xAD, 0x50);
        cmd(c, () -> f.setInternalIref(false), 0xAD, 0x40);
        cmd(c, () -> f.setCommandLock(true), 0xFD, 0x16);
        cmd(c, () -> f.setCommandLock(false), 0xFD, 0x12);
    }

    @Test
    void spi() throws Exception {
        MockDisplayConnection dc = new MockDisplayConnection();
        SSD1312SpiMinimal lcd = new SSD1312SpiMinimal(dc);
        assertEquals("reset", dc.events().get(0));
        List<Integer> cmds = dc.commands();
        for (int i = 0; i < SETUP.length - 1; i++) assertEquals(SETUP[i + 1] & 0xFF, cmds.get(i));
        assertEquals(0xAF, cmds.get(cmds.size() - 1));
        lcd.setPixel(5, 0, true);
        lcd.show();
        MockDisplayConnection dc2 = new MockDisplayConnection();
        SSD1312SpiFull c = new SSD1312SpiFull(dc2, 128, 64, false, false);
        int m = dc2.commands().size();
        c.setCommandLock(true);
        assertEquals(List.of(0xFD, 0x16), dc2.commands().subList(m, dc2.commands().size()));
    }
}
