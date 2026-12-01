package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BU9796Test {

    @BeforeAll
    static void noWaits() {
        BU9796Minimal.waitPercent = 0;
    }

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static byte[] zeros(int[] head, int n) {
        byte[] out = new byte[head.length + n];
        for (int i = 0; i < head.length; i++) out[i] = (byte) head[i];
        return out;
    }

    private static byte[] last(MockConnection c) {
        List<byte[]> w = c.writes();
        return w.get(w.size() - 1);
    }

    @Test
    void initSequence() throws Exception {
        MockConnection c = new MockConnection();
        new BU9796Minimal(c);
        assertEquals(2, c.writes().size());
        assertArrayEquals(zeros(new int[] {0xF2, 0xE2, 0xC0, 0xFC, 0x00}, 15), c.writes().get(0));
        assertArrayEquals(b(0xF5), c.writes().get(1));
        assertEquals(0x3E, BU9796Minimal.DEFAULT_ADDRESS);
        assertEquals(15, BU9796Minimal.SEGMENTS);
        assertEquals(8, BU9796Minimal.COMMONS);
    }

    @Test
    void segmentsRawAndClear() throws Exception {
        MockConnection c = new MockConnection();
        BU9796Minimal lcd = new BU9796Minimal(c);
        lcd.setSegment(3, 5);
        assertArrayEquals(b(0x03, 0x20), last(c));
        lcd.setSegment(3, 0, true);
        assertArrayEquals(b(0x03, 0x21), last(c));
        lcd.setSegment(3, 5, false);
        assertArrayEquals(b(0x03, 0x01), last(c));
        lcd.setSegment(14, 7, true);
        assertArrayEquals(b(0x0E, 0x80), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSegment(15, 0, true));
        assertThrows(IllegalArgumentException.class, () -> lcd.setSegment(0, 8, true));

        lcd.update();
        byte[] expect = zeros(new int[] {0x00}, 15);
        expect[4] = 0x01;
        expect[15] = (byte) 0x80;
        assertArrayEquals(expect, last(c));

        lcd.writeRaw(13, b(0xAA, 0x55));
        assertArrayEquals(b(0x0D, 0xAA, 0x55), last(c));
        lcd.update();
        assertEquals((byte) 0xAA, last(c)[14]);
        assertEquals((byte) 0x55, last(c)[15]);
        assertThrows(IllegalArgumentException.class, () -> lcd.writeRaw(14, b(1, 2)));
        assertThrows(IllegalArgumentException.class, () -> lcd.writeRaw(15, b()));

        lcd.clear();
        assertArrayEquals(zeros(new int[] {0x00}, 15), last(c));
        lcd.update();
        assertArrayEquals(zeros(new int[] {0x00}, 15), last(c));
    }

    @Test
    void displayInversionContrastDutyPixels() throws Exception {
        MockConnection c = new MockConnection();
        BU9796Full lcd = new BU9796Full(c);
        lcd.displayOff();
        assertArrayEquals(b(0xF4), last(c));
        lcd.displayOn();
        assertArrayEquals(b(0xF5), last(c));
        lcd.setInversion(true);
        assertArrayEquals(b(0xF1), last(c));
        lcd.displayOff();
        assertArrayEquals(b(0xF0), last(c));
        lcd.setInversion(false);
        assertArrayEquals(b(0xF4), last(c));
        lcd.setContrast(0);
        assertArrayEquals(b(0xC0), last(c));
        lcd.setContrast(31);
        assertArrayEquals(b(0xDF), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setContrast(32));
        lcd.setDuty(false);
        assertArrayEquals(b(0xFD), last(c));
        lcd.setDuty(true);
        assertArrayEquals(b(0xFC), last(c));
        lcd.allPixels(BU9796Full.AllPixels.ON);
        assertArrayEquals(b(0xFA), last(c));
        lcd.allPixels(BU9796Full.AllPixels.OFF);
        assertArrayEquals(b(0xF9), last(c));
        lcd.allPixels(BU9796Full.AllPixels.NORMAL);
        assertArrayEquals(b(0xF8), last(c));
    }

    @Test
    void frameRates() throws Exception {
        MockConnection c = new MockConnection();
        BU9796Full lcd = new BU9796Full(c);
        int[][] rates = {{80, 0xE2, 0xFC}, {71, 0xE6, 0xFC}, {64, 0xEA, 0xFC}, {50, 0xEE, 0xFC},
            {233, 0xE2, 0xFE}, {197, 0xE6, 0xFE}, {160, 0xEA, 0xFE}, {122, 0xEE, 0xFE}};
        for (int[] r : rates) {
            lcd.setFrameRate(r[0]);
            assertArrayEquals(b(r[1], r[2]), last(c));
        }
        lcd.setDuty(false);
        assertArrayEquals(b(0xFF), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.setFrameRate(100));
    }

    @Test
    void registersPixelsAndReset() throws Exception {
        MockConnection c = new MockConnection();
        BU9796Full lcd = new BU9796Full(c);
        c.queueRead(b(0x4A));
        assertEquals(0x4A, lcd.readRegister(1));
        assertArrayEquals(b(0x8F), last(c));
        c.queueRead(b(0xA4));
        assertEquals(0xA4, lcd.readRegister(2));
        assertArrayEquals(b(0x90), last(c));
        assertThrows(IllegalArgumentException.class, () -> lcd.readRegister(3));

        lcd.setSegment(7, 2, true);
        int n = c.writes().size();
        assertTrue(lcd.getPixel(7, 2));
        assertFalse(lcd.getPixel(7, 3));
        assertEquals(n, c.writes().size());
        assertThrows(IllegalArgumentException.class, () -> lcd.getPixel(15, 0));

        lcd.setInversion(true);
        lcd.setFrameRate(122);
        lcd.setDuty(false);
        lcd.softwareReset();
        assertArrayEquals(b(0xF2), last(c));
        lcd.displayOn();
        assertArrayEquals(b(0xF5), last(c));
        lcd.setDuty(false);
        assertArrayEquals(b(0xFD), last(c));
        assertTrue(lcd.getPixel(7, 2));
    }
}
