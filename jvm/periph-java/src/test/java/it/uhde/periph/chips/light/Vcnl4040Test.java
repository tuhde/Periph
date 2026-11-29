package it.uhde.periph.chips.light;

import it.uhde.periph.connection.EdgeHandler;
import it.uhde.periph.connection.EdgeTrigger;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Vcnl4040Test {

    /** One 16-bit word per command code (low byte first on the bus); INT_FLAG clears on read. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = new HashMap<>();
        InputPin pin;

        WordMock() {
            words.put(0x0C, 0x0186);
        }

        int word(int cmd) {
            return words.getOrDefault(cmd, 0);
        }

        @Override
        public byte[] read(int reg, int length) throws IOException {
            super.read(reg, length);
            int w = word(reg);
            if (reg == 0x0B) words.put(reg, 0);
            return new byte[]{(byte) w, (byte) (w >> 8)};
        }

        @Override
        public void write(int reg, byte[] data) throws IOException {
            super.write(reg, data);
            words.put(reg, (data[0] & 0xFF) | ((data[1] & 0xFF) << 8));
        }

        @Override
        public InputPin intPin() {
            return pin;
        }
    }

    static class FakePin implements InputPin {
        EdgeHandler handler;

        @Override public boolean isHigh() { return true; }
        @Override public void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h; }
        @Override public void offEdge(EdgeHandler h) { handler = null; }
        @Override public void close() {}
    }

    @BeforeAll
    static void noWait() {
        Vcnl4040Minimal.waitPercent = 0;   // skip the waits
    }

    static Vcnl4040Full full(WordMock m) throws IOException {
        return new Vcnl4040Full(m);
    }

    @Test
    void initSequence() throws IOException {
        WordMock m = new WordMock();
        full(m);
        assertArrayEquals(new byte[]{0x0C}, m.writes().get(0));
        assertArrayEquals(new byte[]{0x03, (byte) 0x80, 0x08}, m.writes().get(2));
        assertEquals(0x0000, m.word(0x00));
        assertEquals(0x0880, m.word(0x03));
        assertEquals(0x8000, m.word(0x04));
        WordMock bad = new WordMock();
        bad.words.put(0x0C, 0);
        assertThrows(IOException.class, () -> new Vcnl4040Minimal(bad));
    }

    @Test
    void dataConversion() throws IOException {
        WordMock m = new WordMock();
        Vcnl4040Full d = full(m);
        m.words.put(0x08, 0x1234);
        m.words.put(0x09, 1000);
        m.words.put(0x0A, 777);
        assertEquals(0x1234, d.readProximity());
        assertEquals(100.0, d.readLux(), 1e-9);
        assertEquals(1000, d.readAls());
        assertEquals(777, d.readWhite());
        assertEquals(0.0125, Vcnl4040Minimal.alsSensitivity(640), 1e-12);
        assertEquals(6553.5, Vcnl4040Minimal.alsMaxRange(80), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> Vcnl4040Minimal.alsSensitivity(100));
    }

    @Test
    void alsConfFields() throws IOException {
        WordMock m = new WordMock();
        Vcnl4040Full d = full(m);
        m.words.put(0x00, 0x000E);
        d.setAlsIntegrationTime(320);
        assertEquals(0x008E, m.word(0x00));
        assertEquals(320, d.getAlsIntegrationTime());
        m.words.put(0x09, 4000);
        assertEquals(100.0, d.readLux(), 1e-9);
        d.setAlsPersistence(2);
        assertEquals(0x0086, m.word(0x00));
        d.alsDisable();
        assertEquals(0x0087, m.word(0x00));
        d.alsEnable();
        assertEquals(0x0086, m.word(0x00));
        assertThrows(IllegalArgumentException.class, () -> d.setAlsIntegrationTime(100));
        assertThrows(IllegalArgumentException.class, () -> d.setAlsPersistence(3));
        m.words.put(0x00, 0x00C0);
        assertEquals(640, d.getAlsIntegrationTime());
        d.setAlsThresholds(100, 50000);
        assertEquals(100, m.word(0x02));
        assertEquals(50000, m.word(0x01));
        assertArrayEquals(new int[]{100, 50000}, d.getAlsThresholds());
        assertThrows(IllegalArgumentException.class, () -> d.setAlsThresholds(0, 65536));
    }

    @Test
    void psConf12Fields() throws IOException {
        WordMock m = new WordMock();
        Vcnl4040Full d = full(m);
        m.words.put(0x03, 0x0B3E);
        d.setPsDuty(40);
        assertEquals(0x0B3E, m.word(0x03));
        d.setPsDuty(320);
        assertEquals(0x0BFE, m.word(0x03));
        d.setPsIntegrationTime(1.5);
        assertEquals(0x0BF2, m.word(0x03));
        d.setPsIntegrationTime(8);
        assertEquals(0x0BFE, m.word(0x03));
        d.setPsPersistence(2);
        assertEquals(0x0BDE, m.word(0x03));
        d.setPsResolution(12);
        assertEquals(0x03DE, m.word(0x03));
        d.setPsResolution(16);
        assertEquals(0x0BDE, m.word(0x03));
        d.psDisable();
        assertEquals(0x0BDF, m.word(0x03));
        d.psEnable();
        assertEquals(0x0BDE, m.word(0x03));
        assertThrows(IllegalArgumentException.class, () -> d.setPsDuty(100));
        assertThrows(IllegalArgumentException.class, () -> d.setPsIntegrationTime(5));
        assertThrows(IllegalArgumentException.class, () -> d.setPsPersistence(5));
        assertThrows(IllegalArgumentException.class, () -> d.setPsResolution(14));
    }

    @Test
    void psConf3MsFields() throws IOException {
        WordMock m = new WordMock();
        Vcnl4040Full d = full(m);
        m.words.put(0x04, 0x8719);
        d.setPsMultiPulse(8);
        assertEquals(0x8779, m.word(0x04));
        d.setLedCurrent(75);
        assertEquals(0x8179, m.word(0x04));
        d.setWhiteChannel(true);
        assertEquals(0x0179, m.word(0x04));
        d.setWhiteChannel(false);
        assertEquals(0x8179, m.word(0x04));
        d.setPsSunlightCancel(false);
        assertEquals(0x8178, m.word(0x04));
        d.setPsSmartPersistence(false);
        assertEquals(0x8168, m.word(0x04));
        d.setPsActiveForce(false);
        assertEquals(0x8160, m.word(0x04));
        d.setPsLogicOutput(true);
        assertEquals(0xC160, m.word(0x04));
        d.setPsLogicOutput(false);
        assertEquals(0x8160, m.word(0x04));
        assertThrows(IllegalArgumentException.class, () -> d.setPsMultiPulse(3));
        assertThrows(IllegalArgumentException.class, () -> d.setLedCurrent(60));
    }

    @Test
    void triggerAndThresholds() throws IOException {
        WordMock m = new WordMock();
        Vcnl4040Full d = full(m);
        m.words.put(0x08, 4321);
        d.setPsActiveForce(true);
        assertEquals(4321, d.triggerPs());
        assertEquals(0x800C, m.word(0x04));
        d.setPsThresholds(300, 60000);
        assertArrayEquals(new int[]{300, 60000}, d.getPsThresholds());
        d.setPsResolution(12);
        assertThrows(IllegalArgumentException.class, () -> d.setPsThresholds(0, 4096));
        d.setPsThresholds(0, 4095);
        assertEquals(4095, m.word(0x07));
        d.setPsCancellation(0xABCD);
        assertArrayEquals(new byte[]{0x05, (byte) 0xCD, (byte) 0xAB}, m.writes().get(m.writes().size() - 1));
    }

    @Test
    void statusAndInterrupts() throws IOException {
        WordMock m = new WordMock();
        Vcnl4040Full d = full(m);
        m.words.put(0x0B, 0x7300);
        assertEquals(0x0186, d.deviceId());
        assertEquals(0x73, d.status());
        assertEquals(0, d.status());
        m.words.put(0x00, 0x0040);
        m.words.put(0x03, 0x0880);
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH);
        assertEquals(0x0042, m.word(0x00));
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE);
        assertEquals(0x0980, m.word(0x03));
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_PS_AWAY);
        assertEquals(0x0B80, m.word(0x03));
        d.disableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE);
        assertEquals(0x0A80, m.word(0x03));
        d.disableInterrupt(Vcnl4040Minimal.SOURCE_ALS_LOW | Vcnl4040Minimal.SOURCE_PS_AWAY);
        assertEquals(0x0040, m.word(0x00));
        assertEquals(0x0880, m.word(0x03));
        assertThrows(IllegalArgumentException.class, () -> d.enableInterrupt(0x04));
        assertThrows(IllegalArgumentException.class, () -> d.enableInterrupt(0));
        d.setPsLogicOutput(true);
        assertThrows(IllegalStateException.class, () -> d.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_LOW));
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE);
        assertEquals(0x0100, m.word(0x03) & 0x0100);
    }

    @Test
    void interruptDelivery() throws IOException {
        WordMock m = new WordMock();
        FakePin pin = new FakePin();
        m.pin = pin;
        Vcnl4040Full d = full(m);
        m.words.put(0x0B, 0x0200);
        assertEquals(0x02, d.pollInterrupt());
        List<Integer> got = new ArrayList<>();
        d.onInterrupt(got::add);
        m.words.put(0x0B, 0x1100);
        pin.handler.onEdge();
        pin.handler.onEdge();
        assertEquals(List.of(0x11), got);
        d.offInterrupt();
        assertNull(pin.handler);
    }
}
