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

class Vcnl4200Test {

    /** One 16-bit word per command code (low byte first on the bus); INT_FLAG clears on read. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = new HashMap<>();
        InputPin pin;

        WordMock() {
            words.put(0x0E, 0x1058);
        }

        int word(int cmd) {
            return words.getOrDefault(cmd, 0);
        }

        @Override
        public byte[] read(int reg, int length) throws IOException {
            super.read(reg, length);
            int w = word(reg);
            if (reg == 0x0D) words.put(reg, 0);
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
        Vcnl4200Minimal.waitPercent = 0;   // skip the waits
    }

    static Vcnl4200Full full(WordMock m) throws IOException {
        return new Vcnl4200Full(m);
    }

    @Test
    void initSequence() throws IOException {
        WordMock m = new WordMock();
        full(m);
        assertArrayEquals(new byte[]{0x0E}, m.writes().get(0));
        assertArrayEquals(new byte[]{0x03, 0x00, 0x08}, m.writes().get(2));
        assertArrayEquals(new byte[]{0x00, 0x00, 0x01}, m.writes().get(1));
        assertEquals(0x0100, m.word(0x00));
        assertEquals(0x0800, m.word(0x03));
        assertEquals(0x0000, m.word(0x04));
        WordMock bad = new WordMock();
        bad.words.put(0x0E, 0x0186);
        assertThrows(IOException.class, () -> new Vcnl4200Minimal(bad));
        WordMock version = new WordMock();
        version.words.put(0x0E, 0x1358);
        new Vcnl4200Minimal(version);
    }

    @Test
    void dataConversion() throws IOException {
        WordMock m = new WordMock();
        Vcnl4200Full d = full(m);
        m.words.put(0x08, 0x1234);
        m.words.put(0x09, 1000);
        m.words.put(0x0A, 777);
        assertEquals(0x1234, d.readProximity());
        assertEquals(24.0, d.readLux(), 1e-9);
        assertEquals(1000, d.readAls());
        assertEquals(777, d.readWhite());
        assertEquals(0.003, Vcnl4200Minimal.alsSensitivity(400), 1e-12);
        assertEquals(1573.0, Vcnl4200Minimal.alsMaxRange(50), 1e-9);
        assertEquals(197.0, Vcnl4200Minimal.alsMaxRange(400), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> Vcnl4200Minimal.alsSensitivity(80));
        assertThrows(IllegalArgumentException.class, () -> Vcnl4200Minimal.alsMaxRange(80));
    }

    @Test
    void alsConfFields() throws IOException {
        WordMock m = new WordMock();
        Vcnl4200Full d = full(m);
        m.words.put(0x00, 0x012E);
        d.setAlsIntegrationTime(200);
        assertEquals(0x01AE, m.word(0x00));
        assertEquals(200, d.getAlsIntegrationTime());
        m.words.put(0x09, 4000);
        assertEquals(24.0, d.readLux(), 1e-9);
        d.setAlsPersistence(2);
        assertEquals(0x01A6, m.word(0x00));
        d.alsDisable();
        assertEquals(0x01A7, m.word(0x00));
        d.alsEnable();
        assertEquals(0x01A6, m.word(0x00));
        d.setAlsInterruptChannel(false);
        assertEquals(0x0186, m.word(0x00));
        d.setAlsInterruptChannel(true);
        assertEquals(0x01A6, m.word(0x00));
        assertThrows(IllegalArgumentException.class, () -> d.setAlsIntegrationTime(80));
        assertThrows(IllegalArgumentException.class, () -> d.setAlsPersistence(3));
        m.words.put(0x00, 0x01C0);
        assertEquals(400, d.getAlsIntegrationTime());
        d.setAlsThresholds(100, 50000);
        assertEquals(100, m.word(0x02));
        assertEquals(50000, m.word(0x01));
        assertArrayEquals(new int[]{100, 50000}, d.getAlsThresholds());
        assertThrows(IllegalArgumentException.class, () -> d.setAlsThresholds(0, 65536));
    }

    @Test
    void psConf12Fields() throws IOException {
        WordMock m = new WordMock();
        Vcnl4200Full d = full(m);
        m.words.put(0x03, 0x0B3A);
        d.setPsDuty(160);
        assertEquals(0x0B3A, m.word(0x03));
        d.setPsDuty(1280);
        assertEquals(0x0BFA, m.word(0x03));
        d.setPsIntegrationTime(1.5);
        assertEquals(0x0BF2, m.word(0x03));
        d.setPsIntegrationTime(9);
        assertEquals(0x0BFA, m.word(0x03));
        d.setPsPersistence(2);
        assertEquals(0x0BDA, m.word(0x03));
        d.setPsResolution(12);
        assertEquals(0x03DA, m.word(0x03));
        d.setPsResolution(16);
        assertEquals(0x0BDA, m.word(0x03));
        d.psDisable();
        assertEquals(0x0BDB, m.word(0x03));
        d.psEnable();
        assertEquals(0x0BDA, m.word(0x03));
        assertThrows(IllegalArgumentException.class, () -> d.setPsDuty(40));
        assertThrows(IllegalArgumentException.class, () -> d.setPsIntegrationTime(2.5));
        assertThrows(IllegalArgumentException.class, () -> d.setPsPersistence(5));
        assertThrows(IllegalArgumentException.class, () -> d.setPsResolution(14));
    }

    @Test
    void psConf3MsFields() throws IOException {
        WordMock m = new WordMock();
        Vcnl4200Full d = full(m);
        m.words.put(0x04, 0x1F1B);
        d.setPsMultiPulse(8);
        assertEquals(0x1F7B, m.word(0x04));
        d.setLedCurrent(75);
        assertEquals(0x197B, m.word(0x04));
        d.setPsSunlight(false);
        assertEquals(0x0178, m.word(0x04));
        d.setPsSunlight(true, true, true, true);
        assertEquals(0x197B, m.word(0x04));
        d.setPsSunlight(true, false, false, true);
        assertEquals(0x0979, m.word(0x04));
        d.setPsSmartPersistence(false);
        assertEquals(0x0969, m.word(0x04));
        d.setPsActiveForce(false);
        assertEquals(0x0961, m.word(0x04));
        d.setPsLogicOutput(true);
        assertEquals(0x2961, m.word(0x04));
        d.setPsLogicOutput(false);
        assertEquals(0x0961, m.word(0x04));
        assertThrows(IllegalArgumentException.class, () -> d.setPsMultiPulse(3));
        assertThrows(IllegalArgumentException.class, () -> d.setLedCurrent(60));
    }

    @Test
    void triggerAndThresholds() throws IOException {
        WordMock m = new WordMock();
        Vcnl4200Full d = full(m);
        m.words.put(0x08, 4321);
        d.setPsActiveForce(true);
        assertEquals(4321, d.triggerPs());
        assertEquals(0x000C, m.word(0x04));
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
        Vcnl4200Full d = full(m);
        m.words.put(0x0D, 0xF300);
        assertEquals(0x1058, d.deviceId());
        assertEquals(0xF3, d.status());
        assertEquals(0, d.status());
        assertEquals(0x80, Vcnl4200Minimal.FLAG_PS_SATURATED);
        assertEquals(0x40, Vcnl4200Minimal.FLAG_SUNLIGHT_PROTECT);
        m.words.put(0x00, 0x0140);
        m.words.put(0x03, 0x0800);
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH);
        assertEquals(0x0142, m.word(0x00));
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE);
        assertEquals(0x0900, m.word(0x03));
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_AWAY);
        assertEquals(0x0B00, m.word(0x03));
        d.disableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE);
        assertEquals(0x0A00, m.word(0x03));
        d.disableInterrupt(Vcnl4200Minimal.SOURCE_ALS_LOW | Vcnl4200Minimal.SOURCE_PS_AWAY);
        assertEquals(0x0140, m.word(0x00));
        assertEquals(0x0800, m.word(0x03));
        assertThrows(IllegalArgumentException.class, () -> d.enableInterrupt(0x04));
        assertThrows(IllegalArgumentException.class, () -> d.enableInterrupt(0));
        d.setPsLogicOutput(true);
        assertThrows(IllegalStateException.class, () -> d.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_LOW));
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE);
        assertEquals(0x0100, m.word(0x03) & 0x0100);
    }

    @Test
    void interruptDelivery() throws IOException {
        WordMock m = new WordMock();
        FakePin pin = new FakePin();
        m.pin = pin;
        Vcnl4200Full d = full(m);
        m.words.put(0x0D, 0x0200);
        assertEquals(0x02, d.pollInterrupt());
        List<Integer> got = new ArrayList<>();
        d.onInterrupt(got::add);
        m.words.put(0x0D, 0x1100);
        pin.handler.onEdge();
        pin.handler.onEdge();
        assertEquals(List.of(0x11), got);
        d.offInterrupt();
        assertNull(pin.handler);
    }
}
