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

class Ili9341Test {

    private interface Action {
        void run() throws IOException;
    }

    /** Events recorded while running {@code action}. */
    private static List<String> drawn(MockDisplayConnection m, Action action) throws IOException {
        m.events().clear();
        action.run();
        return new ArrayList<>(m.events());
    }

    private static List<String> rotations(MockDisplayConnection m, Ili9341Full d) throws IOException {
        return drawn(m, () -> {
            for (int r = 0; r < 4; r++) d.setRotation(r);
        });
    }

    @Test
    void initSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ili9341Minimal d = new Ili9341Minimal(m);
        assertEquals(List.of("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:55", "command:36:48", "command:20:", "command:cf:00c130", "command:ed:64031281", "command:e8:850078", "command:cb:392c003402", "command:f7:20", "command:ea:0000", "command:c0:23", "command:c1:10", "command:c5:3e28", "command:c7:86", "command:b1:0018", "command:b6:088227", "command:f2:00", "command:26:01", "command:e0:0f312b0c0e084ef1370710030e0900", "command:e1:000e1403110731c148080f0c31360f", "command:13:", "command:2a:000000ef", "command:2b:0000013f", "beginWrite:2c"), m.events().subList(0, 30));
        assertEquals(240 * 320 * 2, m.events().stream().filter(e -> e.startsWith("data:"))
                .mapToInt(e -> (e.length() - 5) / 2).sum());
        assertEquals(List.of("endWrite", "command:29:", "backlight:true"),
                m.events().subList(m.events().size() - 3, m.events().size()));
        assertEquals(240, d.width());
        assertEquals(320, d.height());
        assertThrows(IllegalArgumentException.class,
                () -> new Ili9341Minimal(new MockDisplayConnection(), 4, true, false, true));
    }

    @Test
    void madctlWithAndWithoutMirror() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        assertEquals(List.of("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
                rotations(m, new Ili9341Full(m)));
        MockDisplayConnection n = new MockDisplayConnection();
        assertEquals(List.of("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
                rotations(n, new Ili9341Full(n, 0, false, false, false)));
        MockDisplayConnection o = new MockDisplayConnection();
        assertEquals(List.of("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
                rotations(o, new Ili9341Full(o, 0, true, false, false)));
    }

    @Test
    void drawingAndGenericOperations() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        Ili9341Full d = new Ili9341Full(m);
        assertEquals(List.of("command:2a:00010003", "command:2b:00020003", "beginWrite:2c",
                "data:123412341234123412341234", "endWrite"), drawn(m, () -> d.fillRect(1, 2, 3, 2, 0x1234)));
        assertEquals(List.of("command:33:000a0118001e"), drawn(m, () -> d.setScrollArea(10, 30)));
        assertEquals(List.of("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"), drawn(m, () -> {
                    d.sleep();
                    d.wake();
                }));
        m.queueRead((byte) 0x00, (byte) 0x93, (byte) 0x41);
        assertArrayEquals(new int[] {0x00, 0x93, 0x41}, d.readId());
    }

    @Test
    void vendorSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ili9341Full d = new Ili9341Full(m);
        byte[] table = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14};
        assertEquals(List.of("command:51:c8", "command:53:24", "command:55:02", "command:b1:0018", "command:b1:031f", "command:b4:04", "command:b4:03", "command:c0:23", "command:c1:12", "command:c5:3e28", "command:c7:86", "command:c7:ff", "command:e0:000102030405060708090a0b0c0d0e", "command:e1:000102030405060708090a0b0c0d0e"), drawn(m, () -> {
                    d.setBrightness(200);
                    d.setContentAdaptive(2);
                    d.setFrameRate(24, 0);
                    d.setFrameRate(31, 3);
                    d.setInversionControl(true, false, false);
                    d.setInversionControl(false, true, true);
                    d.setPowerControl(35, 2);
                    d.setVcom(62, 40);
                    d.setVcomOffset(-58);
                    d.setVcomOffset(63);
                    d.setGammaTable(table, table);
                }));
        List<Action> invalid = List.of(() -> d.setBrightness(256), () -> d.setContentAdaptive(4),
                () -> d.setFrameRate(15, 0), () -> d.setFrameRate(32, 0), () -> d.setFrameRate(24, 4),
                () -> d.setPowerControl(2, 0), () -> d.setPowerControl(35, 4), () -> d.setVcom(128, 0),
                () -> d.setVcom(0, 101), () -> d.setVcomOffset(64), () -> d.setVcomOffset(-64),
                () -> d.setGammaTable(new byte[14], table));
        for (Action a : invalid) {
            assertThrows(IllegalArgumentException.class, a::run);
        }
    }
}
