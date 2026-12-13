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

class St7735Test {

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
        St7735Minimal d = new St7735Minimal(m);
        assertEquals(List.of("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:55", "command:36:08", "command:20:", "command:b1:012c2d", "command:b2:012c2d", "command:b3:012c2d012c2d", "command:b4:07", "command:c0:a20284", "command:c1:c5", "command:c2:0a00", "command:c3:8a2a", "command:c4:8aee", "command:c5:0e", "command:e0:021c07123732292d29252b3900010310", "command:e1:031d07062e2c292d2e2e373f00000210", "command:13:", "command:2a:00020081", "command:2b:000100a0", "beginWrite:2c"),
                m.events().subList(0, 26));
        assertEquals(128 * 160 * 2, dataBytes(m.events()));
        assertEquals(List.of("endWrite", "command:29:", "backlight:true"),
                m.events().subList(m.events().size() - 3, m.events().size()));
        assertEquals(128, d.width());
        assertEquals(160, d.height());
    }

    private static int[] offsets(St7735Full d, MockDisplayConnection m, int rotation) throws IOException {
        d.setRotation(rotation);
        List<String> ev = drawn(m, () -> d.drawPixel(0, 0, 0));
        int col = Integer.parseInt(ev.get(0).substring(11, 15), 16);
        int row = Integer.parseInt(ev.get(1).substring(11, 15), 16);
        return new int[] {d.width(), d.height(), col, row};
    }

    @Test
    void geometry() throws IOException {
        St7735Minimal.Panel[] panels = {St7735Minimal.Panel.GREEN_128X160, St7735Minimal.Panel.GREEN_128X128,
                St7735Minimal.Panel.MINI_80X160_IPS};
        int[][][] want = {
            {{128, 160, 2, 1}, {160, 128, 1, 2}, {128, 160, 2, 1}, {160, 128, 1, 2}},
            {{128, 128, 2, 1}, {128, 128, 1, 2}, {128, 128, 2, 3}, {128, 128, 3, 2}},
            {{80, 160, 26, 1}, {160, 80, 1, 26}, {80, 160, 26, 1}, {160, 80, 1, 26}},
        };
        for (int p = 0; p < panels.length; p++) {
            MockDisplayConnection m = new MockDisplayConnection();
            St7735Full d = new St7735Full(m, panels[p]);
            for (int r = 0; r < 4; r++) {
                assertArrayEquals(want[p][r], offsets(d, m, r));
            }
        }
        MockDisplayConnection m = new MockDisplayConnection();
        St7735Minimal.Panel green = St7735Minimal.Panel.GREEN_128X160;
        assertArrayEquals(new int[] {100, 100, 16, 31},
                offsets(new St7735Full(m, green, 0, 100, 100, -1, -1, null, null), m, 0));
        assertArrayEquals(new int[] {128, 160, 4, 2},
                offsets(new St7735Full(m, green, 0, 0, 0, 0, 0, null, null), m, 2));
        List<String> ips = drawn(m, () -> new St7735Minimal(m, St7735Minimal.Panel.MINI_80X160_IPS));
        assertEquals(List.of("command:36:08", "command:21:"), ips.subList(8, 10));
        List<String> black = drawn(m, () -> new St7735Minimal(m, St7735Minimal.Panel.BLACK_128X160));
        assertEquals(List.of("command:36:00", "command:20:"), black.subList(8, 10));
        List<String> override = drawn(m, () -> new St7735Minimal(m, green, 0, 0, 0, -1, -1, true, false));
        assertEquals(List.of("command:36:00", "command:21:"), override.subList(8, 10));
        assertThrows(IllegalArgumentException.class, () -> new St7735Minimal(m, green, 0, 133, 160, -1, -1, null, null));
        assertThrows(IllegalArgumentException.class, () -> new St7735Minimal(m, green, 0, 128, 163, -1, -1, null, null));
        assertThrows(IllegalArgumentException.class, () -> new St7735Minimal(m, green, 0, -1, 10, -1, -1, null, null));
        assertThrows(IllegalArgumentException.class, () -> new St7735Minimal(m, green, 0, 0, 0, 5, -1, null, null));
        assertThrows(IllegalArgumentException.class, () -> new St7735Minimal(m, green, 4));
    }

    @Test
    void drawing() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7735Full d = new St7735Full(m, St7735Minimal.Panel.MINI_80X160_IPS);
        assertEquals(List.of("command:2a:001b001d", "command:2b:00030004", "beginWrite:2c",
                "data:123412341234123412341234", "endWrite"), drawn(m, () -> d.fillRect(1, 2, 3, 2, 0x1234)));
        assertEquals(List.of(), drawn(m, () -> {
            d.fillRect(80, 0, 5, 5, 0);
            d.fillRect(0, 0, 0, 5, 0);
            d.drawPixel(-1, 0, 1);
        }));
        byte[] bitmap = new byte[24];
        for (int i = 0; i < 24; i++) bitmap[i] = (byte) i;
        assertEquals("data:000102030405060708090a0b0c0d0e0f1011121314151617",
                drawn(m, () -> d.blit(10, 20, 4, 3, bitmap)).get(3));
        assertEquals(List.of("command:2a:00680069", "command:2b:00010002", "beginWrite:2c", "data:08090a0b",
                "data:10111213", "endWrite"), drawn(m, () -> d.blit(78, -1, 4, 3, bitmap)));
        assertEquals("data:0102030405060708",
                drawn(m, () -> d.blit(0, 0, 2, 2, new short[] {0x0102, 0x0304, 0x0506, 0x0708})).get(3));
        assertThrows(IllegalArgumentException.class, () -> d.blit(0, 0, 4, 3, new byte[22]));

        assertEquals(5, drawn(m, () -> d.drawLine(9, 5, 0, 5, 1)).size());
        List<String> diagonal = drawn(m, () -> d.drawLine(0, 0, 3, 3, 1));
        assertEquals(20, diagonal.size());
        assertEquals(8, dataBytes(diagonal));
        assertEquals(20, dataBytes(drawn(m, () -> d.drawRect(0, 0, 4, 3, 1, false))));
        assertEquals(24, dataBytes(drawn(m, () -> d.drawRect(0, 0, 4, 3, 1, true))));
        assertEquals(List.of("command:2a:001b001c", "command:2b:00020003", "beginWrite:2c", "data:00010002",
                "data:00030004", "endWrite"), drawn(m, () -> {
                    d.beginPixels(1, 1, 2, 2);
                    d.writePixels(new byte[] {0, 1, 0, 2});
                    d.writePixels(new short[] {3, 4});
                    d.endPixels();
                }));
        assertThrows(IllegalArgumentException.class, () -> d.beginPixels(0, 0, 81, 1));
        assertThrows(IllegalArgumentException.class, () -> d.beginPixels(-1, 0, 2, 2));
    }

    @Test
    void fullOperations() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        St7735Full d = new St7735Full(m);
        assertEquals(List.of("command:33:000b0078001f", "command:37:0010", "command:37:0082", "command:13:",
                "command:37:0000", "command:30:00010064", "command:12:", "command:13:"), drawn(m, () -> {
                    d.setScrollArea(10, 30);
                    d.scroll(5);
                    d.scroll(-1);
                    d.scrollOff();
                    d.setPartialArea(0, 99);
                    d.partialOff();
                }));
        assertThrows(IllegalArgumentException.class, () -> d.setScrollArea(100, 60));
        assertThrows(IllegalArgumentException.class, () -> d.setPartialArea(0, 160));
        assertEquals(List.of("command:36:00", "command:36:a0", "command:21:", "command:39:", "command:35:01",
                "command:34:", "command:26:08", "command:ab:0102"), drawn(m, () -> {
                    d.setColorOrder(false);
                    d.setRotation(3);
                    d.setInversion(true);
                    d.setIdle(true);
                    d.setTearing(true, true);
                    d.setTearing(false, false);
                    d.setGammaCurve(4);
                    d.sendCommand(0xAB, (byte) 1, (byte) 2);
                }));
        assertThrows(IllegalArgumentException.class, () -> d.scroll(1));
        assertThrows(IllegalArgumentException.class, () -> d.setRotation(4));
        assertThrows(IllegalArgumentException.class, () -> d.setGammaCurve(5));
        assertEquals(List.of("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"), drawn(m, () -> {
                    d.sleep();
                    d.wake();
                }));
        m.queueRead((byte) 0x7C, (byte) 0x89, (byte) 0xF0);
        assertArrayEquals(new int[] {0x7C, 0x89, 0xF0}, d.readId());
        St7735Full simplex = new St7735Full(new MockDisplayConnection());
        assertThrows(UnsupportedOperationException.class, simplex::readId);
    }

    @Test
    void vendorSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7735Full d = new St7735Full(m);
        byte[] table = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
        assertEquals(List.of("command:b1:012c2d", "command:b4:07", "command:b4:02", "command:c0:a20284", "command:c1:c5", "command:c5:0e", "command:e0:000102030405060708090a0b0c0d0e0f", "command:e1:000102030405060708090a0b0c0d0e0f"), drawn(m, () -> {
                    d.setFrameRate(1, 44, 45);
                    d.setInversionControl(true, true, true);
                    d.setInversionControl(false, true, false);
                    d.setPowerControl(5, 2, 2);
                    d.setGateVoltage(3, 1, 1);
                    d.setVcom(14);
                    d.setGammaTable(table, table);
                }));
        List<Action> invalid = List.of(() -> d.setFrameRate(16, 1, 1), () -> d.setFrameRate(1, 0, 1),
                () -> d.setFrameRate(1, 1, 64), () -> d.setPowerControl(8, 0, 0), () -> d.setPowerControl(0, 32, 0),
                () -> d.setGateVoltage(0, 0, 3), () -> d.setGateVoltage(0, 4, 0), () -> d.setVcom(64),
                () -> d.setGammaTable(new byte[14], table));
        for (Action a : invalid) {
            assertThrows(IllegalArgumentException.class, a::run);
        }
    }
}
