package it.uhde.periph.chips.display;

import it.uhde.periph.connection.CharLcdConnectionMock;
import it.uhde.periph.connection.I2CCharLcdConnection;
import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.OutputPin;
import it.uhde.periph.connection.PCF8574CharLcdConnection;
import it.uhde.periph.connection.ParallelCharLcdConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Hd44780Test {

    /** Instruction and data events since the last call, e.g. "I80 D41". */
    private static String writes(CharLcdConnectionMock m) {
        String out = m.events().stream().filter(e -> e.startsWith("I ") || e.startsWith("D "))
                .map(e -> e.replace(" ", "")).collect(Collectors.joining(" "));
        m.events().clear();
        return out;
    }

    private static Hd44780Full full(CharLcdConnectionMock m) throws IOException {
        var lcd = new Hd44780Full(m);
        m.events().clear();
        return lcd;
    }

    @Test
    void initSequence() throws Exception {
        var m = new CharLcdConnectionMock();
        new Hd44780Minimal(m);
        assertEquals(List.of("reset", "backlight true", "I 28", "us 100", "I 08", "us 100", "I 01", "ms 10",
                "I 06", "us 100", "I 0C", "us 100"), m.events());
        var wide = new CharLcdConnectionMock(8, false);
        new Hd44780Full(wide, 16, 1, "A00", true);
        assertEquals("I 34", wide.events().get(2));
        var two = new CharLcdConnectionMock();
        new Hd44780Full(two, 16, 2, "A00", true);
        assertEquals("I 28", two.events().get(2));
        for (int[] bad : new int[][]{{16, 3}, {40, 4}, {0, 2}}) {
            var unused = new CharLcdConnectionMock();
            assertThrows(IllegalArgumentException.class, () -> new Hd44780Minimal(unused, bad[0], bad[1], "A00"));
            assertTrue(unused.events().isEmpty());
        }
        assertThrows(IllegalArgumentException.class, () -> new Hd44780Minimal(m, 16, 2, "A01"));
        var failing = new CharLcdConnectionMock();
        failing.failWrites();
        assertThrows(IOException.class, () -> new Hd44780Minimal(failing));
    }

    @Test
    void cursorTextAndRows() throws Exception {
        var m = new CharLcdConnectionMock();
        var lcd = new Hd44780Full(m, 20, 4, "A00");
        m.events().clear();
        String[] want = {"I82", "IC2", "I96", "ID6"};
        for (int row = 0; row < 4; row++) {
            lcd.setCursor(2, row);
            assertEquals(want[row], writes(m));
        }
        lcd.setCursor(20, 0);
        lcd.setCursor(0, 4);
        lcd.setCursor(-1, 0);
        assertEquals("", writes(m));
        lcd.clear();
        lcd.home();
        assertEquals(List.of("I 01", "ms 5", "I 02", "ms 5"), m.events());
        m.events().clear();
        lcd.printAt(1, 1, "Hi");
        lcd.writeChar(0xF4);
        assertEquals("IC1 D48 D69 DF4", writes(m));
    }

    @Test
    void characterSets() throws Exception {
        var m = new CharLcdConnectionMock();
        var lcd = full(m);
        lcd.write("\u0000\u0007\n\u0010\\~}¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█｡ﾟé😀");
        assertEquals("D00 D07 D0A D3F D3F D3F D7D D5C D7E D7F DDF DE0 DE1 DE2 DE2 DE3 DE4 DE4 DE5 DE6 DE8 DEC DEE "
                + "DEF DF2 DF3 DF4 DF5 DF6 DF7 DFD DFF DA1 DDF D3F D3F", writes(m));
        var a02 = new Hd44780Full(m, 16, 2, "A02");
        m.events().clear();
        a02.write("\\~⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμµé°¨ÿ€");
        assertEquals("D5C D7E D7F D18 D19 D1A D1B D1C D1D D90 D93 D94 D95 D97 D99 D9A D9B D9C D9D D9E DA8 DB8 DB5 "
                + "DB5 DE9 DB0 D3F DFF D3F", writes(m));
    }

    @Test
    void displayControl() throws Exception {
        var m = new CharLcdConnectionMock();
        var lcd = full(m);
        lcd.display(false);
        lcd.cursor(true, true);
        lcd.display(true);
        lcd.cursor(true, false);
        lcd.cursor(false, true);
        lcd.cursor(false, false);
        assertEquals("I08 I0B I0F I0E I0D I0C", writes(m));
        lcd.backlight(false);
        assertEquals(List.of("backlight false"), m.events());
        m.events().clear();
        lcd.setEntryMode(true, true);
        lcd.setEntryMode(false, false);
        lcd.shiftCursor(true);
        lcd.shiftCursor(false);
        lcd.shiftDisplay(true);
        lcd.shiftDisplay(false);
        assertEquals("I07 I04 I14 I10 I1C I18", writes(m));
        lcd.sendCommand(0x02);
        lcd.sendCommand(0x80);
        lcd.sendData(0x41);
        assertEquals(List.of("I 02", "ms 5", "I 80", "us 100", "D 41", "us 100"), m.events());
    }

    private static String restored(Hd44780Full lcd, CharLcdConnectionMock m) throws IOException {
        lcd.createChar(0, new int[8]);
        String w = writes(m);
        return w.substring(w.lastIndexOf(' ') + 1);
    }

    @Test
    void createChar() throws Exception {
        var m = new CharLcdConnectionMock();
        var lcd = full(m);
        int[] ramp = {1, 2, 3, 4, 5, 6, 7, 8};
        lcd.setCursor(3, 1);
        lcd.write("ab");
        m.events().clear();
        lcd.createChar(2, new int[]{0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF});
        assertEquals("I50 D00 D0A D1F D1F D0E D04 D00 D1F IC5", writes(m));
        lcd.shiftCursor(false);
        assertEquals("IC4", restored(lcd, m));
        lcd.clear();
        assertEquals("I80", restored(lcd, m));
        lcd.setDdramAddress(0x27);
        lcd.writeChar(' ');
        assertEquals("IC0", restored(lcd, m));
        lcd.setDdramAddress(0x67);
        lcd.writeChar(' ');
        assertEquals("I80", restored(lcd, m));
        lcd.shiftCursor(false);
        assertEquals("IE7", restored(lcd, m));
        lcd.home();
        assertEquals("I80", restored(lcd, m));
        lcd.setDdramAddress(0x05);
        lcd.setEntryMode(false, false);
        lcd.writeChar(' ');
        m.events().clear();
        lcd.createChar(1, ramp);
        assertEquals("I4F D08 D07 D06 D05 D04 D03 D02 D01 I84", writes(m));
        lcd.clear();
        m.events().clear();
        lcd.createChar(1, ramp);
        assertTrue(writes(m).startsWith("I48 "));
        assertThrows(IllegalArgumentException.class, () -> lcd.createChar(8, ramp));
        assertThrows(IllegalArgumentException.class, () -> lcd.createChar(0, new int[7]));
        var tall = new Hd44780Full(m, 16, 1, "A00", true);
        m.events().clear();
        int[] rows = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        tall.createChar(3, rows);
        assertEquals("I70 D01 D02 D03 D04 D05 D06 D07 D08 D09 D0A I80", writes(m));
        assertThrows(IllegalArgumentException.class, () -> tall.createChar(4, rows));
        assertThrows(IllegalArgumentException.class, () -> tall.createChar(0, ramp));
    }

    private static String hex(List<byte[]> writes) {
        return writes.stream().map(w -> {
            var s = new StringBuilder();
            for (byte b : w) s.append(String.format("%02X", b & 0xFF));
            return s.toString();
        }).collect(Collectors.joining(" "));
    }

    @Test
    void pcf8574Link() throws Exception {
        var bus = new MockConnection();
        List<String> waits = new ArrayList<>();
        var link = new PCF8574CharLcdConnection(bus) {
            @Override public void delayUs(int us) { waits.add("us " + us); }
            @Override public void delayMs(int ms) { waits.add("ms " + ms); }
        };
        assertEquals(4, link.interfaceBits());
        assertTrue(link.hasBacklight());
        link.resetInterface();
        assertEquals("08 3C38 3C38 3C38 2C28", hex(bus.writes()));
        assertEquals(List.of("ms 50", "ms 5", "us 150", "us 150", "us 150"), waits);
        bus.writes().clear();
        link.write(0x28, false);
        link.write(0x41, true);
        link.write(0x42, true);
        assertEquals("2C288C88 494D491D19 4D492D29", hex(bus.writes()));
        bus.writes().clear();
        link.setBacklight(false);
        link.write(0x41, true);
        link.write(0x01, false);
        assertEquals("01 45411511 0004001410", hex(bus.writes()));
        bus.writes().clear();
        new PCF8574CharLcdConnection(bus, new PCF8574CharLcdConnection.Pins(6, 5, 4, 7, 0, 1, 2, 3)).write(0xA5, true);
        assertEquals("CADACAD5C5", hex(bus.writes()));
    }

    @Test
    void parallelLink() throws Exception {
        List<String> log = new ArrayList<>();
        java.util.function.Function<String, OutputPin> pin = name -> new OutputPin() {
            @Override public void set(boolean high) { log.add(name + "=" + (high ? 1 : 0)); }
            @Override public void close() {}
        };
        var link = new ParallelCharLcdConnection(pin.apply("rs"), pin.apply("e"), pin.apply("d4"), pin.apply("d5"),
                pin.apply("d6"), pin.apply("d7"), pin.apply("bl")) {
            @Override public void delayUs(int us) { log.add("us " + us); }
            @Override public void delayMs(int ms) { log.add("ms " + ms); }
        };
        var bare = new ParallelCharLcdConnection(pin.apply("rs"), pin.apply("e"), pin.apply("d4"), pin.apply("d5"),
                pin.apply("d6"), pin.apply("d7"));
        assertTrue(link.hasBacklight());
        assertFalse(bare.hasBacklight());
        link.resetInterface();
        assertEquals("0:3 0:3 0:3 0:2", latched(log));
        assertEquals(List.of("ms 50", "ms 5", "us 150", "us 150", "us 150"),
                log.stream().filter(e -> e.startsWith("ms") || e.equals("us 150")).toList());
        log.clear();
        link.write(0xA5, true);
        assertEquals("1:A 1:5", latched(log));
        assertEquals(List.of("rs=1", "d4=0", "d5=1", "d6=0", "d7=1", "us 1", "e=1", "us 1", "e=0"),
                log.subList(0, 9));
    }

    /** "rs:nibble" for every falling edge of E. */
    private static String latched(List<String> log) {
        var level = new HashMap<String, Integer>();
        List<String> out = new ArrayList<>();
        for (String entry : log) {
            int eq = entry.indexOf('=');
            if (eq < 0) continue;
            String name = entry.substring(0, eq);
            int v = entry.charAt(eq + 1) - '0';
            if (name.equals("e") && level.getOrDefault("e", 0) == 1 && v == 0) {
                out.add(level.get("rs") + ":" + Integer.toHexString(level.get("d4") | level.get("d5") << 1
                        | level.get("d6") << 2 | level.get("d7") << 3).toUpperCase());
            }
            level.put(name, v);
        }
        return String.join(" ", out);
    }

    @Test
    void nativeI2cLink() throws Exception {
        var bus = new MockConnection();
        List<String> waits = new ArrayList<>();
        var link = new I2CCharLcdConnection(bus) {
            @Override public void delayMs(int ms) { waits.add("ms " + ms); }
        };
        link.resetInterface();
        link.write(0x38, false);
        link.write(0x41, true);
        link.setBacklight(true);
        assertEquals("0038 4041", hex(bus.writes()));
        assertEquals(List.of("ms 50"), waits);
        assertEquals(8, link.interfaceBits());
        assertFalse(link.hasBacklight());
    }
}
