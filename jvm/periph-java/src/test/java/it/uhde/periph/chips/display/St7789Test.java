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

class St7789Test {

    private interface Action {
        void run() throws IOException;
    }

    /** Events recorded while running {@code action}. */
    private static List<String> drawn(MockDisplayConnection m, Action action) throws IOException {
        m.events().clear();
        action.run();
        return new ArrayList<>(m.events());
    }

    private static int dataBytes(List<String> events) {
        return events.stream().filter(e -> e.startsWith("data:")).mapToInt(e -> (e.length() - 5) / 2).sum();
    }

    @Test
    void initSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7789Minimal d = new St7789Minimal(m);
        assertEquals(List.of("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:",
                "delay:120", "command:3a:55", "command:36:00", "command:21:", "command:13:",
                "command:2a:000000ef", "command:2b:0000013f", "beginWrite:2c"), m.events().subList(0, 14));
        assertEquals(240 * 320 * 2, dataBytes(m.events()));
        assertEquals(List.of("endWrite", "command:29:", "backlight:true"),
                m.events().subList(m.events().size() - 3, m.events().size()));
        assertEquals(240, d.width());
        assertEquals(320, d.height());
    }

    @Test
    void geometry() throws IOException {
        int[][][] cases = {
            {{135, 240}, {135, 240, 52, 40}, {240, 135, 40, 53}, {135, 240, 53, 40}, {240, 135, 40, 52}},
            {{240, 240}, {240, 240, 0, 0}, {240, 240, 0, 0}, {240, 240, 0, 80}, {240, 240, 80, 0}},
            {{240, 280}, {240, 280, 0, 20}, {280, 240, 20, 0}, {240, 280, 0, 20}, {280, 240, 20, 0}},
        };
        for (int[][] c : cases) {
            MockDisplayConnection m = new MockDisplayConnection();
            St7789Full d = new St7789Full(m, c[0][0], c[0][1]);
            for (int r = 0; r < 4; r++) {
                d.setRotation(r);
                List<String> ev = drawn(m, () -> d.drawPixel(0, 0, 0));
                int col = Integer.parseInt(ev.get(0).substring(11, 15), 16);
                int row = Integer.parseInt(ev.get(1).substring(11, 15), 16);
                assertArrayEquals(c[r + 1], new int[] {d.width(), d.height(), col, row});
            }
        }
        MockDisplayConnection m = new MockDisplayConnection();
        assertThrows(IllegalArgumentException.class, () -> new St7789Minimal(m, 241, 320));
        assertThrows(IllegalArgumentException.class, () -> new St7789Minimal(m, 240, 321));
        assertThrows(IllegalArgumentException.class, () -> new St7789Minimal(m, 0, 10));
        assertThrows(IllegalArgumentException.class, () -> new St7789Minimal(m, 240, 320, 1, -1, 0, true, false));
        assertThrows(IllegalArgumentException.class, () -> new St7789Minimal(m, 240, 320, -1, -1, 4, true, false));
    }

    @Test
    void drawing() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7789Full d = new St7789Full(m, 135, 240);
        assertEquals(List.of("command:2a:00350037", "command:2b:002a002b", "beginWrite:2c",
                "data:123412341234123412341234", "endWrite"), drawn(m, () -> d.fillRect(1, 2, 3, 2, 0x1234)));
        assertEquals(List.of(), drawn(m, () -> {
            d.fillRect(135, 0, 5, 5, 0);
            d.fillRect(0, 0, 0, 5, 0);
            d.drawPixel(-1, 0, 1);
        }));
        byte[] bitmap = new byte[24];
        for (int i = 0; i < 24; i++) bitmap[i] = (byte) i;
        assertEquals("data:000102030405060708090a0b0c0d0e0f1011121314151617",
                drawn(m, () -> d.blit(10, 20, 4, 3, bitmap)).get(3));
        assertEquals(List.of("command:2a:00b900ba", "command:2b:00280029", "beginWrite:2c", "data:08090a0b",
                "data:10111213", "endWrite"), drawn(m, () -> d.blit(133, -1, 4, 3, bitmap)));
        assertEquals("data:0102030405060708",
                drawn(m, () -> d.blit(0, 0, 2, 2, new short[] {0x0102, 0x0304, 0x0506, 0x0708})).get(3));
        assertThrows(IllegalArgumentException.class, () -> d.blit(0, 0, 4, 3, new byte[22]));

        assertEquals(5, drawn(m, () -> d.drawLine(9, 5, 0, 5, 1)).size());
        List<String> diagonal = drawn(m, () -> d.drawLine(0, 0, 3, 3, 1));
        assertEquals(20, diagonal.size());
        assertEquals(8, dataBytes(diagonal));
        assertEquals(20, dataBytes(drawn(m, () -> d.drawRect(0, 0, 4, 3, 1, false))));
        assertEquals(24, dataBytes(drawn(m, () -> d.drawRect(0, 0, 4, 3, 1, true))));
        assertEquals(List.of("command:2a:00350036", "command:2b:0029002a", "beginWrite:2c", "data:00010002",
                "data:00030004", "endWrite"), drawn(m, () -> {
                    d.beginPixels(1, 1, 2, 2);
                    d.writePixels(new byte[] {0, 1, 0, 2});
                    d.writePixels(new short[] {3, 4});
                    d.endPixels();
                }));
        assertThrows(IllegalArgumentException.class, () -> d.beginPixels(0, 0, 136, 1));
        assertThrows(IllegalArgumentException.class, () -> d.beginPixels(-1, 0, 2, 2));
    }

    @Test
    void fullOperations() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        St7789Full d = new St7789Full(m, 240, 280);
        assertEquals(List.of("command:33:001e00f00032", "command:37:0023", "command:37:010d", "command:13:",
                "command:37:0000", "command:30:00140077", "command:12:", "command:13:"), drawn(m, () -> {
                    d.setScrollArea(10, 30);
                    d.scroll(5);
                    d.scroll(-1);
                    d.scrollOff();
                    d.setPartialArea(0, 99);
                    d.partialOff();
                }));
        assertThrows(IllegalArgumentException.class, () -> d.setScrollArea(200, 80));
        assertThrows(IllegalArgumentException.class, () -> d.setPartialArea(0, 280));
        assertEquals(List.of("command:36:08", "command:36:a8", "command:20:", "command:39:", "command:35:01",
                "command:34:", "command:26:08", "command:ab:0102"), drawn(m, () -> {
                    d.setColorOrder(true);
                    d.setRotation(3);
                    d.setInversion(false);
                    d.setIdle(true);
                    d.setTearing(true, true);
                    d.setTearing(false, false);
                    d.setGammaCurve(4);
                    d.sendCommand(0xAB, (byte) 1, (byte) 2);
                }));
        assertThrows(IllegalArgumentException.class, () -> d.scroll(1));
        assertThrows(IllegalArgumentException.class, () -> d.setRotation(4));
        assertThrows(IllegalArgumentException.class, () -> d.setGammaCurve(5));
        assertEquals(List.of("backlight:false", "command:28:", "command:10:", "delay:5", "command:11:", "delay:120",
                "command:29:", "backlight:true"), drawn(m, () -> {
                    d.sleep();
                    d.wake();
                }));
        m.queueRead((byte) 0x85, (byte) 0x85, (byte) 0x52);
        assertArrayEquals(new int[] {0x85, 0x85, 0x52}, d.readId());
        St7789Full simplex = new St7789Full(new MockDisplayConnection());
        assertThrows(UnsupportedOperationException.class, simplex::readId);
    }

    @Test
    void vendorSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7789Full d = new St7789Full(m);
        byte[] table = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
        assertEquals(List.of("command:51:c8", "command:53:24", "command:55:b3", "command:55:02", "command:c6:ff",
                "command:b2:0c0d003333", "command:b7:35", "command:bb:20", "command:c2:01ff", "command:c3:0b",
                "command:c2:01ff", "command:c4:20", "command:d0:a4a1", "command:e0:000102030405060708090a0b0c0d",
                "command:e1:000102030405060708090a0b0c0d"), drawn(m, () -> {
                    d.setBrightness(200);
                    d.setContentAdaptive(3, 3);
                    d.setContentAdaptive(2, -1);
                    d.setFrameRate(31, true);
                    d.setPorch(12, 13);
                    d.setGateVoltage(3, 5);
                    d.setVcom(32);
                    d.setVrh(11);
                    d.setVdv(32);
                    d.setPowerControl(2, 2, 1);
                    d.setGammaTable(table, table);
                }));
        List<Action> invalid = List.of(() -> d.setBrightness(256), () -> d.setContentAdaptive(4, -1),
                () -> d.setContentAdaptive(1, 2), () -> d.setFrameRate(32, false), () -> d.setPorch(0, 1),
                () -> d.setGateVoltage(8, 0), () -> d.setVcom(64), () -> d.setVrh(40), () -> d.setVdv(64),
                () -> d.setPowerControl(3, 0, 0), () -> d.setGammaTable(new byte[13], table));
        for (Action a : invalid) {
            assertThrows(IllegalArgumentException.class, a::run);
        }
    }
}
