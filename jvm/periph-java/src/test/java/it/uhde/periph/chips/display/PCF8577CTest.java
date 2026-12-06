package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PCF8577CTest {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] last(MockConnection c) {
        var w = c.writes();
        return w.get(w.size() - 1);
    }

    @Test
    void minimal() throws Exception {
        MockConnection c = new MockConnection();
        PCF8577CMinimal lcd = new PCF8577CMinimal(c);
        assertEquals(1, c.writes().size());
        assertArrayEquals(b(0x00, 0, 0, 0, 0), c.writes().get(0));
        assertEquals(0x3A, PCF8577CMinimal.I2C_ADDRESS);

        lcd.writeSegments(0x80000001);
        assertArrayEquals(b(0x00, 0x01, 0x00, 0x00, 0x80), last(c));
        lcd.writeSegments(0x04030201);
        assertArrayEquals(b(0x00, 1, 2, 3, 4), last(c));
        lcd.clear();
        assertArrayEquals(b(0x00, 0, 0, 0, 0), last(c));
        lcd.setSegment(1, true);
        assertArrayEquals(b(0x00, 0x01, 0, 0, 0), last(c));
        lcd.setSegment(32, true);
        assertArrayEquals(b(0x00, 0x01, 0, 0, 0x80), last(c));
        lcd.setSegment(9, true);
        assertArrayEquals(b(0x00, 0x01, 0x01, 0, 0x80), last(c));
        lcd.setSegment(1, false);
        assertArrayEquals(b(0x00, 0x00, 0x01, 0, 0x80), last(c));
        int n = c.writes().size();
        assertThrows(IllegalArgumentException.class, () -> lcd.setSegment(0, true));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSegment(33, true));
        assertEquals(n, c.writes().size());

        lcd.writeRaw(b(0xAA));
        assertArrayEquals(b(0x00, 0xAA), last(c));
        lcd.setSegment(2, true);
        assertArrayEquals(b(0x00, 0xAA, 0x01, 0, 0x80), last(c));
        lcd.writeRaw(b(1, 2, 3, 4));
        assertArrayEquals(b(0x00, 1, 2, 3, 4), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.writeRaw(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> lcd.writeRaw(new byte[5]));
        assertEquals(n + 3, c.writes().size());
    }

    @Test
    void fullDirectBanksAndCascade() throws Exception {
        MockConnection c = new MockConnection();
        PCF8577CFull lcd = new PCF8577CFull(c);
        assertEquals(1, c.writes().size());
        lcd.writeSegments(3);
        assertArrayEquals(b(0x00, 0x03, 0, 0, 0), last(c));

        lcd.writeBank(1, 0x0000FF00);
        assertArrayEquals(b(0x01, 0x00, 0xFF, 0x00, 0x00), last(c));
        lcd.writeBank(0, 0x01020304);
        assertArrayEquals(b(0x00, 4, 3, 2, 1), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.writeBank(2, 0));

        int n = c.writes().size();
        lcd.showBank(1);
        assertArrayEquals(b(0x40), last(c));
        assertEquals(n + 1, c.writes().size());
        lcd.writeBank(0, 0x11);
        assertArrayEquals(b(0x40, 0x11, 0, 0, 0), last(c));
        lcd.writeBank(1, 0x22);
        assertArrayEquals(b(0x41, 0x22, 0, 0, 0), last(c));
        lcd.setSegment(1, true);
        assertArrayEquals(b(0x41, 0x23, 0, 0, 0), last(c));
        lcd.showBank(0);
        assertArrayEquals(b(0x00), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.showBank(2));

        n = c.writes().size();
        lcd.setSubaddress(5);
        assertEquals(n, c.writes().size());
        lcd.writeSegments(1);
        assertArrayEquals(b(0x28, 0x01, 0, 0, 0), last(c));
        lcd.showBank(1);
        assertArrayEquals(b(0x68), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSubaddress(8));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSubaddress(-1));
        lcd.setSubaddress(0);
        lcd.showBank(0);
        lcd.outputExpander(0xA5A5A5A5);
        assertArrayEquals(b(0x00, 0xA5, 0xA5, 0xA5, 0xA5), last(c));
    }

    @Test
    void fullDuplexAndRaw() throws Exception {
        MockConnection c = new MockConnection();
        PCF8577CFull lcd = new PCF8577CFull(c);
        lcd.setMode(true);
        assertArrayEquals(b(0x80), last(c));
        lcd.writeDuplex(0x04030201, 0x08070605);
        assertArrayEquals(b(0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08), last(c));
        lcd.setSegmentDuplex(1, 2, true);
        assertArrayEquals(b(0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08), last(c));
        lcd.setSegmentDuplex(1, 2, false);
        assertArrayEquals(b(0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08), last(c));
        lcd.setSegmentDuplex(32, 1, true);
        assertArrayEquals(b(0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x84, 0x08), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSegmentDuplex(1, 3, true));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSegmentDuplex(0, 1, true));
        lcd.writeSegments(0x0F);
        assertArrayEquals(b(0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08), last(c));
        lcd.writeBank(1, 0);
        assertArrayEquals(b(0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0), last(c));
        lcd.setMode(false);
        assertArrayEquals(b(0x00), last(c));

        MockConnection d = new MockConnection();
        PCF8577CFull x = new PCF8577CFull(d);
        x.writeDuplex(1, 2);
        assertEquals(3, d.writes().size());
        assertArrayEquals(b(0x00, 0x01, 0, 0, 0), d.writes().get(1));
        assertArrayEquals(b(0x01, 0x02, 0, 0, 0), d.writes().get(2));
        x.writeRawAt(0x13, b(1, 2, 3));
        assertArrayEquals(b(0x13, 1, 2, 3), last(d));
        x.showBank(1);
        x.writeRawAt(0x3F, b(0xFF));
        assertArrayEquals(b(0x7F, 0xFF), last(d));
        x.writeRawAt(0x08, new byte[0]);
        assertArrayEquals(b(0x48), last(d));
        assertThrows(IllegalArgumentException.class, () -> x.writeRawAt(64, b(0)));
    }
}
