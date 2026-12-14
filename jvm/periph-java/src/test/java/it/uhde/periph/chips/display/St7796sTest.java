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

class St7796sTest {

    private interface Action {
        void run() throws IOException;
    }

    /** Events recorded while running {@code action}. */
    private static List<String> drawn(MockDisplayConnection m, Action action) throws IOException {
        m.events().clear();
        action.run();
        return new ArrayList<>(m.events());
    }

    private static List<String> rotations(MockDisplayConnection m, St7796sFull d) throws IOException {
        return drawn(m, () -> {
            for (int r = 0; r < 4; r++) d.setRotation(r);
        });
    }

    @Test
    void initSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7796sMinimal d = new St7796sMinimal(m);
        assertEquals(List.of("backlight:false", "reset", "delay:120", "command:01:", "delay:120", "command:11:", "delay:120", "command:3a:55", "command:36:48", "command:20:", "command:f0:c3", "command:f0:96", "command:b4:01", "command:b6:80023b", "command:e8:408a00002919a533", "command:c1:06", "command:c2:a7", "command:c5:18", "command:e0:f0090b0604152f54423c1714181b", "command:e1:e0090b0604032b43423b1614171b", "command:f0:3c", "command:f0:69", "command:13:", "command:2a:0000013f", "command:2b:000001df", "beginWrite:2c"), m.events().subList(0, 26));
        assertEquals(320 * 480 * 2, m.events().stream().filter(e -> e.startsWith("data:"))
                .mapToInt(e -> (e.length() - 5) / 2).sum());
        assertEquals(List.of("endWrite", "command:29:", "backlight:true"),
                m.events().subList(m.events().size() - 3, m.events().size()));
        assertEquals(320, d.width());
        assertEquals(480, d.height());
        assertThrows(IllegalArgumentException.class,
                () -> new St7796sMinimal(new MockDisplayConnection(), 4, true, false, true));
    }

    @Test
    void madctlWithAndWithoutMirror() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        assertEquals(List.of("command:36:48", "command:36:28", "command:36:88", "command:36:e8"),
                rotations(m, new St7796sFull(m)));
        MockDisplayConnection n = new MockDisplayConnection();
        assertEquals(List.of("command:36:00", "command:36:60", "command:36:c0", "command:36:a0"),
                rotations(n, new St7796sFull(n, 0, false, false, false)));
        MockDisplayConnection o = new MockDisplayConnection();
        assertEquals(List.of("command:36:40", "command:36:20", "command:36:80", "command:36:e0"),
                rotations(o, new St7796sFull(o, 0, true, false, false)));
    }

    @Test
    void drawingAndGenericOperations() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        St7796sFull d = new St7796sFull(m);
        assertEquals(List.of("command:2a:00010003", "command:2b:00020003", "beginWrite:2c",
                "data:123412341234123412341234", "endWrite"), drawn(m, () -> d.fillRect(1, 2, 3, 2, 0x1234)));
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
    void vendorSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        St7796sFull d = new St7796sFull(m);
        byte[] table = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13};
        assertEquals(List.of("command:51:c8", "command:53:24", "command:55:02", "command:f0:c3", "command:f0:96", "command:b1:a010", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:b1:f31f", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:b4:02", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c1:27", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c0:8025", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c5:3f", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c6:a0", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:c6:9f", "command:f0:3c", "command:f0:69", "command:f0:c3", "command:f0:96", "command:e0:000102030405060708090a0b0c0d", "command:e1:000102030405060708090a0b0c0d", "command:f0:3c", "command:f0:69"), drawn(m, () -> {
            d.setBrightness(200);
            d.setContentAdaptive(2);
            d.setFrameRate();
            d.setFrameRate(15, 31, 3);
            d.setDotInversion(2);
            d.setPowerControl(39);
            d.setGateVoltages(2, 5);
            d.setVcom(63);
            d.setVcomOffset(-32);
            d.setVcomOffset(31);
            d.setGammaTable(table, table);
        }));
        List<Action> invalid = List.of(() -> d.setGammaCurve(1), () -> d.setBrightness(256), () -> d.setContentAdaptive(4), () -> d.setFrameRate(16, 0, 0), () -> d.setFrameRate(10, 32, 0), () -> d.setFrameRate(10, 16, 4), () -> d.setDotInversion(3), () -> d.setPowerControl(40), () -> d.setGateVoltages(8, 0), () -> d.setGateVoltages(0, 8), () -> d.setVcom(64), () -> d.setVcomOffset(32), () -> d.setVcomOffset(-33),
                () -> d.setGammaTable(new byte[13], table));
        for (Action a : invalid) {
            assertThrows(IllegalArgumentException.class, a::run);
        }
    }
}
