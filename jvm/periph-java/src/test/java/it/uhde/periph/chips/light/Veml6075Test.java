package it.uhde.periph.chips.light;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Veml6075Test {

    /** One 16-bit word per command code (low byte first on the bus). */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = new HashMap<>();

        WordMock() {
            words.put(0x0C, 0x0026);
        }

        int word(int cmd) {
            return words.getOrDefault(cmd, 0);
        }

        void data() {
            words.put(0x07, 1000);
            words.put(0x09, 800);
            words.put(0x0A, 100);
            words.put(0x0B, 50);
        }

        @Override
        public byte[] read(int reg, int length) throws IOException {
            super.read(reg, length);
            int w = word(reg);
            return new byte[]{(byte) w, (byte) (w >> 8)};
        }

        @Override
        public void write(int reg, byte[] data) throws IOException {
            super.write(reg, data);
            words.put(reg, (data[0] & 0xFF) | ((data[1] & 0xFF) << 8));
        }
    }

    static final double EXPECTED;

    static {
        double uvaComp = 1000 - 2.22 * 100 - 1.33 * 50;
        double uvbComp = 800 - 2.95 * 100 - 1.74 * 50;
        EXPECTED = (uvaComp * 0.001461 + uvbComp * 0.002591) / 2;
    }

    @BeforeAll
    static void noWait() {
        Veml6075Minimal.waitPercent = 0;   // skip the waits
    }

    @Test
    void initSequence() throws IOException {
        WordMock m = new WordMock();
        new Veml6075Minimal(m);
        assertArrayEquals(new byte[]{0x0C}, m.writes().get(0));
        assertArrayEquals(new byte[]{0x00, 0x10, 0x00}, m.writes().get(1));
        WordMock masked = new WordMock();
        masked.words.put(0x0C, 0x1026);
        new Veml6075Minimal(masked);
        WordMock bad = new WordMock();
        bad.words.put(0x0C, 0x0086);
        assertThrows(IOException.class, () -> new Veml6075Minimal(bad));
    }

    @Test
    void readAndUvIndex() throws IOException {
        WordMock m = new WordMock();
        m.data();
        Veml6075Full d = new Veml6075Full(m);
        Veml6075Minimal.Reading r = d.read();
        assertEquals(1000, r.uva());
        assertEquals(800, r.uvb());
        assertEquals(EXPECTED, r.uvIndex(), 1e-9);
        assertEquals(EXPECTED, d.readUvIndex(), 1e-9);
        assertEquals(1000, d.readUva());
        assertEquals(800, d.readUvb());
        assertArrayEquals(new int[]{100, 50}, d.readComp());
        assertEquals(new Veml6075Minimal.Channels(1000, 800, 100, 50), d.readAll());
        m.words.put(0x07, 0x1234);
        assertEquals(0x1234, d.readUva());
        m.words.put(0x07, 1000);
        d.setIntegrationTime(200);
        assertEquals(EXPECTED / 2, d.readUvIndex(), 1e-9);
        d.setIntegrationTime(100);
        d.setCompensationCoefficients(1, 2, 3, 4, 0.01, 0.02);
        assertEquals(((1000 - 100 - 100) * 0.01 + (800 - 300 - 200) * 0.02) / 2, d.readUvIndex(), 1e-9);
    }

    @Test
    void irradiance() throws IOException {
        WordMock m = new WordMock();
        m.words.put(0x07, 930);
        m.words.put(0x09, 2100);
        Veml6075Full d = new Veml6075Full(m);
        assertEquals(930 / (0.93 * 2) * 0.01, d.readUvaIrradiance(), 1e-9);
        assertEquals(2100 / (2.1 * 2) * 0.01, d.readUvbIrradiance(), 1e-9);
        d.setIntegrationTime(50);
        assertEquals(10.0, d.readUvaIrradiance(), 1e-9);
    }

    @Test
    void integrationTimeField() throws IOException {
        WordMock m = new WordMock();
        Veml6075Full d = new Veml6075Full(m);
        m.words.put(0x00, 0x0B);
        d.setIntegrationTime(800);
        assertEquals(0x4B, m.word(0x00));
        assertEquals(800, d.getIntegrationTime());
        d.setIntegrationTime(50);
        assertEquals(0x0B, m.word(0x00));
        assertThrows(IllegalArgumentException.class, () -> d.setIntegrationTime(150));
        m.words.put(0x00, 0x50);
        assertThrows(IOException.class, d::getIntegrationTime);
    }

    @Test
    void confBitsKeepNeighbours() throws IOException {
        WordMock m = new WordMock();
        Veml6075Full d = new Veml6075Full(m);
        m.words.put(0x00, 0x33);
        d.setHighDynamic(true);
        assertEquals(0x3B, m.word(0x00));
        d.setHighDynamic(false);
        assertEquals(0x33, m.word(0x00));
        d.powerOn();
        assertEquals(0x32, m.word(0x00));
        d.shutdown();
        assertEquals(0x33, m.word(0x00));
        d.setActiveForce(false);
        assertEquals(0x31, m.word(0x00));
        d.setActiveForce(true);
        assertEquals(0x33, m.word(0x00));
        m.words.put(0x00, 0xFF84);
        d.setHighDynamic(true);
        assertEquals(0x08, m.word(0x00));
    }

    @Test
    void triggerAndDeviceId() throws IOException {
        WordMock m = new WordMock();
        m.data();
        Veml6075Full d = new Veml6075Full(m);
        d.setActiveForce(true);
        assertEquals(new Veml6075Minimal.Channels(1000, 800, 100, 50), d.trigger());
        assertEquals(0x16, m.word(0x00));
        m.words.put(0x0C, 0x1026);
        assertEquals(0x1026, d.deviceId());
    }
}
