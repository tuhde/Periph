package it.uhde.periph.chips.light;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Veml6070Test {

    private static List<Integer> cmds(MockConnection c) {
        List<Integer> out = new ArrayList<>();
        for (byte[] w : c.writes()) out.add(w[0] & 0xFF);
        return out;
    }

    private static int last(MockConnection c) {
        List<byte[]> w = c.writes();
        return w.get(w.size() - 1)[0] & 0xFF;
    }

    private static void queueUva(MockConnection lsb, MockConnection msb, int v) {
        msb.queueRead(new byte[]{(byte) (v >> 8)});
        lsb.queueRead(new byte[]{(byte) v});
    }

    static class FakePin implements InputPin {
        EdgeHandler handler;
        @Override public void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h; }
        @Override public void offEdge(EdgeHandler h) { if (handler == h) handler = null; }
        @Override public boolean isHigh() { return true; }
        @Override public void close() {}
    }

    private final MockConnection lsb = new MockConnection();
    private final MockConnection msb = new MockConnection();
    private final MockConnection ara = new MockConnection();
    private final Veml6070Full s = new Veml6070Full(lsb, msb, ara);

    @Test
    void minimalInitAndRead() throws IOException {
        MockConnection l = new MockConnection();
        MockConnection m = new MockConnection();
        Veml6070Minimal d = new Veml6070Minimal(l, m);
        assertTrue(l.writes().isEmpty() && m.writes().isEmpty());
        d.init();
        assertEquals(List.of(0x06), cmds(l));
        queueUva(l, m, 0x1234);
        assertEquals(0x1234, d.readUva());
        queueUva(l, m, 0xFFFF);
        assertEquals(0xFFFF, d.readUva());
        m.failNextReads(1);
        assertThrows(IOException.class, d::readUva);
        assertTrue(m.writes().isEmpty());
    }

    @Test
    void fullInitIgnoresAraNack() throws IOException {
        assertTrue(lsb.writes().isEmpty());
        ara.failNextReads(1);
        s.init();
        assertEquals(List.of(0x06), cmds(lsb));
        assertEquals(0x06, s.command());
    }

    @Test
    void integrationTime() throws IOException {
        double[] f = {0.5, 1, 2, 4};
        int[] c = {0x02, 0x06, 0x0A, 0x0E};
        for (int i = 0; i < 4; i++) {
            s.setIntegrationTime(f[i]);
            assertEquals(c[i], last(lsb));
            assertEquals(f[i], s.getIntegrationTime());
        }
        int n = lsb.writes().size();
        assertThrows(IllegalArgumentException.class, () -> s.setIntegrationTime(3));
        assertEquals(n, lsb.writes().size());
    }

    @Test
    void refreshTimeAndIrradiance() throws IOException {
        assertEquals(0.125, s.refreshTime(300), 1e-9);
        assertEquals(0.100, s.refreshTime(240), 1e-9);
        s.setIntegrationTime(4);
        assertEquals(1.0, s.refreshTime(600), 1e-9);
        s.setIntegrationTime(1);
        assertThrows(IllegalArgumentException.class, () -> s.refreshTime(0));
        queueUva(lsb, msb, 100);
        assertEquals(5.0, s.readIrradiance(240), 1e-9);
        queueUva(lsb, msb, 100);
        assertEquals(4.0, s.readIrradiance(300), 1e-9);
    }

    @Test
    void shutdownWakeAndAck() throws IOException {
        s.setIntegrationTime(2);
        s.shutdown();
        assertEquals(0x0B, last(lsb));
        s.wake();
        assertEquals(0x0A, last(lsb));
        s.setIntegrationTime(1);
        s.setAck(true);
        assertEquals(0x26, s.command());
        s.setAck(true, 145);
        assertEquals(0x36, s.command());
        s.setAck(false, 145);
        assertEquals(0x16, s.command());
        s.setAck(false);
        assertEquals(0x06, s.command());
        assertThrows(IllegalArgumentException.class, () -> s.setAck(true, 100));
        assertEquals(0x06, s.command());
        s.enableInterrupt(145);
        assertEquals(0x36, last(lsb));
        s.disableInterrupt();
        assertEquals(0x16, last(lsb));
        s.enableInterrupt();
        assertEquals(0x26, last(lsb));
        lsb.failNextWrites(1, 0);
        assertThrows(IOException.class, () -> s.setAck(false));
        assertEquals(0x26, s.command());
        for (int c : cmds(lsb)) assertEquals(0x02, c & 0xC2);
    }

    @Test
    void pollInterrupt() {
        ara.queueRead(new byte[]{0x71});
        assertEquals(1, s.pollInterrupt());
        ara.failNextReads(1);
        assertEquals(0, s.pollInterrupt());
        assertTrue(ara.writes().isEmpty());
        Veml6070Full noAra = new Veml6070Full(new MockConnection(), new MockConnection());
        assertThrows(UnsupportedOperationException.class, noAra::pollInterrupt);
        assertThrows(UnsupportedOperationException.class, () -> noAra.onInterrupt(v -> {}));
    }

    @Test
    void interruptThroughPin() {
        List<Integer> got = new ArrayList<>();
        FakePin pin = new FakePin();
        s.onInterrupt(got::add, pin);
        pin.handler.onEdge();
        ara.failNextReads(1);
        pin.handler.onEdge();
        assertEquals(List.of(1), got);
        s.offInterrupt();
        assertNull(pin.handler);

        Veml6070Full noAra = new Veml6070Full(new MockConnection(), new MockConnection());
        FakePin pin2 = new FakePin();
        List<Integer> got2 = new ArrayList<>();
        noAra.onInterrupt(got2::add, pin2);
        pin2.handler.onEdge();
        assertEquals(List.of(1), got2);
        noAra.offInterrupt();
    }

    @Test
    void pollingFallbackDelivers() throws InterruptedException {
        List<Integer> got = new java.util.concurrent.CopyOnWriteArrayList<>();
        s.onInterrupt(got::add, null);
        Thread.sleep(50);
        s.offInterrupt();
        assertFalse(got.isEmpty());
    }
}
