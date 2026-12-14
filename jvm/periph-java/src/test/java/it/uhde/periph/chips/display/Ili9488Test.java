package it.uhde.periph.chips.display;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import it.uhde.periph.connection.MockDisplayConnection;
import it.uhde.periph.connection.WireMode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class Ili9488Test {

    private interface Action {
        void run() throws IOException;
    }

    /** Events recorded while running {@code action}. */
    private static List<String> drawn(MockDisplayConnection m, Action action) throws IOException {
        m.events().clear();
        action.run();
        return new ArrayList<>(m.events());
    }

    private static List<String> rotations(MockDisplayConnection m, Ili9488Full d) throws IOException {
        return drawn(m, () -> {
            for (int r = 0; r < 4; r++) d.setRotation(r);
        });
    }

    @Test
    void initSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ili9488Minimal d = new Ili9488Minimal(m);
        assertEquals(List.of("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:66", "command:36:48", "command:20:", "command:e0:00030908160a3f784c090a08161a0f", "command:e1:001619030f05324546040e0d35370f", "command:c0:1715", "command:c1:41", "command:c5:001280", "command:b0:00", "command:b1:a0", "command:b4:02", "command:b6:02023b", "command:b7:c6", "command:f7:a9512c82", "command:13:", "command:2a:0000013f", "command:2b:000001df", "beginWrite:2c"), m.events().subList(0, 25));
        assertEquals(320 * 480 * 3, m.events().stream().filter(e -> e.startsWith("data:"))
                .mapToInt(e -> (e.length() - 5) / 2).sum());
        assertEquals(List.of("endWrite", "command:29:", "backlight:true"),
                m.events().subList(m.events().size() - 3, m.events().size()));
        assertEquals(320, d.width());
        assertEquals(480, d.height());
        assertThrows(IllegalArgumentException.class,
                () -> new Ili9488Minimal(new MockDisplayConnection(), 4, true, false, true));
    }

    @Test
    void madctlWithAndWithoutMirror() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        assertEquals(List.of("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
                rotations(m, new Ili9488Full(m)));
        MockDisplayConnection n = new MockDisplayConnection();
        assertEquals(List.of("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
                rotations(n, new Ili9488Full(n, 0, false, false, false)));
        MockDisplayConnection o = new MockDisplayConnection();
        assertEquals(List.of("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
                rotations(o, new Ili9488Full(o, 0, true, false, false)));
    }

    @Test
    void drawingAndGenericOperations() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        Ili9488Full d = new Ili9488Full(m);
        assertEquals(List.of("command:2a:00010002", "command:2b:00020002", "beginWrite:2c", "data:fc0000fc0000", "endWrite"), drawn(m, () -> d.fillRect(1, 2, 2, 1, 0xF800)));
        assertEquals(List.of("command:33:000a01b8001e"), drawn(m, () -> d.setScrollArea(10, 30)));
        assertEquals(List.of("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"), drawn(m, () -> {
                    d.sleep();
                    d.wake();
                }));
        m.queueRead((byte) 0x01, (byte) 0x02, (byte) 0x03);
        assertArrayEquals(new int[] {0x01, 0x02, 0x03}, d.readId());
    }

    @Test
    void pixelsAreCutInSourceUnits() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ili9488Full d = new Ili9488Full(m);
        byte[] raw = {(byte) 0xF8, 0x00, 0x07, (byte) 0xE0, 0x00, 0x1F, 0x00, 0x1F, (byte) 0xF8, 0x00, 0x07, (byte) 0xE0};
        short[] words = {(short) 0xF800, 0x07E0, 0x001F, 0x001F, (short) 0xF800, 0x07E0};
        List<String> clipped = List.of("command:2a:00000001", "command:2b:00000001", "beginWrite:2c", "data:00fc000000fc", "data:fc000000fc00", "endWrite");
        assertEquals(clipped, drawn(m, () -> d.blit(-1, 0, 3, 2, raw)));
        assertEquals(clipped, drawn(m, () -> d.blit(-1, 0, 3, 2, words)));
        d.beginPixels(0, 0, 3, 1);
        List<String> row = List.of("data:fc000000fc000000fc");
        assertEquals(row, drawn(m, () -> d.writePixels(java.util.Arrays.copyOf(raw, 6))));
        assertEquals(row, drawn(m, () -> d.writePixels(java.util.Arrays.copyOf(words, 3))));
        d.endPixels();
    }

    @Test
    void vendorSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ili9488Full d = new Ili9488Full(m);
        byte[] table = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14};
        assertEquals(List.of("command:51:c8", "command:53:24", "command:55:02", "command:b1:a011", "command:b1:f31f", "command:b4:02", "command:c0:1f01", "command:c1:47", "command:c5:008080", "command:e0:000102030405060708090a0b0c0d0e", "command:e1:000102030405060708090a0b0c0d0e"), drawn(m, () -> {
            d.setBrightness(200);
            d.setContentAdaptive(2);
            d.setFrameRate();
            d.setFrameRate(15, 3, 31);
            d.setDotInversion(2);
            d.setPowerControl(31, 1, 7);
            d.setVcom(128);
            d.setGammaTable(table, table);
        }));
        List<Action> invalid = List.of(() -> d.setGammaCurve(1), () -> d.setBrightness(256), () -> d.setContentAdaptive(4), () -> d.setFrameRate(16, 0, 17), () -> d.setFrameRate(10, 4, 17), () -> d.setFrameRate(10, 0, 15), () -> d.setFrameRate(10, 0, 32), () -> d.setDotInversion(3), () -> d.setPowerControl(0, 1, 0), () -> d.setPowerControl(1, 32, 0), () -> d.setPowerControl(1, 1, 2), () -> d.setPowerControl(1, 1, 8), () -> d.setVcom(129),
                () -> d.setGammaTable(new byte[14], table));
        for (Action a : invalid) {
            assertThrows(IllegalArgumentException.class, a::run);
        }
    }
}
