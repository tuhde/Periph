package it.uhde.periph.chips.display;

import it.uhde.periph.connection.CharLcdConnectionMock;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class St7032Test {

    private static final String TAIL = " d200 I38 u30 I0C u30 I01 d2 I06 u30";

    /** R reset, I<hh> instruction, D<hh> data, d<ms> and u<us> delays; clears the log. */
    private static String trace(CharLcdConnectionMock m) {
        String out = m.events().stream().map(e -> {
            if (e.equals("reset")) return "R";
            if (e.startsWith("I ") || e.startsWith("D ")) return e.replace(" ", "");
            if (e.startsWith("ms ")) return "d" + e.substring(3);
            if (e.startsWith("us ")) return "u" + e.substring(3);
            return "?";
        }).collect(Collectors.joining(" "));
        m.events().clear();
        return out;
    }

    private static St7032Full full(CharLcdConnectionMock m) throws IOException {
        var lcd = new St7032Full(m);
        m.events().clear();
        return lcd;
    }

    @Test
    void initSequenceAndGeometry() throws Exception {
        var m = new CharLcdConnectionMock(8, false);
        var lcd = new St7032Minimal(m);
        assertEquals("R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30" + TAIL, trace(m));
        assertEquals(16, lcd.columns());
        assertEquals(2, lcd.rows());
    }

    @Test
    void presets() throws Exception {
        var m = new CharLcdConnectionMock(8, false);
        new St7032Full(m, 2, 16, St7032Full.SUPPLY_5V, -1);
        assertEquals("R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30" + TAIL, trace(m));
        var one = " d200 I30 u30 I0C u30 I01 d2 I06 u30";
        var lcd = new St7032Full(m, 1, 8, St7032Full.SUPPLY_3V3, -1);
        assertEquals("R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30" + one, trace(m));
        assertEquals(8, lcd.columns());
        assertEquals(1, lcd.rows());
        new St7032Full(m, 1, 16, St7032Full.SUPPLY_5V, -1);
        assertEquals("R I31 u30 I14 u30 I79 u30 I50 u30 I6C u30" + one, trace(m));
        new St7032Full(m, 2, 16, St7032Full.SUPPLY_3V3, 0x2A);
        assertEquals("R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30" + TAIL, trace(m));
        for (int[] bad : new int[][]{{3, 16, 0}, {2, 20, 0}, {2, 16, 7}}) {
            assertThrows(IllegalArgumentException.class, () -> new St7032Full(m, bad[0], bad[1], bad[2], -1));
            assertTrue(m.events().isEmpty());
        }
        var failing = new CharLcdConnectionMock(8, false);
        failing.failWrites();
        assertThrows(IOException.class, () -> new St7032Minimal(failing));
    }

    @Test
    void textAndCursor() throws Exception {
        var m = new CharLcdConnectionMock(8, false);
        var lcd = new St7032Minimal(m);
        trace(m);
        lcd.clear();
        assertEquals("I01 d2", trace(m));
        lcd.home();
        assertEquals("I02 d2", trace(m));
        lcd.setCursor(3, 1);
        assertEquals("IC3 u30", trace(m));
        lcd.setCursor(0, 0);
        assertEquals("I80 u30", trace(m));
        lcd.setCursor(16, 0);
        lcd.setCursor(0, 2);
        lcd.setCursor(-1, 0);
        assertEquals("", trace(m));
        lcd.write("Hi");
        assertEquals("D48 u30 D69 u30", trace(m));
        lcd.write("aäz~");
        assertEquals("D61 u30 D3F u30 D7A u30 D3F u30", trace(m));
        lcd.writeChar(0x05);
        assertEquals("D05 u30", trace(m));
        lcd.printAt(2, 1, "x");
        assertEquals("IC2 u30 D78 u30", trace(m));
    }

    @Test
    void controlInstructions() throws Exception {
        var m = new CharLcdConnectionMock(8, false);
        var lcd = full(m);
        lcd.display(false);
        assertEquals("I08 u30", trace(m));
        lcd.display(true);
        assertEquals("I0C u30", trace(m));
        lcd.cursor(true, true);
        assertEquals("I0E u30 I0F u30", trace(m));
        lcd.cursor(false, false);
        assertEquals("I0D u30 I0C u30", trace(m));
        lcd.setEntryMode(false, true);
        assertEquals("I05 u30", trace(m));
        lcd.setEntryMode(true, false);
        assertEquals("I06 u30", trace(m));
        lcd.shiftCursor(true);
        lcd.shiftCursor(false);
        assertEquals("I14 u30 I10 u30", trace(m));
        lcd.shiftDisplay(true);
        lcd.shiftDisplay(false);
        assertEquals("I1C u30 I18 u30", trace(m));
        lcd.returnHome();
        assertEquals("I02 d2", trace(m));
        lcd.setDdramAddress(0x45);
        assertEquals("IC5 u30", trace(m));
        lcd.sendCommand(0x1F);
        lcd.sendCommand(0x02);
        lcd.sendData(0x41);
        assertEquals("I1F u30 I02 d2 D41 u30", trace(m));
    }

    @Test
    void extensionTable() throws Exception {
        var m = new CharLcdConnectionMock(8, false);
        var lcd = full(m);
        lcd.setContrast(0x2D);
        assertEquals("I39 u30 I56 u30 I7D u30 I38 u30", trace(m));
        lcd.setBooster(false);
        assertEquals("I39 u30 I52 u30 I38 u30", trace(m));
        lcd.setBooster(true);
        assertEquals("I39 u30 I56 u30 I38 u30", trace(m));
        lcd.setFollower(true, 3);
        assertEquals("I39 u30 I6B u30 I38 u30", trace(m));
        lcd.setFollower(false, 7);
        assertEquals("I39 u30 I67 u30 I38 u30", trace(m));
        lcd.setBias(true);
        assertEquals("I39 u30 I1C u30 I38 u30", trace(m));
        lcd.setOscFrequency(7);
        assertEquals("I39 u30 I1F u30 I38 u30", trace(m));
        lcd.setBias(false);
        assertEquals("I39 u30 I17 u30 I38 u30", trace(m));
        lcd.icon(true);
        assertEquals("I39 u30 I5E u30 I38 u30", trace(m));
        lcd.writeIcon(3, 0x15);
        assertEquals("I39 u30 I43 u30 D15 u30 I38 u30 I80 u30", trace(m));
    }

    @Test
    void customCharactersAndDoubleHeight() throws Exception {
        var m = new CharLcdConnectionMock(8, false);
        var lcd = full(m);
        lcd.setCursor(5, 1);
        trace(m);
        int[] glyph = {0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10};
        lcd.createChar(2, glyph);
        assertEquals("I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30", trace(m));
        lcd.createChar(9, glyph);
        assertTrue(trace(m).startsWith("I48 u30"));
        lcd.setDoubleHeight(true);
        assertEquals("I34 u30 I80 u30", trace(m));
        lcd.setCursor(0, 1);
        assertEquals("", trace(m));
        lcd.setContrast(0x28);
        assertTrue(trace(m).startsWith("I35 u30"));
        lcd.setDoubleHeight(false);
        assertEquals("I38 u30 I80 u30", trace(m));

        var m1 = new CharLcdConnectionMock(8, false);
        var one = new St7032Full(m1, 1, 8, St7032Full.SUPPLY_3V3, -1);
        trace(m1);
        one.setDoubleHeight(true);
        assertEquals("I34 u30 I80 u30", trace(m1));
        one.setDoubleHeight(false);
        assertEquals("I30 u30 I80 u30", trace(m1));
    }
}
