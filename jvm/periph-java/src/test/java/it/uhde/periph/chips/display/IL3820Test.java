package it.uhde.periph.chips.display;

import static org.junit.jupiter.api.Assertions.*;

import it.uhde.periph.connection.MockDisplayConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class IL3820Test {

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

    private IL3820Full driver(int w, int h) throws IOException {
        return new IL3820Full(mock, w, h, 30_000L);
    }

    private static final String OTP = "1A:1900 22:FF 20:";

    private static String sync(String frame) {
        return "4E:00 4F:0000 24:" + frame;
    }

    @Test
    void initSequence() throws IOException {
        new IL3820Minimal(mock);
        assertEquals("01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 4E:00 4F:0000",
            trace(mock, 0));
        assertEquals(List.of("delay:10", "reset", "waitBusy:true:30000"), mock.events().subList(0, 3));
        for (int i = 0; i < mock.commands().size(); i++) assertTrue(mock.commandHeld(i));
    }

    @Test
    void partialByteWidthUsesCeilingStride() throws IOException {
        driver(128, 296);
        assertTrue(trace(mock, 0).contains("44:000F 45:00002701"));
    }

    @Test
    void invalidSizesAndTimeout() {
        assertThrows(IllegalArgumentException.class, () -> driver(0, 320));
        assertThrows(IllegalArgumentException.class, () -> driver(241, 320));
        assertThrows(IllegalArgumentException.class, () -> driver(240, 15));
        assertThrows(IllegalArgumentException.class, () -> driver(240, 321));
        mock.setReady(false);
        assertThrows(IOException.class, () -> driver(16, 16));
    }

    @Test
    void showAndRefresh() throws IOException {
        IL3820Full d = driver(16, 16);
        d.setPixel(0, 0, IL3820Full.BLACK);
        d.setPixel(9, 1, IL3820Full.BLACK);
        d.setPixel(16, 0, IL3820Full.BLACK);
        assertEquals(IL3820Full.BLACK, d.getPixel(0, 0));
        assertEquals(IL3820Full.BLACK, d.getPixel(9, 1));
        String frame = "7FFFFFBF" + "FF".repeat(28);
        assertEquals(sync(frame) + " " + OTP + " " + sync(frame), since(d::show));
        assertEquals(OTP + " " + sync(frame), since(d::refresh));
    }

    @Test
    void regionAndFlip() throws IOException {
        IL3820Full d = driver(32, 16);
        d.setPixel(8, 1, IL3820Full.BLACK);
        String frame = "FF".repeat(5) + "7F" + "FF".repeat(58);
        assertEquals("44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 " + OTP + " " + sync(frame),
            since(() -> d.showRegion(9, 1, 3, 2)));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(32, 0, 8, 1));

        IL3820Full f = driver(16, 16);
        assertEquals("11:00 44:0100 45:0F000000 4E:01 4F:0F00", since(() -> f.setFlip(true, true)));
        f.setPixel(0, 0, IL3820Full.BLACK);
        assertTrue(since(f::show).contains("24:FE" + "FF".repeat(31)));
        assertEquals(IL3820Full.BLACK, f.getPixel(0, 0));
    }

    @Test
    void sleepAndWake() throws IOException {
        IL3820Full d = driver(16, 16);
        assertEquals("10:01", since(d::sleep));
        d.show();
        assertEquals(2, mock.events().stream().filter("reset"::equals).count());
        d.sleep();
        d.wake();
        assertEquals(3, mock.events().stream().filter("reset"::equals).count());
    }

    @Test
    void settingsEncodeRegisters() throws IOException {
        IL3820Full d = driver(16, 16);
        assertEquals("01:0F0005 0F:0000", since(() -> d.setGateScan(true, false, true)));
        assertEquals("01:0F0000 0F:0500", since(() -> d.setGateScan(false, false, false, 5)));
        assertEquals("03:EA", since(() -> d.setGateVoltage(22, -20)));
        assertEquals("03:00", since(() -> d.setGateVoltage(15, -15)));
        assertEquals("03:C6", since(() -> d.setGateVoltage(21, -18)));
        assertEquals("03:EA", since(() -> d.setGateVoltage(30, -30)));
        assertEquals("04:0A", since(() -> d.setSourceVoltage(15)));
        assertEquals("04:00", since(() -> d.setSourceVoltage(10)));
        assertEquals("04:0E", since(() -> d.setSourceVoltage(17)));
        assertEquals("04:0E", since(() -> d.setSourceVoltage(20)));
        assertEquals("2C:55", since(() -> d.setVcom(0x55)));
        assertEquals("3C:C0", since(() -> d.setBorder(0xC0)));
        assertEquals("0C:CFCE8D", since(() -> d.setSoftStart(0xCF, 0xCE, 0x8D)));
        assertEquals("0B:05", since(() -> d.setNonOverlap(10)));
        assertEquals("0B:02", since(() -> d.setNonOverlap(4)));
        assertEquals("0B:0E", since(() -> d.setNonOverlap(40)));
        assertEquals("3A:16 3B:08", since(() -> d.setFrameTiming(22, 8)));
        assertEquals("21:92", since(() -> d.setInitialUpdate(2, true, 1)));
        assertEquals("21:01", since(() -> d.setInitialUpdate(1, false, 0)));
        assertEquals("FF:", since(() -> d.sendCommand(0xFF, new byte[0])));
    }

    @Test
    void temperatureAndWaveformSelection() throws IOException {
        IL3820Full d = driver(16, 16);
        String white = sync("FF".repeat(32));
        assertEquals("", since(() -> d.setTemperature(-25)));
        assertEquals("1A:E700 22:FF 20: " + white, since(d::refresh));
        d.setTemperature(0.5);
        assertEquals("1A:0080 22:FF 20: " + white, since(d::refresh));
        d.setTemperature(25);
        d.useExternalSensor(true);
        assertEquals("1D: 22:FF 20: " + white, since(d::refresh));
        d.useExternalSensor(false);
        d.setInitialDisplay(false);
        assertEquals("1A:1900 22:F7 20: " + white, since(d::refresh));
        d.setInitialDisplay(true);

        assertThrows(IllegalArgumentException.class, () -> d.writeLut(new byte[70]));
        assertEquals("32:" + "00".repeat(30), since(() -> d.writeLut(new byte[30])));
        assertEquals("22:C0 20: 22:0C 20: 22:03 20: " + white, since(d::refresh));
        d.setInitialDisplay(false);
        assertTrue(since(d::refresh).contains("22:04"));
        d.setInitialDisplay(true);
        d.setInitialUpdate(1, false, 0);
        String wake = since(d::wake);
        assertTrue(wake.contains("32:" + "00".repeat(30)) && wake.contains("21:01"));
        d.useOtpWaveform();
        assertEquals(OTP + " " + white, since(d::refresh));
    }

    @Test
    void drawingAndBusyTimeout() throws IOException {
        IL3820Full d = driver(16, 16);
        d.clear(IL3820Full.BLACK);
        assertEquals(IL3820Full.BLACK, d.getPixel(5, 5));
        d.clear(IL3820Full.WHITE);
        d.drawLine(0, 0, 7, 7, IL3820Full.BLACK);
        assertEquals(IL3820Full.BLACK, d.getPixel(3, 3));
        assertEquals(IL3820Full.WHITE, d.getPixel(3, 4));
        d.clear(IL3820Full.WHITE);
        d.drawRect(1, 1, 4, 4, IL3820Full.BLACK, false);
        assertEquals(IL3820Full.WHITE, d.getPixel(2, 2));
        d.drawRect(1, 1, 4, 4, IL3820Full.BLACK, true);
        assertEquals(IL3820Full.BLACK, d.getPixel(2, 2));
        d.clear(IL3820Full.WHITE);
        d.blit(8, 0, new byte[] {(byte) 0xA0}, 4, 1, IL3820Full.BLACK);
        assertEquals(IL3820Full.BLACK, d.getPixel(8, 0));
        assertEquals(IL3820Full.WHITE, d.getPixel(9, 0));
        assertEquals(IL3820Full.BLACK, d.getPixel(10, 0));
        mock.setReady(false);
        assertThrows(IOException.class, () -> d.waitBusy(5));
        assertThrows(IOException.class, d::show);
        mock.setReady(true);
        d.show();
    }
}
