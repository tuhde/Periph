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

class Gc9a01Test {

    private interface Action {
        void run() throws IOException;
    }

    /** Events recorded while running {@code action}. */
    private static List<String> drawn(MockDisplayConnection m, Action action) throws IOException {
        m.events().clear();
        action.run();
        return new ArrayList<>(m.events());
    }

    private static List<String> rotations(MockDisplayConnection m, Gc9a01Full d) throws IOException {
        return drawn(m, () -> {
            for (int r = 0; r < 4; r++) d.setRotation(r);
        });
    }

    @Test
    void initSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Gc9a01Minimal d = new Gc9a01Minimal(m);
        assertEquals(List.of("backlight:false", "reset", "delay:120", "command:01:", "delay:150", "command:11:", "delay:120", "command:3a:55", "command:36:48", "command:21:", "command:ef:", "command:eb:14", "command:fe:", "command:ef:", "command:eb:14", "command:84:40", "command:85:ff", "command:86:ff", "command:87:ff", "command:88:0a", "command:89:21", "command:8a:00", "command:8b:80", "command:8c:01", "command:8d:01", "command:8e:ff", "command:8f:ff", "command:b6:0000", "command:90:08080808", "command:bd:06", "command:bc:00", "command:ff:600104", "command:c3:13", "command:c4:13", "command:c9:22", "command:be:11", "command:e1:100e", "command:df:210c02", "command:f0:45090808262a", "command:f1:43707236376f", "command:f2:45090808262a", "command:f3:43707236376f", "command:ed:1b0b", "command:ae:77", "command:cd:63", "command:e8:34", "command:62:180d71ed7070180f71ef7070", "command:63:181171f17070181371f37070", "command:64:2829f101f10007", "command:66:3c00cd67454510000000", "command:67:003c0000000154103298", "command:74:10858000004e00", "command:98:3e07", "command:13:", "command:2a:000000ef", "command:2b:000000ef", "beginWrite:2c"), m.events().subList(0, 57));
        assertEquals(240 * 240 * 2, m.events().stream().filter(e -> e.startsWith("data:"))
                .mapToInt(e -> (e.length() - 5) / 2).sum());
        assertEquals(List.of("endWrite", "command:29:", "backlight:true"),
                m.events().subList(m.events().size() - 3, m.events().size()));
        assertEquals(240, d.width());
        assertEquals(240, d.height());
        assertThrows(IllegalArgumentException.class,
                () -> new Gc9a01Minimal(new MockDisplayConnection(), 4, true, false, true));
    }

    @Test
    void madctlWithAndWithoutMirror() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        assertEquals(List.of("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
                rotations(m, new Gc9a01Full(m)));
        MockDisplayConnection n = new MockDisplayConnection();
        assertEquals(List.of("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
                rotations(n, new Gc9a01Full(n, 0, false, false, false)));
        MockDisplayConnection o = new MockDisplayConnection();
        assertEquals(List.of("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
                rotations(o, new Gc9a01Full(o, 0, true, false, false)));
    }

    @Test
    void drawingAndGenericOperations() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        Gc9a01Full d = new Gc9a01Full(m);
        assertEquals(List.of("command:2a:00010003", "command:2b:00020003", "beginWrite:2c",
                "data:123412341234123412341234", "endWrite"), drawn(m, () -> d.fillRect(1, 2, 3, 2, 0x1234)));
        assertEquals(List.of("command:33:000a00c8001e"), drawn(m, () -> d.setScrollArea(10, 30)));
        assertEquals(List.of("backlight:false", "command:28:", "command:10:", "delay:120", "command:11:", "delay:120",
                "command:29:", "backlight:true"), drawn(m, () -> {
                    d.sleep();
                    d.wake();
                }));
        m.queueRead((byte) 0x00, (byte) 0x9A, (byte) 0x01);
        assertArrayEquals(new int[] {0x00, 0x9A, 0x01}, d.readId());
    }

    @Test
    void vendorSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Gc9a01Full d = new Gc9a01Full(m);
        byte[] positive = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
        byte[] negative = {20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31};
        assertEquals(List.of("command:51:c8", "command:53:24", "command:e8:04", "command:e8:14", "command:e8:24", "command:e8:34", "command:e8:44", "command:c3:13", "command:c4:12", "command:c9:22", "command:f2:000102030405", "command:f3:060708090a0b", "command:f0:141516171819", "command:f1:1a1b1c1d1e1f"), drawn(m, () -> {
            d.setBrightness(200);
            for (int dots : new int[] {0, 1, 2, 4, 8}) d.setDotInversion(dots);
            d.setPowerControl(19, 18, 34);
            d.setGammaTable(positive, negative);
        }));
        List<Action> invalid = List.of(() -> d.setGammaCurve(1), () -> d.setBrightness(256),
                () -> d.setDotInversion(3), () -> d.setPowerControl(128, 0, 0), () -> d.setPowerControl(0, -1, 0),
                () -> d.setPowerControl(0, 0, 64), () -> d.setGammaTable(new byte[11], negative));
        for (Action a : invalid) {
            assertThrows(IllegalArgumentException.class, a::run);
        }
    }
}
