package it.uhde.periph.chips.comms;

import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.OutputPin;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SX1272Test {

    /** SX1272 register model: write bit is bit 7 of the address byte. */
    private static class Radio implements Connection {
        final int[] regs = new int[128];
        byte[] fifo = new byte[0];
        final List<int[]> log = new ArrayList<>();
        byte[] rxPacket = null;
        boolean rxCrcError, txNeverDone, cadDetect;
        InputPin intPin;

        Radio() {
            regs[0x42] = 0x22;
            regs[0x31] = 0xC3;
        }

        int last(int reg) {
            for (int i = log.size() - 1; i >= 0; i--) {
                if (log.get(i)[0] == reg) return log.get(i)[1];
            }
            return -1;
        }

        boolean wrote(int reg, int v) {
            return log.stream().anyMatch(e -> e[0] == reg && e[1] == v);
        }

        void deliver() {
            fifo = rxPacket.clone();
            regs[0x10] = 0;
            regs[0x13] = rxPacket.length;
            regs[0x12] |= 0x40 | (rxCrcError ? 0x20 : 0);
        }

        @Override public void write(byte[] data) {
            int reg = data[0] & 0x7F;
            if (reg == 0x00) {
                fifo = java.util.Arrays.copyOfRange(data, 1, data.length);
                return;
            }
            int v = data[1] & 0xFF;
            log.add(new int[] { reg, v });
            if (reg == 0x12) {
                regs[0x12] &= ~v;
                return;
            }
            regs[reg] = v;
            if (reg == 0x01) {
                switch (v & 0x07) {
                    case 0x03: if (!txNeverDone) regs[0x12] |= 0x08; break;
                    case 0x05: case 0x06:
                        if (rxPacket != null) deliver();
                        else if ((v & 0x07) == 0x06) regs[0x12] |= 0x80;
                        break;
                    case 0x07: regs[0x12] |= 0x04 | (cadDetect ? 0x01 : 0); break;
                    default: break;
                }
            }
        }

        @Override public byte[] read(int n) { return new byte[n]; }

        @Override public byte[] writeRead(byte[] data, int n) {
            int reg = data[0] & 0x7F;
            byte[] out = new byte[n];
            for (int i = 0; i < n; i++) {
                out[i] = (byte) (reg == 0 ? (i < fifo.length ? fifo[i] : 0) : regs[reg + i]);
            }
            return out;
        }

        @Override public void enable() {}
        @Override public void disable() {}
        @Override public boolean isEnabled() { return true; }
        @Override public InputPin intPin() { return intPin; }
        @Override public OutputPin enPin() { return null; }
        @Override public void close() {}
    }

    private static class FakeInputPin implements InputPin {
        final List<EdgeHandler> handlers = new CopyOnWriteArrayList<>();
        volatile boolean level;
        @Override public void onEdge(EdgeHandler handler, EdgeTrigger trigger) { handlers.add(handler); }
        @Override public void offEdge(EdgeHandler handler) { handlers.remove(handler); }
        @Override public boolean isHigh() { return level; }
        @Override public void close() {}
        void fire() { for (EdgeHandler h : handlers) h.onEdge(); }
    }

    private static class FakeOutputPin implements OutputPin {
        final List<Boolean> calls = new ArrayList<>();
        @Override public void set(boolean high) { calls.add(high); }
        @Override public void close() {}
    }

    private static SX1272Full full(Radio r) throws IOException {
        return new SX1272Full(r, 868_000_000L, true);
    }

    @Test
    void initWritesSx1272RegisterMap() throws Exception {
        Radio r = new Radio();
        new SX1272Minimal(r, 868_000_000L, true);
        assertEquals(0xD9, r.last(0x06));
        assertEquals(0x00, r.last(0x07));
        assertEquals(0x00, r.last(0x08));
        assertEquals(0x0A, r.last(0x1D));
        assertEquals(0x74, r.last(0x1E));
        assertEquals(-1, r.last(0x26));
        assertEquals(0x8F, r.last(0x09));
        assertEquals(0x84, r.last(0x5A));
        assertEquals(0x43, r.last(0x31));
        assertEquals(0x27, r.last(0x33));
        assertEquals(0x1D, r.last(0x3B));
        assertEquals(0x81, r.last(0x01));

        Radio r2 = new Radio();
        new SX1272Minimal(r2, 915_000_000L, false);
        assertEquals(0xE4, r2.last(0x06));
        assertEquals(0xC0, r2.last(0x07));
        assertEquals(0x0F, r2.last(0x09));

        Radio bad = new Radio();
        bad.regs[0x42] = 0x12;
        assertThrows(IOException.class, () -> new SX1272Minimal(bad, 868_000_000L, true));
        assertThrows(IllegalArgumentException.class, () -> new SX1272Minimal(new Radio(), 433_000_000L, true));
        assertThrows(IllegalArgumentException.class, () -> new SX1272Minimal(new Radio(), 1_100_000_000L, true));
    }

    @Test
    void sendAndReceive() throws Exception {
        Radio r = new Radio();
        SX1272Minimal m = new SX1272Minimal(r, 868_000_000L, true);
        r.log.clear();
        m.send("hello".getBytes());
        assertArrayEquals("hello".getBytes(), r.fifo);
        assertEquals(5, r.last(0x22));
        assertEquals(0x40, r.last(0x40));
        assertTrue(r.wrote(0x01, 0x83));
        assertEquals(0x81, r.last(0x01));
        assertThrows(IllegalArgumentException.class, () -> m.send(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> m.send(new byte[256]));
        r.txNeverDone = true;
        assertThrows(IOException.class, () -> m.send(new byte[] { 1 }));
        assertEquals(0x81, r.last(0x01));

        r.rxPacket = new byte[] { 1, 2, 3 };
        assertArrayEquals(new byte[] { 1, 2, 3 }, m.receive(500));
        r.rxCrcError = true;
        assertNull(m.receive(500));
        r.rxPacket = null;
        assertNull(m.receive(100));
        assertEquals(98, r.last(0x1F));
        m.receive(1);
        assertEquals(4, r.last(0x1F));
        m.receive(5000);
        assertEquals(0x77, r.last(0x1E));
        assertEquals(0xFF, r.last(0x1F));
    }

    @Test
    void configure() throws Exception {
        Radio r = new Radio();
        SX1272Full f = full(r);
        f.configure(12, 125, 8, false, 0);
        assertEquals((4 << 3) | 0x01, r.last(0x1D));
        assertEquals(12, r.last(0x1E) >> 4);
        f.configure(7, 500, 6, true, 0);
        assertEquals((2 << 6) | (2 << 3) | 0x02, r.last(0x1D));
        f.configure(12, 250, 5, true, 0);
        assertEquals(1, r.last(0x1D) & 1);
        f.configure(12, 500, 5, true, 0);
        assertEquals(0, r.last(0x1D) & 1);
        f.configure(10, 125, 5, true, 0);
        assertEquals(0, r.last(0x1D) & 1);
        assertThrows(IllegalArgumentException.class, () -> f.configure(7, 62, 5, true, 0));
        assertThrows(IllegalArgumentException.class, () -> f.configure(13, 125, 5, true, 0));
        assertThrows(IllegalArgumentException.class, () -> f.configure(7, 125, 9, true, 0));
        assertThrows(IllegalArgumentException.class, () -> f.configure(6, 125, 5, true, 0));
        f.configure(6, 125, 5, true, 10);
        assertEquals(0x04, r.last(0x1D) & 0x04);
        assertEquals(5, r.last(0x31) & 7);
        assertEquals(0x0C, r.last(0x37));
        assertEquals(10, r.last(0x22));
        assertThrows(IllegalArgumentException.class, () -> f.send("abc".getBytes()));
        f.send(new byte[10]);
        f.configure(7, 125, 5, true, 0);
        assertEquals(3, r.last(0x31) & 7);
        assertEquals(0x0A, r.last(0x37));

        SX1273Full f3 = new SX1273Full(new Radio(), 868_000_000L, true);
        assertThrows(IllegalArgumentException.class, () -> f3.configure(10, 125, 5, true, 0));
        f3.configure(9, 125, 5, true, 0);
    }

    @Test
    void powerFrequencyIqAndTiming() throws Exception {
        Radio r = new Radio();
        SX1272Full f = full(r);
        assertEquals(0.041216, f.timeOnAir(10), 1e-9);
        f.configure(12, 125, 5, true, 0);
        assertEquals(0.991232, f.timeOnAir(10), 1e-9);
        f.setPreambleLength(0x1234);
        assertEquals(0x12, r.last(0x20));
        assertEquals(0x34, r.last(0x21));
        assertThrows(IllegalArgumentException.class, () -> f.setPreambleLength(5));
        f.setFrequency(915_000_000L);
        assertEquals(0xE4, r.last(0x06));
        assertThrows(IllegalArgumentException.class, () -> f.setFrequency(100_000_000L));
        f.setTxPower(20, null);
        assertEquals(0x87, r.last(0x5A));
        assertEquals(0x3B, r.last(0x0B));
        assertEquals(0x8F, r.last(0x09));
        f.setTxPower(19, null);
        assertEquals(0x84, r.last(0x5A));
        assertEquals(0x8F, r.last(0x09));
        f.setTxPower(0, null);
        assertEquals(0x80, r.last(0x09));
        f.setTxPower(10, false);
        assertEquals(0x0B, r.last(0x09));
        f.setTxPower(30, null);
        assertEquals(0x0F, r.last(0x09));
        f.setSyncWord(0x34);
        assertEquals(0x34, r.last(0x39));
        f.setInvertIq(true, false);
        assertEquals(0x67, r.last(0x33));
        assertEquals(0x19, r.last(0x3B));
        f.setInvertIq(false, true);
        assertEquals(0x26, r.last(0x33));
        f.setInvertIq(false, false);
        assertEquals(0x27, r.last(0x33));
        assertEquals(0x1D, r.last(0x3B));
        f.sleep();
        assertEquals(0x80, r.last(0x01));
        f.standby();
        assertEquals(0x81, r.last(0x01));
        assertEquals(0x22, f.version());
    }

    @Test
    void linkQualityCadAndContinuous() throws Exception {
        Radio r = new Radio();
        SX1272Full f = full(r);
        r.regs[0x1B] = 60;
        assertEquals(-79.0f, f.rssi());
        r.regs[0x1A] = 100;
        r.regs[0x19] = 20;
        assertEquals(5.0f, f.lastPacketSnr());
        assertEquals(-39.0f, f.lastPacketRssi());
        r.regs[0x19] = 0xF0;
        assertEquals(-4.0f, f.lastPacketSnr());
        assertEquals(-43.0f, f.lastPacketRssi());
        assertFalse(f.channelActive());
        assertTrue(r.wrote(0x40, 0x80));
        r.cadDetect = true;
        assertTrue(f.channelActive());

        f.receiveContinuous();
        assertEquals(0x85, r.last(0x01));
        assertNull(f.readPacket());
        r.rxPacket = "abc".getBytes();
        r.deliver();
        assertArrayEquals("abc".getBytes(), f.readPacket());
        r.deliver();
        int flags = f.pollInterrupt();
        assertTrue((flags & SX1272Minimal.SOURCE_RX_DONE) != 0);
        assertEquals(0, r.regs[0x12]);
        assertArrayEquals("abc".getBytes(), f.readPacket());
        assertNull(f.readPacket());
        r.rxCrcError = true;
        r.deliver();
        assertTrue((f.pollInterrupt() & SX1272Minimal.SOURCE_PAYLOAD_CRC_ERROR) != 0);
        assertNull(f.readPacket());
        f.stopReceive();
        assertEquals(0x81, r.last(0x01));
    }

    @Test
    void interruptAndReset() throws Exception {
        FakeInputPin pin = new FakeInputPin();
        Radio r = new Radio();
        r.intPin = pin;
        SX1272Full f = full(r);
        r.rxPacket = "xyz".getBytes();
        pin.level = true;
        assertArrayEquals("xyz".getBytes(), f.receive(500, true));
        r.rxPacket = null;
        pin.level = false;
        assertNull(f.receive(50, true));
        assertThrows(IllegalStateException.class, () -> full(new Radio()).receive(10, true));

        List<Integer> seen = new ArrayList<>();
        f.onInterrupt(seen::add);
        assertEquals(1, pin.handlers.size());
        r.regs[0x12] = 0x08;
        pin.fire();
        assertEquals(List.of(0x08), seen);
        f.offInterrupt();
        assertEquals(0, pin.handlers.size());

        FakeOutputPin out = new FakeOutputPin();
        SX1272Full f2 = new SX1272Full(new Radio(), 868_000_000L, true, out);
        assertEquals(List.of(true, false), out.calls);
        f2.reset();
        assertEquals(List.of(true, false, true, false), out.calls);
        assertThrows(IllegalStateException.class, () -> full(new Radio()).reset());
    }
}
