package it.uhde.periph.chips.display;

import it.uhde.periph.connection.MockDisplayConnection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UC1701Test {

    private interface Action {
        void run() throws Exception;
    }

    /** Command bytes (as hex pairs) among the events from index {@code from}. */
    private static String commands(MockDisplayConnection c, int from) {
        StringBuilder s = new StringBuilder();
        for (String e : c.events().subList(from, c.events().size())) {
            if (e.startsWith("command:")) s.append(e, 8, 10);
        }
        return s.toString();
    }

    private static String sent(MockDisplayConnection c, Action action) throws Exception {
        int n = c.events().size();
        action.run();
        return commands(c, n);
    }

    @Test
    void uc1701Initialisation() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        UC1701Minimal lcd = new UC1701Minimal(c);
        assertEquals(102, lcd.width());
        assertEquals(64, lcd.height());
        assertEquals("reset", c.events().get(0));
        String all = commands(c, 0);
        assertTrue(all.startsWith("aea2a1c040a6a4278110fa90" + "2c2e2f" + "b01000"), all);
        assertTrue(all.endsWith("b81000af"), all);
        lcd.setPixel(101, 63);
        assertTrue(sent(c, lcd::show).startsWith("b01000"));
    }

    @Test
    void validation() {
        int[][] bad = {{102, 30, 8, 16}, {102, 31, 7, 16}, {102, 30, 7, 38}, {102, 30, 6, 49}, {102, 30, 5, 63}};
        for (int[] a : bad) {
            MockDisplayConnection c = new MockDisplayConnection();
            assertThrows(IllegalArgumentException.class,
                    () -> new UC1701Minimal(c, a[0], 64, a[1], 9, a[2], a[3], true, false));
            assertTrue(c.events().isEmpty());
        }
    }

    @Test
    void uc1701FullCommands() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        UC1701Full lcd = new UC1701Full(c);
        assertEquals("8125", sent(c, () -> lcd.setContrast(37)));
        assertThrows(IllegalArgumentException.class, () -> lcd.setContrast(38));
        assertEquals("26", sent(c, () -> lcd.setResistorRatio(6)));
        assertEquals("8130", sent(c, () -> lcd.setContrast(48)));
        assertThrows(IllegalArgumentException.class, () -> lcd.setResistorRatio(7));
        assertThrows(IllegalArgumentException.class, () -> lcd.setResistorRatio(8));
        assertEquals("fa10", sent(c, () -> lcd.setTempCompensation(-0.05)));
        assertThrows(IllegalArgumentException.class, () -> lcd.setTempCompensation(-0.1));
        assertEquals("aea5", sent(c, lcd::sleep));
        assertEquals("a4af", sent(c, lcd::wake));
        String refresh = sent(c, lcd::refresh);
        assertTrue(refresh.startsWith("e2a2a1c040a6a4268130fa102f"), refresh);
        assertFalse(refresh.contains("f800"), refresh);
    }

    @Test
    void nt7534() throws Exception {
        MockDisplayConnection c = new MockDisplayConnection();
        NT7534Full lcd = new NT7534Full(c);
        assertEquals(128, lcd.width());
        String all = commands(c, 0);
        assertTrue(all.startsWith("aea2a0c840a6a4248120" + "2c2e2f"), all);
        assertEquals("850c", sent(c, () -> lcd.setNLine(13)));
        assertEquals("25", sent(c, () -> lcd.setResistorRatio(5)));
        String refresh = sent(c, lcd::refresh);
        assertTrue(refresh.startsWith("e2a2a0c840a6a4258120850c2f"), refresh);
        assertEquals("84", sent(c, () -> lcd.setNLine(0)));
        assertThrows(IllegalArgumentException.class, () -> lcd.setNLine(33));
    }
}
