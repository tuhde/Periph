package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PCF2116Test {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] i(int instruction) {
        return b(0x00, instruction);
    }

    private static byte[] last(MockConnection c) {
        var w = c.writes();
        return w.get(w.size() - 1);
    }

    private static byte[] prev(MockConnection c, int back) {
        var w = c.writes();
        return w.get(w.size() - 1 - back);
    }

    private static final int[] HEART = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};

    @Test
    void minimalInitAndText() throws Exception {
        MockConnection c = new MockConnection();
        PCF2116Minimal lcd = new PCF2116Minimal(c);
        assertEquals(4, c.writes().size());
        assertArrayEquals(i(0x28), c.writes().get(0));
        assertArrayEquals(i(0x0C), c.writes().get(1));
        assertArrayEquals(i(0x01), c.writes().get(2));
        assertArrayEquals(i(0x06), c.writes().get(3));
        assertEquals(24, PCF2116Minimal.COLUMNS);
        assertEquals(2, PCF2116Minimal.ROWS);

        lcd.clear();
        assertArrayEquals(i(0x01), last(c));
        lcd.home();
        assertArrayEquals(i(0x02), last(c));
        lcd.setCursor(5, 0);
        assertArrayEquals(i(0x85), last(c));
        lcd.setCursor(5, 1);
        assertArrayEquals(i(0xC5), last(c));
        int n = c.writes().size();
        lcd.setCursor(24, 0);
        lcd.setCursor(0, 2);
        lcd.setCursor(-1, 0);
        assertEquals(n, c.writes().size());

        lcd.write("Hi");
        assertArrayEquals(b(0x40, 0x48, 0x69), last(c));
        lcd.write("aé~\u007f");
        assertArrayEquals(b(0x40, 0x61, 0x3F, 0x7E, 0x3F), last(c));
        n = c.writes().size();
        lcd.write("");
        assertEquals(n, c.writes().size());
        lcd.writeChar(0x1FF);
        assertArrayEquals(b(0x40, 0xFF), last(c));
        lcd.printAt(2, 1, "X");
        assertArrayEquals(i(0xC2), prev(c, 1));
        assertArrayEquals(b(0x40, 0x58), last(c));
    }

    @Test
    void layoutsAndDisplayControl() throws Exception {
        MockConnection c = new MockConnection();
        PCF2116Full lcd = new PCF2116Full(c);
        assertArrayEquals(i(0x28), c.writes().get(0));
        assertEquals(2, lcd.lines());
        assertEquals(24, lcd.columns());
        int[][] cases = {{PCF2116Full.LAYOUT_1X24, 0x20, 1, 24}, {PCF2116Full.LAYOUT_2X12, 0x20, 2, 12},
                {PCF2116Full.LAYOUT_2X24, 0x28, 2, 24}, {PCF2116Full.LAYOUT_4X12, 0x2C, 4, 12}};
        for (int[] cs : cases) {
            lcd.configure(cs[0], false);
            assertArrayEquals(i(cs[1]), last(c), "layout " + cs[0]);
            assertEquals(cs[2], lcd.lines());
            assertEquals(cs[3], lcd.columns());
        }
        lcd.configure(PCF2116Full.LAYOUT_2X24, true);
        assertArrayEquals(i(0x2A), last(c));
        int n = c.writes().size();
        assertThrows(IllegalArgumentException.class, () -> lcd.configure(7, false));
        assertEquals(n, c.writes().size());
        MockConnection c4 = new MockConnection();
        new PCF2116Full(c4, PCF2116Full.LAYOUT_4X12, true);
        assertArrayEquals(i(0x2E), c4.writes().get(0));

        lcd.configure(PCF2116Full.LAYOUT_4X12, false);
        int[] bases = {0x00, 0x20, 0x40, 0x60};
        for (int row = 0; row < 4; row++) {
            lcd.setCursor(3, row);
            assertArrayEquals(i(0x80 | (bases[row] + 3)), last(c), "row " + row);
        }
        n = c.writes().size();
        lcd.setCursor(12, 0);
        lcd.setCursor(0, 4);
        assertEquals(n, c.writes().size());
        lcd.configure(PCF2116Full.LAYOUT_1X24, false);
        lcd.setCursor(23, 0);
        assertArrayEquals(i(0x80 | 23), last(c));
        lcd.configure(PCF2116Full.LAYOUT_2X24, false);

        lcd.display(false);
        assertArrayEquals(i(0x08), last(c));
        lcd.display(true);
        assertArrayEquals(i(0x0C), last(c));
        lcd.cursor(true, true);
        assertArrayEquals(i(0x0F), last(c));
        lcd.cursor(true, false);
        assertArrayEquals(i(0x0E), last(c));
        lcd.display(false);
        assertArrayEquals(i(0x0A), last(c));
        lcd.cursor(false, false);
        lcd.display(true);
        assertArrayEquals(i(0x0C), last(c));

        lcd.setEntryMode(true, false);
        assertArrayEquals(i(0x06), last(c));
        lcd.setEntryMode(false, true);
        assertArrayEquals(i(0x05), last(c));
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
    void createCharAndRawWrites() throws Exception {
        MockConnection c = new MockConnection();
        PCF2116Full lcd = new PCF2116Full(c);
        lcd.createChar(2, HEART);
        assertArrayEquals(i(0x40 | 16), prev(c, 2));
        byte[] data = new byte[9];
        data[0] = 0x40;
        for (int k = 0; k < 8; k++) data[1 + k] = (byte) HEART[k];
        assertArrayEquals(data, prev(c, 1));
        assertArrayEquals(i(0x80), last(c));

        int[] solid = new int[8];
        Arrays.fill(solid, 0xFF);
        lcd.createChar(9, solid);
        assertArrayEquals(i(0x40), prev(c, 2));
        byte[] high = prev(c, 1);
        assertEquals(81, high.length);
        assertEquals(0x40, high[0]);
        for (int k = 0; k < 8; k++) {
            assertEquals((byte) HEART[k], high[1 + 16 + k]);
            assertEquals(0x1F, high[high.length - 8 + k]);
        }
        int n = c.writes().size();
        assertThrows(IllegalArgumentException.class, () -> lcd.createChar(16, HEART));
        assertThrows(IllegalArgumentException.class, () -> lcd.createChar(0, new int[7]));
        assertEquals(n, c.writes().size());

        lcd.writeChars(b(1, 2, 3));
        assertArrayEquals(b(0x40, 1, 2, 3), last(c));
    }

    @Test
    void resetByInstructionAndReadBusy() throws Exception {
        MockConnection c = new MockConnection();
        PCF2116Full lcd = new PCF2116Full(c);
        int start = c.writes().size();
        lcd.resetByInstruction();
        var w = c.writes();
        assertEquals(start + 7, w.size());
        for (int k = 0; k < 3; k++) assertArrayEquals(i(0x30), w.get(start + k));
        assertArrayEquals(i(0x28), w.get(start + 3));
        assertArrayEquals(i(0x0C), w.get(start + 4));
        assertArrayEquals(i(0x01), w.get(start + 5));
        assertArrayEquals(i(0x06), w.get(start + 6));

        c.queueRead(b(0x85));
        PCF2116Full.BusyStatus s = lcd.readBusy();
        assertTrue(s.busy());
        assertEquals(5, s.address());
        assertArrayEquals(b(0x20), last(c));
        c.queueRead(b(0x13));
        s = lcd.readBusy();
        assertFalse(s.busy());
        assertEquals(0x13, s.address());
    }
}
