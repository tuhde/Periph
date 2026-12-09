package it.uhde.periph.chips.display;

import static org.junit.jupiter.api.Assertions.*;

import it.uhde.periph.connection.MockDisplayConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SSD1675ATest {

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

    private SSD1675AFull driver(int w, int h) throws IOException {
        return new SSD1675AFull(mock, w, h, 30_000L);
    }

    private static final String OTP = "1A:1900 22:90 20: 22:C7 20:";

    @Test
    void initSequence() throws IOException {
        new SSD1675AMinimal(mock);
        assertEquals("12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 4E:00 4F:0000",
            trace(mock, 0));
        assertEquals(List.of("delay:10", "reset", "waitBusy:true:30000"), mock.events().subList(0, 3));
        for (int i = 0; i < mock.commands().size(); i++) assertTrue(mock.commandHeld(i));
    }

    @Test
    void partialByteWidthUsesCeilingStride() throws IOException {
        driver(122, 250);
        assertTrue(trace(mock, 0).contains("44:000F 45:0000F900"));
    }

    @Test
    void invalidSizesAndTimeout() {
        assertThrows(IllegalArgumentException.class, () -> driver(0, 296));
        assertThrows(IllegalArgumentException.class, () -> driver(161, 296));
        assertThrows(IllegalArgumentException.class, () -> driver(160, 15));
        assertThrows(IllegalArgumentException.class, () -> driver(160, 297));
        mock.setReady(false);
        assertThrows(IOException.class, () -> driver(16, 16));
    }

    @Test
    void showAndRefresh() throws IOException {
        SSD1675AFull d = driver(16, 16);
        d.setPixel(0, 0, SSD1675AFull.BLACK);
        d.setPixel(9, 1, SSD1675AFull.RED);
        d.setPixel(16, 0, SSD1675AFull.BLACK);
        assertEquals(SSD1675AFull.BLACK, d.getPixel(0, 0));
        assertEquals(SSD1675AFull.RED, d.getPixel(9, 1));
        assertEquals("4E:00 4F:0000 24:7FFFFFBF" + "FF".repeat(28) + " 4E:00 4F:0000 26:00000040"
            + "00".repeat(28) + " " + OTP, since(d::show));
        assertEquals(OTP, since(d::refresh));
    }

    @Test
    void regionAndFlip() throws IOException {
        SSD1675AFull d = driver(32, 16);
        d.setPixel(8, 1, SSD1675AFull.BLACK);
        assertEquals("44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 "
            + "44:0003 45:00000F00 " + OTP, since(() -> d.showRegion(9, 1, 3, 2)));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(32, 0, 8, 1));

        SSD1675AFull f = driver(16, 16);
        assertEquals("11:00 44:0100 45:0F000000 4E:01 4F:0F00", since(() -> f.setFlip(true, true)));
        f.setPixel(0, 0, SSD1675AFull.BLACK);
        assertTrue(since(f::show).contains("24:FE" + "FF".repeat(31)));
        assertEquals(SSD1675AFull.BLACK, f.getPixel(0, 0));
    }

    @Test
    void sleepAndWake() throws IOException {
        SSD1675AFull d = driver(16, 16);
        assertEquals("10:01", since(() -> d.sleep(true)));
        assertEquals("10:03", since(() -> d.sleep(false)));
        d.show();
        assertEquals(2, mock.events().stream().filter("reset"::equals).count());
        d.wake();
        assertEquals(3, mock.events().stream().filter("reset"::equals).count());
    }

    @Test
    void settingsEncodeRegisters() throws IOException {
        SSD1675AFull d = driver(16, 16);
        assertEquals("01:0F0005 0F:0000", since(() -> d.setGateScan(true, false, true)));
        assertEquals("01:0F0000 0F:0500", since(() -> d.setGateScan(false, false, false, 5)));
        assertEquals("03:19", since(() -> d.setGateVoltage(21)));
        assertEquals("03:03", since(() -> d.setGateVoltage(10)));
        assertEquals("03:19", since(() -> d.setGateVoltage(30)));
        assertEquals("04:41A832", since(() -> d.setSourceVoltage(15, 5, -15)));
        assertEquals("04:508E3E", since(() -> d.setSourceVoltage(18, 2.4, -18)));
        assertEquals("04:23CE1A", since(() -> d.setSourceVoltage(9, 8.8, -9)));
        assertEquals("04:23CE1A", since(() -> d.setSourceVoltage(8.95, 8.85, -9)));
        assertEquals("2C:08", since(() -> d.setVcom(-0.2)));
        assertEquals("2C:28", since(() -> d.setVcom(-1)));
        assertEquals("2C:78", since(() -> d.setVcom(-3)));
        assertEquals("3C:C0", since(() -> d.setBorder(0xC0)));
        assertEquals("0C:01020304", since(() -> d.setSoftStart(1, 2, 3, 4)));
        assertEquals("3A:30 3B:0A", since(() -> d.setFrameTiming(48, 10)));
        assertEquals("7F:", since(() -> d.sendCommand(0x7F, new byte[0])));
    }

    @Test
    void temperatureAndWaveformSelection() throws IOException {
        SSD1675AFull d = driver(16, 16);
        assertEquals("", since(() -> d.setTemperature(-25)));
        assertEquals("1A:E700 22:90 20: 22:C7 20:", since(d::refresh));
        d.setTemperature(0.5);
        assertEquals("1A:0080 22:90 20: 22:C7 20:", since(d::refresh));
        d.setTemperature(25);
        d.useExternalSensor(true);
        assertEquals("22:B0 20: 22:C7 20:", since(d::refresh));
        d.useExternalSensor(false);

        byte[] lut = new byte[76];
        System.arraycopy(new byte[] {0x17, 0x41, (byte) 0xAC, 0x32, 0x1B, 0x07}, 0, lut, 70, 6);
        assertThrows(IllegalArgumentException.class, () -> d.writeLut(new byte[100]));
        assertEquals("32:" + "00".repeat(70), since(() -> d.writeLut(java.util.Arrays.copyOf(lut, 70))));
        assertEquals("22:C7 20:", since(d::refresh));
        assertEquals("32:" + "00".repeat(70) + " 03:17 04:41AC32 3A:1B 3B:07", since(() -> d.writeLut(lut)));
        assertTrue(since(d::wake).contains("32:" + "00".repeat(70)));
        d.useOtpWaveform();
        assertEquals(OTP, since(d::refresh));
    }

    @Test
    void drawingAndBusyTimeout() throws IOException {
        SSD1675AFull d = driver(16, 16);
        d.clear(SSD1675AFull.RED);
        assertEquals(SSD1675AFull.RED, d.getPixel(5, 5));
        d.clear(SSD1675AFull.WHITE);
        d.drawLine(0, 0, 7, 7, SSD1675AFull.BLACK);
        assertEquals(SSD1675AFull.BLACK, d.getPixel(3, 3));
        assertEquals(SSD1675AFull.WHITE, d.getPixel(3, 4));
        d.clear(SSD1675AFull.WHITE);
        d.drawRect(1, 1, 4, 4, SSD1675AFull.BLACK, false);
        assertEquals(SSD1675AFull.WHITE, d.getPixel(2, 2));
        d.drawRect(1, 1, 4, 4, SSD1675AFull.RED, true);
        assertEquals(SSD1675AFull.RED, d.getPixel(2, 2));
        d.clear(SSD1675AFull.WHITE);
        d.blit(8, 0, new byte[] {(byte) 0xA0}, 4, 1, SSD1675AFull.BLACK);
        assertEquals(SSD1675AFull.BLACK, d.getPixel(8, 0));
        assertEquals(SSD1675AFull.WHITE, d.getPixel(9, 0));
        assertEquals(SSD1675AFull.BLACK, d.getPixel(10, 0));
        mock.setReady(false);
        assertThrows(IOException.class, () -> d.waitBusy(5));
        assertThrows(IOException.class, d::show);
        mock.setReady(true);
        d.show();
    }
}
