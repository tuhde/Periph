package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PCF2119Test {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] i(int instruction) {
        return b(0x00, instruction);
    }

    private static List<byte[]> ins(int... instructions) {
        List<byte[]> l = new ArrayList<>();
        for (int x : instructions) l.add(i(x));
        return l;
    }

    /** H = 1, instruction(s), H = 0 for the default 2-line layout. */
    private static List<byte[]> ext(int... instructions) {
        List<byte[]> l = ins(0x35);
        l.addAll(ins(instructions));
        l.addAll(ins(0x34));
        return l;
    }

    private static byte[] data(int first, int n, int fill) {
        byte[] d = new byte[n + 1];
        Arrays.fill(d, (byte) fill);
        d[0] = (byte) first;
        return d;
    }

    private static void assertLog(List<byte[]> want, List<byte[]> got) {
        assertEquals(want.size(), got.size(), "transaction count");
        for (int k = 0; k < want.size(); k++) assertArrayEquals(want.get(k), got.get(k), "write " + k);
    }

    private static byte[] last(MockConnection c) {
        var w = c.writes();
        return w.get(w.size() - 1);
    }

    private static final int[] HEART = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};

    @Test
    void minimalInitAndText() throws Exception {
        MockConnection c = new MockConnection();
        PCF2119Minimal lcd = new PCF2119Minimal(c);
        List<byte[]> want = ins(0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40);
        want.add(data(0x40, 96, 0));
        want.add(data(0x40, 32, 0));
        want.addAll(ins(0x01, 0x06, 0x0C));
        assertLog(want, c.writes());
        assertEquals(2, PCF2119Minimal.ROWS);
        assertEquals(16, lcd.columns());
        assertEquals(2, lcd.rows());

        lcd.clear();
        assertArrayEquals(i(0x01), last(c));
        lcd.home();
        assertArrayEquals(i(0x02), last(c));
        lcd.setCursor(5, 0);
        assertArrayEquals(i(0x85), last(c));
        lcd.setCursor(5, 1);
        assertArrayEquals(i(0xC5), last(c));
        int n = c.writes().size();
        lcd.setCursor(16, 0);
        lcd.setCursor(0, 2);
        lcd.setCursor(-1, 0);
        assertEquals(n, c.writes().size());

        lcd.write("Hi");
        assertArrayEquals(b(0x40, 0x48, 0x69), last(c));
        lcd.write("aé~\u007f");
        assertArrayEquals(b(0x40, 0x61, 0x3F, 0x7E, 0x3F), last(c));
        lcd.writeChar(0x1FF);
        assertArrayEquals(b(0x40, 0xFF), last(c));
        lcd.printAt(2, 1, "X");
        var w = c.writes();
        assertArrayEquals(i(0xC2), w.get(w.size() - 2));
        assertArrayEquals(b(0x40, 0x58), last(c));
    }

    @Test
    void configAndCharsets() throws Exception {
        int[][] cases = {{5, 40}, {22, 5}, {65, 58}};
        double[] volts = {5.0, 2.2, 6.5};
        for (int k = 0; k < 3; k++) {
            MockConnection c = new MockConnection();
            new PCF2119Minimal(c, 2119, "A", volts[k]);
            assertArrayEquals(i(0x80 | cases[k][1]), c.writes().get(9));
        }
        MockConnection bus = new MockConnection();
        assertThrows(IllegalArgumentException.class, () -> new PCF2119Minimal(bus, 2119, "A", 2.0));
        assertThrows(IllegalArgumentException.class, () -> new PCF2119Minimal(bus, 2119, "A", 7.0));
        assertThrows(IllegalArgumentException.class, () -> new PCF2119Minimal(bus, 2119, "W", 0));
        assertThrows(IllegalArgumentException.class, () -> new PCF2119Minimal(bus, 2113, "R", 0));
        assertThrows(IllegalArgumentException.class, () -> new PCF2119Minimal(bus, 2116, "A", 0));

        MockConnection c3 = new MockConnection();
        PCF2119Minimal l3 = new PCF2119Minimal(c3, 2113, "e", 0);
        assertEquals(12, l3.columns());
        l3.write("A~ ");
        assertArrayEquals(b(0x40, 0xC1, 0xFE, 0xA0), last(c3));

        MockConnection c4 = new MockConnection();
        PCF2119Minimal l4 = new PCF2119Minimal(c4, 2119, "R", 0);
        for (byte[] w : c4.writes()) assertFalse(Arrays.equals(i(0x01), w), "set R must not send Clear display");
        assertTrue(c4.writes().stream().anyMatch(w -> Arrays.equals(data(0x40, 80, 0xA0), w)));
        c4.writes().clear();
        l4.clear();
        List<byte[]> want = ins(0x06, 0x80);
        want.add(data(0x40, 80, 0xA0));
        want.addAll(ins(0x02, 0x06));
        assertLog(want, c4.writes());
    }

    @Test
    void layoutsAndDisplayControl() throws Exception {
        MockConnection c = new MockConnection();
        PCF2119Full lcd = new PCF2119Full(c);
        assertArrayEquals(i(0x35), c.writes().get(3));
        int[][] layouts = {{PCF2119Full.LAYOUT_1_LINE, 0x30, 1, 32}, {PCF2119Full.LAYOUT_1_LINE_MUX9, 0x36, 1, 16},
                {PCF2119Full.LAYOUT_2_LINES, 0x34, 2, 16}};
        for (int[] l : layouts) {
            lcd.configure(l[0]);
            assertArrayEquals(i(l[1]), last(c));
            assertEquals(l[2], lcd.rows());
            assertEquals(l[3], lcd.columns());
        }
        int n = c.writes().size();
        assertThrows(IllegalArgumentException.class, () -> lcd.configure(7));
        assertEquals(n, c.writes().size());
        lcd.configure(PCF2119Full.LAYOUT_1_LINE);
        lcd.setCursor(31, 0);
        assertArrayEquals(i(0x80 | 31), last(c));
        lcd.configure(PCF2119Full.LAYOUT_2_LINES);

        lcd.display(false);
        assertArrayEquals(i(0x08), last(c));
        lcd.display(true);
        assertArrayEquals(i(0x0C), last(c));
        lcd.cursor(true, true);
        assertArrayEquals(i(0x0F), last(c));
        lcd.cursor(false, false);
        lcd.display(true);
        assertArrayEquals(i(0x0C), last(c));
        lcd.setEntryMode(true, false);
        assertArrayEquals(i(0x06), last(c));
        lcd.setEntryMode(false, true);
        assertArrayEquals(i(0x05), last(c));
        lcd.setEntryMode(true, false);
        lcd.shiftDisplay(true);
        assertArrayEquals(i(0x1C), last(c));
        lcd.shiftDisplay(false);
        assertArrayEquals(i(0x18), last(c));
        lcd.shiftCursor(true);
        assertArrayEquals(i(0x14), last(c));
        lcd.shiftCursor(false);
        assertArrayEquals(i(0x10), last(c));
    }

    @Test
    void extendedTable() throws Exception {
        MockConnection c = new MockConnection();
        PCF2119Full lcd = new PCF2119Full(c);
        c.writes().clear();
        lcd.setVlcd(5.0);
        assertLog(ext(0x80 | 40), c.writes());
        c.writes().clear();
        lcd.setVlcd(0);
        assertLog(ext(0x80), c.writes());
        c.writes().clear();
        lcd.setIconVlcd(4.0);
        assertLog(ext(0xC0 | 27), c.writes());
        assertThrows(IllegalArgumentException.class, () -> lcd.setVlcd(7.0));
        c.writes().clear();
        lcd.setVoltageMultiplier(3);
        assertLog(ext(0x41), c.writes());
        assertThrows(IllegalArgumentException.class, () -> lcd.setVoltageMultiplier(5));
        int[] codes = {0, 2, 1, 3};
        for (int level = 0; level < 4; level++) {
            c.writes().clear();
            lcd.setTemperatureCoefficient(level);
            assertLog(ext(0x10 | codes[level]), c.writes());
        }
        assertThrows(IllegalArgumentException.class, () -> lcd.setTemperatureCoefficient(4));
        c.writes().clear();
        lcd.setOrientation(true, true);
        assertLog(ext(0x07), c.writes());
        lcd.setOrientation(false, false);
        c.writes().clear();
        lcd.setScreen(true);
        assertLog(ext(0x03), c.writes());
    }

    @Test
    void customCharsAndIcons() throws Exception {
        MockConnection c = new MockConnection();
        PCF2119Full lcd = new PCF2119Full(c);
        lcd.setCursor(3, 1);
        c.writes().clear();
        lcd.createChar(2, HEART);
        List<byte[]> want = ins(0x80, 0x40 | 16);
        want.add(b(0x40, 0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00));
        want.addAll(ins(0xC3));
        assertLog(want, c.writes());
        c.writes().clear();
        lcd.createChar(9, new int[]{0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF});
        want = ins(0xC0, 0x40 | 8);
        want.add(data(0x40, 8, 0x1F));
        want.addAll(ins(0xC3));
        assertLog(want, c.writes());
        assertThrows(IllegalArgumentException.class, () -> lcd.createChar(16, HEART));
        assertThrows(IllegalArgumentException.class, () -> lcd.createChar(0, new int[7]));
        lcd.setEntryMode(false, false);
        c.writes().clear();
        lcd.createChar(0, HEART);
        assertArrayEquals(i(0x06), c.writes().get(0));
        assertArrayEquals(i(0x04), last(c));
        lcd.setEntryMode(true, false);

        lcd.setCursor(0, 0);
        c.writes().clear();
        lcd.setIcon(7, true, false);
        want = ins(0x80, 0x41);
        want.add(b(0x40, 0x04));
        want.addAll(ins(0x80));
        assertLog(want, c.writes());
        c.writes().clear();
        lcd.setIcon(9, true, false);
        assertArrayEquals(b(0x40, 0x05), c.writes().get(2));
        c.writes().clear();
        lcd.setIcon(7, false, false);
        assertArrayEquals(b(0x40, 0x01), c.writes().get(2));
        assertThrows(IllegalArgumentException.class, () -> lcd.setIcon(160, true, false));
        c.writes().clear();
        lcd.setIcon(0, true, true);
        assertEquals(4, c.writes().size());

        c.writes().clear();
        lcd.setIconMode(false, true, false);
        assertLog(ext(0x0A), c.writes().subList(0, 3));
        assertArrayEquals(i(0x80), c.writes().get(3));
        assertArrayEquals(i(0x60), c.writes().get(4));
        byte[] odd = c.writes().get(5);
        assertEquals(33, odd.length);
        assertArrayEquals(b(0x40, 0x00, 0x01), Arrays.copyOf(odd, 3));
        c.writes().clear();
        lcd.setIcon(1, true, true);
        assertArrayEquals(b(0x40, 0x18), c.writes().get(2));
        assertArrayEquals(b(0x40, 0x00), c.writes().get(6));
        c.writes().clear();
        lcd.setIconMode(true, false, true);
        assertLog(ext(0x0D), c.writes());
        lcd.setIconMode(false, false, false);
        c.writes().clear();
        lcd.clearIcons();
        want = ins(0x80, 0x40);
        want.add(data(0x40, 32, 0));
        want.addAll(ins(0x80));
        assertLog(want, c.writes());

        MockConnection c2 = new MockConnection();
        PCF2119Full l2 = new PCF2119Full(c2, 2113, "A", 0);
        c2.writes().clear();
        l2.clearIcons();
        assertArrayEquals(data(0x40, 24, 0), c2.writes().get(2));
        assertThrows(IllegalArgumentException.class, () -> l2.setIcon(120, true, false));

        lcd.writeChars(b(1, 2, 3));
        assertArrayEquals(b(0x40, 1, 2, 3), last(c));
    }

    @Test
    void resetAndReadBusy() throws Exception {
        MockConnection c = new MockConnection();
        PCF2119Full lcd = new PCF2119Full(c, 2119, "A", 5.0);
        lcd.setVoltageMultiplier(3);
        lcd.configure(PCF2119Full.LAYOUT_1_LINE);
        c.writes().clear();
        lcd.resetByInstruction();
        assertLog(ins(0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41, 0x80 | 40, 0xC0, 0x30), c.writes().subList(0, 12));

        c.setRegister(0x00, 0x85);
        PCF2119Full.BusyStatus s = lcd.readBusy();
        assertTrue(s.busy());
        assertEquals(5, s.address());
        c.setRegister(0x00, 0x13);
        s = lcd.readBusy();
        assertFalse(s.busy());
        assertEquals(0x13, s.address());
    }
}
