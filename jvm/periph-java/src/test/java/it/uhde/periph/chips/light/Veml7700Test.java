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

class Veml7700Test {

    /** One 16-bit word per command code (low byte first on the bus). */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = new HashMap<>();
        /** When positive, the ALS count follows this illuminance at the configured gain/IT. */
        double lux = 0;

        WordMock() {
            words.put(0x00, 0x0001);
            words.put(0x07, 0xC481);
        }

        int word(int cmd) {
            return words.getOrDefault(cmd, 0);
        }

        @Override
        public byte[] read(int reg, int length) throws IOException {
            super.read(reg, length);
            if (reg == 0x04 && lux > 0) {
                int conf = word(0x00);
                double gain = new double[]{1, 2, 0.125, 0.25}[(conf >> 11) & 3];
                int it = Map.of(12, 25, 8, 50, 0, 100, 1, 200, 2, 400, 3, 800).get((conf >> 6) & 15);
                words.put(0x04, (int) Math.min(65535, lux / Veml7700Minimal.resolutionFor(gain, it)));
            }
            int w = word(reg);
            return new byte[]{(byte) w, (byte) (w >> 8)};
        }

        @Override
        public void write(int reg, byte[] data) throws IOException {
            super.write(reg, data);
            words.put(reg, (data[0] & 0xFF) | ((data[1] & 0xFF) << 8));
        }
    }

    @BeforeAll
    static void noWait() {
        Veml7700Minimal.waitPercent = 0;   // skip the waits
    }

    @Test
    void initSequence() throws IOException {
        WordMock m = new WordMock();
        m.words.put(0x03, 0x0007);
        new Veml7700Minimal(m);
        assertArrayEquals(new byte[]{0x07}, m.writes().get(0));
        assertArrayEquals(new byte[]{0x00, 0x00, 0x00}, m.writes().get(1));
        assertArrayEquals(new byte[]{0x03, 0x00, 0x00}, m.writes().get(2));
        WordMock option = new WordMock();
        option.words.put(0x07, 0xD481);
        new Veml7700Minimal(option);
        WordMock bad = new WordMock();
        bad.words.put(0x07, 0x0026);
        assertThrows(IOException.class, () -> new Veml7700Minimal(bad));
    }

    @Test
    void luxResolutionAndChannels() throws IOException {
        WordMock m = new WordMock();
        m.words.put(0x04, 1000);
        m.words.put(0x05, 0x1357);
        Veml7700Full d = new Veml7700Full(m);
        assertEquals(67.2, d.readLux(), 1e-9);
        assertEquals(0.0042, Veml7700Minimal.resolutionFor(2, 800), 1e-12);
        assertEquals(0.0336, Veml7700Minimal.resolutionFor(2, 100), 1e-12);
        assertEquals(0.0672, Veml7700Minimal.resolutionFor(1, 100), 1e-12);
        assertEquals(2.1504, Veml7700Minimal.resolutionFor(0.125, 25), 1e-12);
        assertEquals(1000, d.readRaw());
        assertEquals(0x1357, d.readWhite());
        assertEquals(0xC481, d.readId());
    }

    @Test
    void gainAndIntegrationTime() throws IOException {
        WordMock m = new WordMock();
        m.words.put(0x04, 1000);
        Veml7700Full d = new Veml7700Full(m);
        d.setPersistence(8);
        d.enableThresholdFlags(true);
        double[] gains = {2, 0.125, 0.25, 1};
        int[] gainCodes = {1, 2, 3, 0};
        for (int i = 0; i < 4; i++) {
            d.setGain(gains[i]);
            assertEquals((gainCodes[i] << 11) | 0x0032, m.word(0x00));
            assertEquals(gains[i], d.getGain());
        }
        int[] its = {25, 50, 200, 400, 800, 100};
        int[] itCodes = {12, 8, 1, 2, 3, 0};
        for (int i = 0; i < 6; i++) {
            d.setIntegrationTime(its[i]);
            assertEquals((itCodes[i] << 6) | 0x0032, m.word(0x00));
            assertEquals(its[i], d.getIntegrationTime());
        }
        d.setGain(2);
        d.setIntegrationTime(800);
        assertEquals(0x08F2, m.word(0x00));
        assertEquals(0.0042, d.resolution(), 1e-12);
        assertEquals(4.2, d.readLux(), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> d.setGain(4));
        assertThrows(IllegalArgumentException.class, () -> d.setIntegrationTime(150));
        assertEquals(0x08F2, m.word(0x00));
    }

    @Test
    void persistenceFlagsPowerAndThresholds() throws IOException {
        WordMock m = new WordMock();
        Veml7700Full d = new Veml7700Full(m);
        d.setGain(0.25);
        int[] counts = {2, 4, 8, 1};
        int[] codes = {1, 2, 3, 0};
        for (int i = 0; i < 4; i++) {
            d.setPersistence(counts[i]);
            assertEquals(0x1800 | (codes[i] << 4), m.word(0x00));
        }
        assertThrows(IllegalArgumentException.class, () -> d.setPersistence(3));
        d.enableThresholdFlags(true);
        assertEquals(0x1802, m.word(0x00));
        d.shutdown();
        assertEquals(0x1803, m.word(0x00));
        d.wake();
        assertEquals(0x1802, m.word(0x00));
        d.enableThresholdFlags(false);
        assertEquals(0x1800, m.word(0x00));
        for (int mode = 1; mode <= 4; mode++) {
            d.setPowerSaving(mode);
            assertEquals(((mode - 1) << 1) | 1, m.word(0x03));
        }
        d.setPowerSaving(3, false);
        assertEquals(0x0004, m.word(0x03));
        assertThrows(IllegalArgumentException.class, () -> d.setPowerSaving(0));
        assertThrows(IllegalArgumentException.class, () -> d.setPowerSaving(5));

        d.setThresholds(0x0102, 0xFEDC);
        assertEquals(0x0102, m.word(0x02));
        assertEquals(0xFEDC, m.word(0x01));
        assertEquals(new Veml7700Full.Thresholds(0x0102, 0xFEDC), d.getThresholds());
        assertThrows(IllegalArgumentException.class, () -> d.setThresholds(-1, 10));
        assertThrows(IllegalArgumentException.class, () -> d.setThresholds(0, 0x10000));
        m.words.put(0x06, 0xFFFF);
        assertEquals(0xC000, d.readInterruptFlags());
    }

    @Test
    void autoRange() throws IOException {
        double[][] cases = {{1000, 1, 100}, {10, 2, 400}, {30000, 0.25, 25}, {0.001, 2, 800}, {500000, 0.125, 25}};
        for (double[] c : cases) {
            WordMock m = new WordMock();
            m.lux = c[0];
            Veml7700Full d = new Veml7700Full(m);
            double lux = d.autoRange();
            assertEquals(c[1], d.getGain(), "gain at " + c[0] + " lx");
            assertEquals((int) c[2], d.getIntegrationTime(), "integration time at " + c[0] + " lx");
            if (c[0] >= 10 && c[0] < 100000) assertEquals(c[0], lux, c[0] * 1e-3);
        }
    }
}
