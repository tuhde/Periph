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

class Il0376fTest {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i];
        return out;
    }

    /** LUT i filled with i + 1. */
    private static byte[] wf() {
        byte[] w = new byte[120];
        for (int i = 0; i < 120; i++) w[i] = (byte) (i / 15 + 1);
        return w;
    }

    private static byte[] lut(int i) {
        byte[] l = new byte[15];
        java.util.Arrays.fill(l, (byte) (i + 1));
        return l;
    }

    private static void assertCommand(MockDisplayConnection m, int index, int cmd, int... data) {
        assertEquals(cmd, (int) m.commands().get(index));
        assertArrayEquals(b(data), m.commandData(index));
    }

    @Test
    void initSequenceDefaultSize() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        new Il0376fMinimal(m, wf());
        assertEquals("reset", m.events().get(0));
        assertEquals("waitBusy:false:30000", m.events().get(1));
        assertEquals(13, m.commands().size());
        assertCommand(m, 0, 0x00, 0xDF);
        assertCommand(m, 1, 0x01, 0x0F, 0x00, 0x08, 0x08);
        assertCommand(m, 2, 0x61, 0xC8, 0x01, 0x2C);
        assertCommand(m, 3, 0x50, 0x17);
        assertCommand(m, 4, 0x41, 0x80);
        for (int i = 0; i < 8; i++) {
            assertEquals(0x20 + i, (int) m.commands().get(5 + i));
            assertArrayEquals(lut(i), m.commandData(5 + i));
        }
    }

    @Test
    void initSendsTresForSmallerPanel() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        new Il0376fMinimal(m, wf(), 200, 200, 0);
        assertCommand(m, 2, 0x61, 0xC8, 0x00, 0xC8);
        assertEquals("waitBusy:false:0", m.events().get(1));
    }

    @Test
    void invalidArgumentsAndTimeout() {
        MockDisplayConnection m = new MockDisplayConnection();
        assertThrows(IllegalArgumentException.class, () -> new Il0376fMinimal(m, wf(), 201, 300, 0));
        assertThrows(IllegalArgumentException.class, () -> new Il0376fMinimal(m, wf(), 202, 300, 0));
        assertThrows(IllegalArgumentException.class, () -> new Il0376fMinimal(m, wf(), 200, 301, 0));
        assertThrows(IllegalArgumentException.class, () -> new Il0376fMinimal(m, new byte[119]));
        MockDisplayConnection bad = new MockDisplayConnection();
        bad.setReady(false);
        assertThrows(IOException.class, () -> new Il0376fMinimal(bad, wf()));
    }

    @Test
    void framebufferMapping() throws IOException {
        Il0376fFull d = new Il0376fFull(new MockDisplayConnection(), wf(), 16, 2, 0);
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(0, 0));
        d.setPixel(0, 0, Il0376fMinimal.BLACK);
        d.setPixel(1, 0, Il0376fMinimal.GRAY1);
        d.setPixel(2, 0, Il0376fMinimal.GRAY2);
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(0, 0));
        assertEquals(Il0376fMinimal.GRAY1, d.getPixel(1, 0));
        assertEquals(Il0376fMinimal.GRAY2, d.getPixel(2, 0));
        d.setPixel(9, 1, Il0376fMinimal.RED);
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(9, 1)); // RED is drawn as BLACK in KW mode
        d.setPixel(-1, 0, Il0376fMinimal.BLACK);
        d.setPixel(16, 0, Il0376fMinimal.BLACK);
        d.setPixel(0, 2, Il0376fMinimal.BLACK);
        d.setPixel(0, 0, Il0376fMinimal.WHITE);
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(0, 0));
        d.setMode(Il0376fMinimal.MODE_KWR);
        d.setPixel(9, 1, Il0376fMinimal.RED);
        assertEquals(Il0376fMinimal.RED, d.getPixel(9, 1));
    }

    @Test
    void showSequence() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fMinimal d = new Il0376fMinimal(m, wf(), 16, 2, 1000);
        d.setPixel(0, 0, Il0376fMinimal.BLACK);
        int n = m.events().size();
        d.show();
        List<String> tail = m.events().subList(n, m.events().size());
        assertEquals("command:10:", tail.get(0));
        assertEquals("data:3fffffffffffffff", tail.get(1));
        assertEquals("command:13:", tail.get(2));
        assertEquals("data:00000000", tail.get(3)); // no red plane: zeros
        assertEquals("command:04:", tail.get(4));
        assertEquals("waitBusy:false:1000", tail.get(5));
        assertEquals("command:12:", tail.get(6));
        assertEquals("command:02:", tail.get(8));
        assertEquals(10, tail.size());
        m.setReady(false);
        assertThrows(IOException.class, d::show);
    }

    @Test
    void showSequenceWithRed() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fFull d = new Il0376fFull(m, wf(), 16, 2, 0);
        d.setMode(Il0376fMinimal.MODE_KWR);
        d.setPixel(0, 0, Il0376fMinimal.RED);
        int n = m.events().size();
        d.show();
        assertEquals("data:ffffffffffffffff", m.events().get(n + 1)); // white under red
        assertEquals("data:80000000", m.events().get(n + 3));
    }

    @Test
    void ddxZeroInvertsTheBlackWhiteStream() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fFull d = new Il0376fFull(m, wf(), 16, 2, 0);
        d.setInterval(7, false, 0);
        d.setPixel(0, 0, Il0376fMinimal.BLACK);
        int n = m.events().size();
        d.show();
        assertEquals("data:c000000000000000", m.events().get(n + 1));
    }

    @Test
    void sleepThenShowWakes() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fMinimal d = new Il0376fMinimal(m, wf(), 16, 2, 0);
        d.sleep();
        assertTrue(!m.commands().contains(0x02));
        d.show();
        assertEquals(2, m.events().stream().filter("reset"::equals).count());
        assertEquals(2, m.commands().stream().filter(c -> c == 0x20).count()); // LUTs rewritten
    }

    @Test
    void settingsEncodings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fFull d = new Il0376fFull(m, wf(), 16, 2, 0);
        int base = m.commands().size();
        d.setMode(Il0376fMinimal.MODE_KWR);
        d.setMode(Il0376fMinimal.MODE_KW);
        d.setFlip(true, false);
        d.setFlip(false, true);
        d.setPower(3, 20, 4.0, -4.0);
        d.setPower(0, 17, 8.0, -2.4);
        d.setPower(2, 18, 2.4, -8.0);
        d.setVcomDc(-1.0);
        d.setVcomDc(-9.0);
        d.setFrameRate(50);
        d.setFrameRate(137);
        d.setFrameRate(3);
        d.setSoftStart(0x17, 0x17, 0x17);
        d.setInterval(7, false, 1);
        d.setInterval(2, true, 1);
        d.setTemperatureSensor(false);
        assertCommand(m, base, 0x00, 0xCF);
        assertCommand(m, base + 1, 0x00, 0xDF);
        assertCommand(m, base + 2, 0x00, 0xDB);
        assertCommand(m, base + 3, 0x00, 0xD7);
        assertCommand(m, base + 4, 0x01, 0x0F, 0x00, 0x08, 0x08);
        assertCommand(m, base + 5, 0x01, 0x03, 0x03, 0x1C, 0x00);
        assertCommand(m, base + 6, 0x01, 0x0B, 0x02, 0x00, 0x1C);
        assertCommand(m, base + 7, 0x82, 0x0A);
        assertCommand(m, base + 8, 0x82, 0x3F);
        assertCommand(m, base + 9, 0x30, 0x2A);
        assertCommand(m, base + 10, 0x30, 0x39);
        assertCommand(m, base + 11, 0x30, 0x0E);
        assertCommand(m, base + 12, 0x06, 0x17, 0x17, 0x17);
        assertCommand(m, base + 13, 0x50, 0x17);
        assertCommand(m, base + 14, 0x50, 0x32);
        assertCommand(m, base + 15, 0x41, 0x00);
        assertEquals(base + 16, m.commands().size());
        d.sendCommand(0xAB, b(1));
        assertCommand(m, base + 16, 0xAB, 0x01);
    }

    @Test
    void setWaveformAndWakeKeepSettings() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fFull d = new Il0376fFull(m, wf(), 16, 2, 0);
        byte[] next = new byte[120];
        for (int i = 0; i < 120; i++) next[i] = (byte) (0x40 + i / 15);
        int base = m.commands().size();
        d.setWaveform(next);
        assertEquals(0x20, (int) m.commands().get(base));
        assertEquals(0x40, m.commandData(base)[0]);
        assertEquals(0x27, (int) m.commands().get(base + 7));
        assertEquals(0x47, m.commandData(base + 7)[14]);
        assertThrows(IllegalArgumentException.class, () -> d.setWaveform(new byte[10]));
        d.setInterval(2, true, 1);
        d.setTemperatureSensor(false);
        int n = m.commands().size();
        d.wake();
        assertCommand(m, n, 0x00, 0xDF);
        assertCommand(m, n + 3, 0x50, 0x32);
        assertCommand(m, n + 4, 0x41, 0x00);
        assertEquals(0x40, m.commandData(n + 5)[0]);
        assertEquals(2, m.events().stream().filter("reset"::equals).count());
    }

    @Test
    void drawingPrimitives() throws IOException {
        Il0376fFull d = new Il0376fFull(new MockDisplayConnection(), wf(), 16, 2, 0);
        d.setMode(Il0376fMinimal.MODE_KWR);
        d.drawLine(0, 0, 1, 1, Il0376fMinimal.BLACK);
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(0, 0));
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(1, 1));
        d.drawRect(4, 0, 4, 2, Il0376fMinimal.RED, true);
        assertEquals(Il0376fMinimal.RED, d.getPixel(4, 0));
        assertEquals(Il0376fMinimal.RED, d.getPixel(7, 1));
        d.clear(Il0376fMinimal.WHITE);
        d.drawRect(0, 0, 4, 2, Il0376fMinimal.BLACK, false);
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(3, 1));
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(4, 0));
        d.clear(Il0376fMinimal.WHITE);
        d.blit(8, 0, b(0xA0), 4, 1, Il0376fMinimal.BLACK);
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(8, 0));
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(9, 0));
        assertEquals(Il0376fMinimal.BLACK, d.getPixel(10, 0));
        assertEquals(Il0376fMinimal.WHITE, d.getPixel(11, 0));
        d.clear(Il0376fMinimal.GRAY2);
        assertEquals(Il0376fMinimal.GRAY2, d.getPixel(5, 1));
        d.clear(Il0376fMinimal.RED);
        assertEquals(Il0376fMinimal.RED, d.getPixel(5, 1));
    }

    @Test
    void waitBusyDelegates() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection();
        Il0376fFull d = new Il0376fFull(m, wf(), 16, 2, 0);
        assertTrue(d.waitBusy(10));
        assertEquals("waitBusy:false:10", m.events().get(m.events().size() - 1));
    }

    @Test
    void reads() throws IOException {
        MockDisplayConnection m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN);
        Il0376fFull d = new Il0376fFull(m, wf(), 16, 2, 0);
        m.queueRead(b(0x05));
        assertEquals(5, d.readStatus());
        m.queueRead(b(0xE7, 0x00));
        assertEquals(-25, d.readTemperature()); // external (default), signed
        List<Integer> cmds = m.commands();
        assertEquals(List.of(0x04, 0x40, 0x02), cmds.subList(cmds.size() - 3, cmds.size())); // powers on around the read
        m.queueRead(b(0x19, 0x00));
        assertEquals(25, d.readTemperature());
        d.setTemperatureSensor(false);
        m.queueRead(b(0x1B, 0x00));
        assertEquals(0x0B, d.readTemperature()); // internal: raw TS[3:0]
        m.queueRead(b(0x2A));
        assertEquals(0x2A, d.readRevision());
        m.queueRead(b(0x14));
        assertEquals(-2.0, d.readVcom(), 1e-9);
        m.queueRead(b(0x00));
        assertTrue(d.readLowPower());
        m.queueRead(b(0x01));
        assertTrue(!d.readLowPower());

        Il0376fFull simplex = new Il0376fFull(new MockDisplayConnection(), wf(), 16, 2, 0);
        assertThrows(UnsupportedOperationException.class, simplex::readStatus);
        assertTrue(simplex.waitBusy(1));
    }
}
