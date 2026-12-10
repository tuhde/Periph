package it.uhde.periph.chips.display;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.uhde.periph.connection.MockDisplayConnection;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class Ssd1351Test {

    /** Commands as "CC:params-hex" (Write RAM payloads as "5c:n=len"); delays as "d<ms>". */
    private static List<String> cmds(MockDisplayConnection m, int from) {
        List<String> out = new ArrayList<>();
        List<String> ev = m.events();
        for (int i = from; i < ev.size(); i++) {
            String e = ev.get(i);
            if (e.startsWith("command:5c:")) out.add("5c:n=" + (e.length() - 11) / 2);
            else if (e.startsWith("command:")) out.add(e.substring(8));
            else if (e.startsWith("delay:")) out.add("d" + e.substring(6));
        }
        return out;
    }

    private static int ram(MockDisplayConnection m, int from) {
        int n = 0;
        for (int i = from; i < m.events().size(); i++) {
            String e = m.events().get(i);
            if (e.startsWith("data:")) n += (e.length() - 5) / 2;
            else if (e.startsWith("command:5c:")) n += (e.length() - 11) / 2;
        }
        return n;
    }

    private static Ssd1351Full full(MockDisplayConnection m) throws IOException {
        return new Ssd1351Full(m);
    }

    @Test
    void initSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ssd1351Minimal d = new Ssd1351Minimal(m);
        assertEquals("reset", m.events().get(0));
        List<String> c = cmds(m, 1);
        assertEquals(List.of("d100", "fd:12", "fd:b1", "ae:", "ca:7f", "a1:00", "a2:00", "a0:44", "b9:",
                "c1:8a518a", "c7:0f", "a6:", "15:007f", "75:007f"), c.subList(0, 14));
        assertEquals(32768, ram(m, 0));
        assertEquals(List.of("af:", "d200"), c.subList(c.size() - 2, c.size()));
        assertEquals(128, d.width());
        assertEquals(128, d.height());
        MockDisplayConnection m96 = new MockDisplayConnection();
        new Ssd1351Minimal(m96, 128, 96, 0x74);
        assertTrue(cmds(m96, 0).contains("ca:5f"));
        assertTrue(cmds(m96, 0).contains("a0:74"));
        for (int[] s : new int[][] {{0, 128}, {129, 128}, {128, 15}, {128, 129}}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new Ssd1351Minimal(new MockDisplayConnection(), s[0], s[1], 0x44));
        }
    }

    @Test
    void framebuffer() throws IOException {
        Ssd1351Full d = full(new MockDisplayConnection());
        d.setPixel(0, 0, Ssd1351Minimal.RED);
        d.setPixel(127, 127, Ssd1351Minimal.BLUE);
        d.setPixel(1, 2, 0x1234);
        d.setPixel(-1, 0, 1);
        d.setPixel(128, 0, 1);
        d.setPixel(0, 128, 1);
        assertEquals(Ssd1351Minimal.RED, d.getPixel(0, 0));
        assertEquals(Ssd1351Minimal.BLUE, d.getPixel(127, 127));
        assertEquals(0x1234, d.getPixel(1, 2));
        assertEquals(0, d.getPixel(200, 200));
        assertEquals(0xF800, Ssd1351Minimal.rgb(255, 0, 0));
        assertEquals(0x07E0, Ssd1351Minimal.rgb(0, 255, 0));
        assertEquals(0x001F, Ssd1351Minimal.rgb(0, 0, 255));
        d.fill(Ssd1351Minimal.GREEN);
        assertEquals(Ssd1351Minimal.GREEN, d.getPixel(50, 50));
        d.clear(0);
        d.drawLine(0, 0, 4, 4, Ssd1351Minimal.WHITE);
        assertEquals(Ssd1351Minimal.WHITE, d.getPixel(2, 2));
        assertEquals(0, d.getPixel(4, 0));
        d.clear(0);
        d.drawRect(2, 2, 4, 3, Ssd1351Minimal.WHITE, false);
        d.drawRect(10, 10, 3, 3, Ssd1351Minimal.RED, true);
        assertEquals(Ssd1351Minimal.WHITE, d.getPixel(2, 2));
        assertEquals(0, d.getPixel(3, 3));
        assertEquals(Ssd1351Minimal.RED, d.getPixel(11, 11));
        assertEquals(0, d.getPixel(13, 13));
        d.blit(20, 20, new byte[] {0, 1, 0, 2, 0, 3, 0, 4}, 2, 2);
        assertEquals(1, d.getPixel(20, 20));
        assertEquals(4, d.getPixel(21, 21));
    }

    @Test
    void showAndRegion() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ssd1351Full d = full(m);
        d.clear(Ssd1351Minimal.RED);
        int n = m.events().size();
        d.show();
        assertEquals(List.of("15:007f", "75:007f", "5c:n=32768"), cmds(m, n));
        assertTrue(m.events().get(n + 2).startsWith("command:5c:f800f800"));
        d.setPixel(10, 20, 0x1234);
        n = m.events().size();
        d.showRegion(10, 20, 4, 2);
        assertEquals(List.of("15:0a0d", "75:1415"), cmds(m, n).subList(0, 2));
        assertEquals(16, ram(m, n));
        assertTrue(m.events().get(n + 2).startsWith("command:5c:1234"));
        n = m.events().size();
        d.showRegion(120, 120, 20, 20);
        assertEquals(List.of("15:787f", "75:787f"), cmds(m, n).subList(0, 2));
        assertEquals(128, ram(m, n));
        n = m.events().size();
        d.showRegion(200, 0, 5, 5);
        assertEquals(n, m.events().size());
    }

    @Test
    void settings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ssd1351Full d = full(m);
        int n = m.events().size();
        d.setContrast(1, 2, 3);
        d.setMasterContrast(16);
        d.setMasterContrast(0);
        for (int mode = 0; mode < 4; mode++) d.setDisplayMode(mode);
        assertEquals(List.of("c1:010203", "c7:0f", "c7:00", "a4:", "a5:", "a6:", "a7:"), cmds(m, n));
        n = m.events().size();
        d.setRemap(0x74);
        d.setFlip(false, false);
        d.setFlip(true, true);
        d.setColorOrder(false);
        d.setColorOrder(true);
        assertEquals(List.of("a0:74", "a0:64", "a0:76", "a0:72", "a0:76"), cmds(m, n));
        n = m.events().size();
        d.setStartLine(0xFF);
        d.setDisplayOffset(32);
        d.setMultiplex(96);
        d.setMultiplex(4);
        d.setClock(1, 13);
        d.setPhaseLength(2, 8);
        d.setSecondPrecharge(8);
        d.setPrechargeVoltage(0xFF);
        d.setVcomh(5);
        d.setGrayTable(null);
        assertEquals(List.of("a1:7f", "a2:20", "ca:5f", "ca:0f", "b3:d1", "b1:82", "b6:08", "bb:1f", "be:05", "b9:"),
                cmds(m, n));
        int[] table = new int[63];
        for (int i = 0; i < 63; i++) table[i] = 2 * i;
        n = m.events().size();
        d.setGrayTable(table);
        assertTrue(cmds(m, n).get(0).startsWith("b8:0002040608"));
        int[] bad = table.clone();
        bad[5] = bad[4] + 1;
        int[] big = table.clone();
        big[62] = 200;
        n = m.events().size();
        assertThrows(IllegalArgumentException.class, () -> d.setGrayTable(bad));
        assertThrows(IllegalArgumentException.class, () -> d.setGrayTable(big));
        assertThrows(IllegalArgumentException.class, () -> d.setGrayTable(new int[62]));
        assertEquals(n, m.events().size());
        d.setVsl(true);
        d.setVsl(false);
        d.setVddRegulator(false);
        d.setGpio(2, 3);
        d.setCommandLock(true);
        d.setCommandLock(false);
        assertEquals(List.of("b4:a2b555", "b4:a0b555", "ab:00", "b5:0e", "fd:16", "fd:12"), cmds(m, n));
    }

    @Test
    void scrollAndPower() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Ssd1351Full d = full(m);
        int n = m.events().size();
        d.scrollHorizontal(true, 1, 0, 128, 1);
        d.scrollHorizontal(false, 2, 8, 16, 3);
        d.scrollStart();
        assertEquals(List.of("96:0100800001", "96:8208100003", "9f:"), cmds(m, n));
        n = m.events().size();
        d.scrollStop();
        List<String> c = cmds(m, n);
        assertEquals("9e:", c.get(0));
        assertEquals("15:007f", c.get(1));
        assertEquals("5c:n=32768", c.get(3));
        n = m.events().size();
        d.sleep();
        d.wake();
        assertEquals(List.of("ae:", "af:", "d200"), cmds(m, n));
        n = m.events().size();
        d.sleep(true);
        d.wake();
        assertEquals(List.of("ae:", "ab:00", "ab:01", "d1", "af:", "d200"), cmds(m, n));
        n = m.events().size();
        d.displayOff();
        d.displayOn();
        d.sendCommand(0xAA, 0x12, 0x34);
        assertEquals(List.of("ae:", "af:", "aa:1234"), cmds(m, n));
    }
}
