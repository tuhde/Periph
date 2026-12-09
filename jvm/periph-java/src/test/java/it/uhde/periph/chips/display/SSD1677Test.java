package it.uhde.periph.chips.display;

import static org.junit.jupiter.api.Assertions.*;

import it.uhde.periph.connection.MockDisplayConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SSD1677Test {

    private final MockDisplayConnection mock = new MockDisplayConnection();

    private interface Action {
        void run() throws IOException;
    }

    /** Commands from index {@code from} as "cc:bytes cc:bytes". */
    private static String trace(MockDisplayConnection m, int from) {
        List<String> out = new ArrayList<>();
        for (int i = from; i < m.commands().size(); i++) {
            StringBuilder sb = new StringBuilder(String.format("%02X:", m.commands().get(i)));
            for (byte b : m.commandData(i)) sb.append(String.format("%02X", b & 0xFF));
            out.add(sb.toString());
        }
        return String.join(" ", out);
    }

    private String since(Action action) throws IOException {
        int n = mock.commands().size();
        action.run();
        return trace(mock, n);
    }

    private SSD1677Full driver(int w, int h) throws IOException {
        return new SSD1677Full(mock, w, h, 60_000L);
    }

    @Test
    void initSequence() throws IOException {
        new SSD1677Minimal(mock);
        assertEquals("12: 01:DF0100 11:03 44:00001F03 45:0000DF01 3C:05 18:80 0C:AEC7C3C040 4E:0000 4F:0000",
            trace(mock, 0));
        assertEquals(List.of("delay:10", "reset", "waitBusy:true:60000"), mock.events().subList(0, 3));
        for (int i = 0; i < mock.commands().size(); i++) assertTrue(mock.commandHeld(i));
    }

    @Test
    void invalidSizesAndTimeout() {
        assertThrows(IllegalArgumentException.class, () -> driver(122, 480));
        assertThrows(IllegalArgumentException.class, () -> driver(968, 480));
        assertThrows(IllegalArgumentException.class, () -> driver(800, 681));
        mock.setReady(false);
        assertThrows(IOException.class, () -> driver(16, 2));
    }

    @Test
    void showAndRefresh() throws IOException {
        SSD1677Full d = driver(16, 2);
        d.setPixel(0, 0, SSD1677Full.BLACK);
        d.setPixel(9, 1, SSD1677Full.RED);
        d.setPixel(16, 0, SSD1677Full.BLACK);
        assertEquals(SSD1677Full.BLACK, d.getPixel(0, 0));
        assertEquals(SSD1677Full.RED, d.getPixel(9, 1));
        assertEquals("4E:0000 4F:0000 24:7FFFFFBF 4E:0000 4F:0000 26:00000040 22:F7 20:", since(d::show));
        d.setUpdateMode(SSD1677Full.MODE_BW);
        assertEquals("22:FF 20:", since(d::refresh));
    }

    @Test
    void regionAndFlip() throws IOException {
        SSD1677Full d = driver(32, 4);
        d.setPixel(8, 1, SSD1677Full.BLACK);
        assertEquals("44:08000F00 45:01000200 4E:0800 4F:0100 24:7FFF 4E:0800 4F:0100 26:0000 "
            + "44:00001F00 45:00000300 22:F7 20:", since(() -> d.showRegion(9, 1, 3, 2)));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(32, 0, 8, 1));

        SSD1677Full f = driver(16, 2);
        assertEquals("11:00 44:0F000000 45:01000000 4E:0F00 4F:0100", since(() -> f.setFlip(true, true)));
        f.setPixel(0, 0, SSD1677Full.BLACK);
        assertTrue(since(f::show).contains("24:FEFFFFFF"));
        assertEquals(SSD1677Full.BLACK, f.getPixel(0, 0));
    }

    @Test
    void sleepAndWake() throws IOException {
        SSD1677Full d = driver(16, 2);
        assertEquals("10:03", since(() -> d.sleep()));
        d.show();
        assertEquals(2, mock.events().stream().filter("reset"::equals).count());
        d.wake();
        assertEquals(3, mock.events().stream().filter("reset"::equals).count());
    }

    @Test
    void settingsEncodeRegisters() throws IOException {
        SSD1677Full d = driver(16, 2);
        assertEquals("01:010004", since(() -> d.setGateScan(true, false)));
        assertEquals("03:17", since(() -> d.setGateVoltage(20)));
        assertEquals("03:07", since(() -> d.setGateVoltage(12)));
        assertEquals("03:0F", since(() -> d.setGateVoltage(16)));
        assertEquals("04:41A832", since(() -> d.setSourceVoltage(15, 5, -15)));
        assertEquals("04:4B8E3A", since(() -> d.setSourceVoltage(17, 2.4, -17)));
        assertEquals("04:23CE1A", since(() -> d.setSourceVoltage(9, 8.8, -9)));
        assertEquals("04:41231A", since(() -> d.setSourceVoltage(15, 9, -9)));
        assertEquals("04:28231A", since(() -> d.setSourceVoltage(10, 8.95, -9)));
        assertEquals("04:4BA81A", since(() -> d.setSourceVoltage(20, 5, -5)));
        assertThrows(IllegalArgumentException.class, () -> d.setSourceVoltage(5, 6, -15));
        assertEquals("2C:08", since(() -> d.setVcom(-0.2)));
        assertEquals("2C:78", since(() -> d.setVcom(-3)));
        assertEquals("2C:A0", since(() -> d.setVcom(-4)));
        assertEquals("2C:A0", since(() -> d.setVcom(-9)));
        assertEquals("3C:C0", since(() -> d.setBorder(0xC0)));
        assertEquals("0C:0102030405", since(() -> d.setSoftStart(1, 2, 3, 4, 5)));
        assertEquals("18:48", since(() -> d.setTemperatureSensor(false)));
        assertEquals("1A:1900", since(() -> d.writeTemperature(25)));
        assertEquals("1A:E700", since(() -> d.writeTemperature(-25)));
        assertEquals("1A:0080", since(() -> d.writeTemperature(0.5)));
        assertEquals("7F:", since(() -> d.sendCommand(0x7F, new byte[0])));
    }

    @Test
    void userLutSelectsDisplayOnlyUpdates() throws IOException {
        SSD1677Full d = driver(16, 2);
        byte[] lut = new byte[110];
        System.arraycopy(new byte[] {0x17, 0x41, (byte) 0xA8, 0x32, 0x36}, 0, lut, 105, 5);
        assertThrows(IllegalArgumentException.class, () -> d.writeLut(new byte[100]));
        assertEquals("32:" + "00".repeat(105), since(() -> d.writeLut(java.util.Arrays.copyOf(lut, 105))));
        assertEquals("22:C7 20:", since(d::refresh));
        assertTrue(since(() -> d.writeLut(lut)).endsWith(" 03:17 04:41A832 2C:36"));
        d.setUpdateMode(SSD1677Full.MODE_BW);
        assertEquals("22:CF 20:", since(d::refresh));
        d.wake();
        assertEquals("22:FF 20:", since(d::refresh));
    }

    @Test
    void drawingAndBusyTimeout() throws IOException {
        SSD1677Full d = driver(16, 8);
        d.clear(SSD1677Full.RED);
        assertEquals(SSD1677Full.RED, d.getPixel(5, 5));
        d.clear(SSD1677Full.WHITE);
        d.drawLine(0, 0, 7, 7, SSD1677Full.BLACK);
        assertEquals(SSD1677Full.BLACK, d.getPixel(3, 3));
        assertEquals(SSD1677Full.WHITE, d.getPixel(3, 4));
        d.clear(SSD1677Full.WHITE);
        d.drawRect(1, 1, 4, 4, SSD1677Full.BLACK, false);
        assertEquals(SSD1677Full.WHITE, d.getPixel(2, 2));
        d.drawRect(1, 1, 4, 4, SSD1677Full.RED, true);
        assertEquals(SSD1677Full.RED, d.getPixel(2, 2));
        d.clear(SSD1677Full.WHITE);
        d.blit(8, 0, new byte[] {(byte) 0xA0}, 4, 1, SSD1677Full.BLACK);
        assertEquals(SSD1677Full.BLACK, d.getPixel(8, 0));
        assertEquals(SSD1677Full.WHITE, d.getPixel(9, 0));
        assertEquals(SSD1677Full.BLACK, d.getPixel(10, 0));
        mock.setReady(false);
        assertThrows(IOException.class, () -> d.waitBusy(5));
        assertThrows(IOException.class, d::show);
        mock.setReady(true);
        d.show();
    }
}
