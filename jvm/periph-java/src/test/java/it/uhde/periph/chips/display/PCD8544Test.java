package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PCD8544Test {

    /** Command bytes (as hex pairs) among the events from index {@code from}. */
    private static String commands(MockDisplayConnection c, int from) {
        StringBuilder s = new StringBuilder();
        for (String e : c.events().subList(from, c.events().size())) {
            if (e.startsWith("command:")) s.append(e, 8, 10);
        }
        return s.toString();
    }

    /** RAM data (as hex) among the events from index {@code from}. */
    private static String data(MockDisplayConnection c, int from) {
        StringBuilder s = new StringBuilder();
        for (String e : c.events().subList(from, c.events().size())) {
            if (e.startsWith("data:")) s.append(e.substring(5));
        }
        return s.toString();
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
    void initialisationPixelsAndShow() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        PCD8544Minimal lcd = new PCD8544Minimal(c);
        assertEquals("reset", c.events().get(0));
        assertEquals("210413bc2040800c", commands(c, 0));
        assertEquals("00".repeat(504), data(c, 0));
        lcd.setPixel(3, 10);
        lcd.setPixel(83, 47);
        lcd.setPixel(84, 0);
        int n = c.events().size();
        lcd.show();
        assertEquals("4080", commands(c, n));
        String frame = data(c, n);
        assertEquals(1008, frame.length());
        assertEquals("04", frame.substring(87 * 2, 88 * 2));
        assertEquals("80", frame.substring(503 * 2));
    }

    @Test
    void argumentsAndDriveSettings() throws Exception {
        MockDisplayConnection bad = new MockDisplayConnection();
        assertThrows(IllegalArgumentException.class, () -> new PCD8544Minimal(bad, 91, 3, 0));
        assertThrows(IllegalArgumentException.class, () -> new PCD8544Minimal(bad, 60, 8, 0));
        assertThrows(IllegalArgumentException.class, () -> new PCD8544Minimal(bad, 60, 3, 4));
        assertTrue(bad.events().isEmpty());
        MockDisplayConnection c = new MockDisplayConnection();
        PCD8544Full lcd = new PCD8544Full(c);
        assertEquals("21da20", sent(c, () -> lcd.setContrast(90)));
        assertEquals("211420", sent(c, () -> lcd.setBias(4)));
        assertEquals("210620", sent(c, () -> lcd.setTempCoefficient(2)));
        assertThrows(IllegalArgumentException.class, () -> lcd.setContrast(91));
        assertThrows(IllegalArgumentException.class, () -> lcd.setBias(8));
        assertThrows(IllegalArgumentException.class, () -> lcd.setTempCoefficient(4));
        assertThrows(IllegalArgumentException.class, () -> lcd.blit(0, 3, new byte[] {1}, 1));
        assertEquals("0000", sent(c, () -> lcd.sendCommand(0, 0)));
    }

    @Test
    void displayModePriority() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        PCD8544Full lcd = new PCD8544Full(c);
        assertEquals("0d", sent(c, () -> lcd.setInvert(true)));
        assertEquals("09", sent(c, () -> lcd.setAllOn(true)));
        assertEquals("", sent(c, () -> lcd.setInvert(true)));
        assertEquals("08", sent(c, () -> lcd.setDisplay(false)));
        assertEquals("", sent(c, () -> lcd.setInvert(false)));
        assertEquals("", sent(c, () -> lcd.setAllOn(true)));
        assertEquals("09", sent(c, () -> lcd.setDisplay(true)));
        lcd.setInvert(true);
        assertEquals("0d", sent(c, () -> lcd.setAllOn(false)));
        assertEquals("0c", sent(c, () -> lcd.setInvert(false)));
    }

    @Test
    void sleepWakeRefreshAndDrawing() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        PCD8544Full lcd = new PCD8544Full(c);
        lcd.fill(true);
        int n = c.events().size();
        lcd.sleep();
        assertEquals("08408024", commands(c, n));
        assertEquals("00".repeat(504), data(c, n));
        assertTrue(lcd.getPixel(0, 0));
        n = c.events().size();
        lcd.wake();
        assertEquals("2040800c", commands(c, n));
        assertEquals("ff".repeat(504), data(c, n));
        lcd.setContrast(10);
        lcd.setInvert(true);
        n = c.events().size();
        lcd.refresh();
        assertEquals("reset", c.events().get(n));
        assertEquals("2104138a2040800d", commands(c, n));
        n = c.events().size();
        lcd.showPage(2);
        assertEquals("4280", commands(c, n));
        assertEquals("ff".repeat(84), data(c, n));
        n = c.events().size();
        lcd.showPage(6);
        assertEquals(n, c.events().size());
        lcd.fill(false);
        lcd.drawLine(0, 0, 9, 9, true);
        assertTrue(lcd.getPixel(5, 5));
        assertFalse(lcd.getPixel(5, 6));
        lcd.drawRect(10, 20, 3, 3, true, true);
        assertTrue(lcd.getPixel(12, 22));
        lcd.blit(4, 8, new byte[] {(byte) 0xFF, 0x01}, 1);
        assertTrue(lcd.getPixel(4, 15));
        assertFalse(lcd.getPixel(5, 9));
    }
}
