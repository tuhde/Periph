package it.uhde.periph.chips.display;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.uhde.periph.connection.MockDisplayConnection;
import it.uhde.periph.connection.WireMode;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class Il91874Test {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    private static void assertCommand(MockDisplayConnection m, int index, int cmd, int... data) {
        assertEquals(cmd, (int) m.commands().get(index));
        assertArrayEquals(b(data), m.commandData(index));
    }

    @Test
    void initSequenceDefaultSize() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        new Il91874Minimal(m);
        assertEquals("reset", m.events().get(0));
        assertEquals("waitBusy:false:30000", m.events().get(1));
        assertEquals(3, m.commands().size());
        assertCommand(m, 0, 0x00, 0x1F);
        assertCommand(m, 1, 0x61, 0x01, 0x40, 0x01, 0x2C);
        assertCommand(m, 2, 0x50, 0x97);
    }

    @Test
    void initSendsTresForSmallerPanel() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        new Il91874Minimal(m, 200, 100, 0);
        assertCommand(m, 1, 0x61, 0x00, 0xC8, 0x00, 0x64);
        assertEquals("waitBusy:false:0", m.events().get(1));
    }

    @Test
    void invalidSizesAndTimeout() {
        MockDisplayConnection m = new MockDisplayConnection();
        assertThrows(IllegalArgumentException.class, () -> new Il91874Minimal(m, 321, 300, 0));
        assertThrows(IllegalArgumentException.class, () -> new Il91874Minimal(m, 322, 300, 0));
        assertThrows(IllegalArgumentException.class, () -> new Il91874Minimal(m, 320, 301, 0));
        MockDisplayConnection bad = new MockDisplayConnection();
        bad.setReady(false);
        assertThrows(IOException.class, () -> new Il91874Minimal(bad));
    }

    @Test
    void framebufferMapping() throws IOException {
        Il91874Full d = new Il91874Full(new MockDisplayConnection(), 16, 2, 0);
        assertEquals(Il91874Minimal.WHITE, d.getPixel(0, 0));
        d.setPixel(0, 0, Il91874Minimal.BLACK);
        d.setPixel(9, 1, Il91874Minimal.RED);
        assertEquals(Il91874Minimal.BLACK, d.getPixel(0, 0));
        assertEquals(Il91874Minimal.BLACK, d.getPixel(9, 1)); // RED is drawn as BLACK in KW mode
        d.setPixel(-1, 0, Il91874Minimal.BLACK);
        d.setPixel(16, 0, Il91874Minimal.BLACK);
        d.setPixel(0, 2, Il91874Minimal.BLACK);
        d.setPixel(0, 0, Il91874Minimal.WHITE);
        assertEquals(Il91874Minimal.WHITE, d.getPixel(0, 0));
        d.setMode(Il91874Minimal.MODE_KWR);
        d.setPixel(9, 1, Il91874Minimal.RED);
        assertEquals(Il91874Minimal.RED, d.getPixel(9, 1));
    }

    @Test
    void showSequenceKw() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Minimal d = new Il91874Minimal(m, 16, 2, 1000);
        d.setPixel(0, 0, Il91874Minimal.BLACK);
        int n = m.events().size();
        d.show();
        List<String> tail = m.events().subList(n, m.events().size());
        assertEquals("command:10:", tail.get(0));
        assertEquals("data:80000000", tail.get(1)); // OLD = NOT NEW
        assertEquals("command:13:", tail.get(2));
        assertEquals("data:7fffffff", tail.get(3)); // NEW
        assertEquals("command:04:", tail.get(4));
        assertEquals("waitBusy:false:1000", tail.get(5));
        assertEquals("command:12:", tail.get(6));
        assertEquals("command:02:", tail.get(8));
        assertEquals(10, tail.size());
        m.setReady(false);
        assertThrows(IOException.class, d::show);
    }

    @Test
    void showSequenceKwr() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Full d = new Il91874Full(m, 16, 2, 0);
        d.setMode(Il91874Minimal.MODE_KWR);
        d.setPixel(0, 0, Il91874Minimal.RED);
        int n = m.events().size();
        d.show();
        assertEquals("data:7fffffff", m.events().get(n + 1));
        assertEquals("data:80000000", m.events().get(n + 3));
    }

    @Test
    void sleepThenShowWakes() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Minimal d = new Il91874Minimal(m, 16, 2, 0);
        d.sleep();
        assertCommand(m, m.commands().size() - 1, 0x07, 0xA5);
        assertTrue(!m.commands().contains(0x02));
        d.show();
        assertEquals(2, m.events().stream().filter("reset"::equals).count());
    }

    @Test
    void settingsEncodings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Full d = new Il91874Full(m, 16, 2, 0);
        int base = m.commands().size();
        d.setMode(Il91874Minimal.MODE_KWR);
        d.setMode(Il91874Minimal.MODE_KW);
        d.setFlip(true, false);
        d.setPower(10, 10, 3, 16);
        d.setPower(2.4, 15, 5, 13);
        d.setPower(11, 11, -3, 16);
        d.setVcomDc(-1.0);
        d.setOsc(0, 60);
        d.setOsc(2, 63);
        d.setSoftStart(0x17, 0x17, 0x17);
        d.setPowerOffDelays(5, 10, 40);
        d.setInterval(7, 2, 1);
        d.setTemperatureSensor(true, -3);
        assertCommand(m, base, 0x00, 0x0F);
        assertCommand(m, base + 1, 0x50, 0xD7);
        assertCommand(m, base + 2, 0x00, 0x1F);
        assertCommand(m, base + 3, 0x50, 0x97);
        assertCommand(m, base + 4, 0x00, 0x1B);
        assertCommand(m, base + 5, 0x01, 0x03, 0x00, 0x26, 0x26, 0x03);
        assertCommand(m, base + 6, 0x01, 0x03, 0x03, 0x00, 0x2B, 0x0D);
        assertCommand(m, base + 7, 0x01, 0x03, 0x00, 0x2B, 0x2B, 0x43); // negative VSHR sets the sign bit
        assertCommand(m, base + 8, 0x82, 0x12);
        assertCommand(m, base + 9, 0x30, 0x3C);
        assertCommand(m, base + 10, 0x30, 0xBF);
        assertCommand(m, base + 11, 0x06, 0x17, 0x17, 0x17);
        assertCommand(m, base + 12, 0x03, 0x07);
        assertCommand(m, base + 13, 0x50, 0x97);
        assertEquals(base + 14, m.commands().size()); // TSE is stored, not sent before PON
        d.writeLut(2, new byte[42]);
        assertEquals(0x22, (int) m.commands().get(base + 14));
        assertEquals(42, m.commandData(base + 14).length);
        assertCommand(m, base + 15, 0x00, 0x3B);
        assertThrows(IllegalArgumentException.class, () -> d.writeLut(5, new byte[1]));
        assertThrows(IllegalArgumentException.class, () -> d.writeLut(0, new byte[42]));
        d.sendCommand(0xAB, b(1));
        assertCommand(m, base + 16, 0xAB, 0x01);
    }

    @Test
    void tseIsSentRightAfterPon() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Full d = new Il91874Full(m, 16, 2, 0);
        d.setTemperatureSensor(true, -3);
        int n = m.events().size();
        d.show();
        List<String> tail = m.events().subList(n, m.events().size());
        int pon = tail.indexOf("command:04:");
        assertEquals("command:41:8b", tail.get(pon + 2));
    }

    @Test
    void drawingPrimitives() throws IOException {
        Il91874Full d = new Il91874Full(new MockDisplayConnection(), 16, 2, 0);
        d.setMode(Il91874Minimal.MODE_KWR);
        d.drawLine(0, 0, 1, 1, Il91874Minimal.BLACK);
        assertEquals(Il91874Minimal.BLACK, d.getPixel(0, 0));
        assertEquals(Il91874Minimal.BLACK, d.getPixel(1, 1));
        d.drawRect(4, 0, 4, 2, Il91874Minimal.RED, true);
        assertEquals(Il91874Minimal.RED, d.getPixel(4, 0));
        assertEquals(Il91874Minimal.RED, d.getPixel(7, 1));
        d.clear(Il91874Minimal.WHITE);
        d.drawRect(0, 0, 4, 2, Il91874Minimal.BLACK, false);
        assertEquals(Il91874Minimal.BLACK, d.getPixel(3, 1));
        assertEquals(Il91874Minimal.WHITE, d.getPixel(4, 0));
        d.clear(Il91874Minimal.WHITE);
        d.blit(8, 0, b(0xA0), 4, 1, Il91874Minimal.BLACK);
        assertEquals(Il91874Minimal.BLACK, d.getPixel(8, 0));
        assertEquals(Il91874Minimal.WHITE, d.getPixel(9, 0));
        assertEquals(Il91874Minimal.BLACK, d.getPixel(10, 0));
        assertEquals(Il91874Minimal.WHITE, d.getPixel(11, 0));
        d.clear(Il91874Minimal.RED);
        assertEquals(Il91874Minimal.RED, d.getPixel(5, 1));
    }

    @Test
    void partialWindow() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Full d = new Il91874Full(m, 32, 4, 0);
        int n = m.events().size();
        d.showRegion(9, 1, 6, 2);
        List<String> tail = m.events().subList(n, m.events().size());
        assertEquals("command:04:", tail.get(0)); // PON first
        assertEquals("command:14:0008000100080002", tail.get(2));
        assertEquals("data:00", tail.get(3)); // OLD = NOT NEW of white
        assertEquals("data:00", tail.get(4));
        assertEquals("command:15:0008000100080002", tail.get(5));
        assertEquals("data:ff", tail.get(6));
        assertEquals("command:16:0008000100080002", tail.get(8));
        assertEquals("command:02:", tail.get(10)); // POF after the BUSY wait
        d.showRegion(0, 0, 8, 1, true);
        assertTrue(m.events().contains("command:16:8000000000080001"));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> d.showRegion(40, 0, 4, 4));
    }

    @Test
    void waitBusyDelegates() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il91874Full d = new Il91874Full(m, 16, 2, 0);
        assertTrue(d.waitBusy(10));
        assertEquals("waitBusy:false:10", m.events().get(m.events().size() - 1));
    }

    @Test
    void reads() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        Il91874Full d = new Il91874Full(m, 16, 2, 0);
        m.queueRead(b(0x05));
        assertEquals(5, d.readStatus());
        m.queueRead(b(0xE7, 0x00));
        assertEquals(-25, d.readTemperature());
        List<Integer> cmds = m.commands();
        assertEquals(List.of(0x04, 0x40, 0x02), cmds.subList(cmds.size() - 3, cmds.size())); // powers on around the read
        m.queueRead(b(0x2A));
        assertEquals(0x2A, d.readRevision());
        m.queueRead(b(0x0A));
        assertEquals(-0.60, d.readVcom(), 1e-9);
        m.queueRead(b(0x00));
        assertTrue(d.readLowPower());
        m.queueRead(b(0xFF, 0x11, 0x22));
        assertArrayEquals(b(0x11, 0x22), d.readOtp(2));

        Il91874Full simplex = new Il91874Full(new MockDisplayConnection(), 16, 2, 0);
        assertThrows(UnsupportedOperationException.class, simplex::readStatus);
        assertTrue(simplex.waitBusy(1));
    }
}
