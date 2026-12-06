package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TMP007Test {

    /**
     * Pointer-addressed 16-bit register file: every TMP007 register is one big-endian word, which
     * would overlap in the shared mock's byte-slot model. Each pointer owns its bytes here.
     */
    static class PointerMock extends MockConnection {
        final Map<Integer, byte[]> regs = new ConcurrentHashMap<>();
        final List<byte[]> log = new CopyOnWriteArrayList<>();

        PointerMock() {
            set(0x1F, 0x0078);
            set(0x02, 0x1140);
            set(0x04, 0x4000);
            set(0x05, 0x0000);
        }

        void set(int reg, int w) {
            regs.put(reg, new byte[]{(byte) (w >> 8), (byte) w});
        }

        int word(int reg) {
            byte[] b = regs.getOrDefault(reg, new byte[]{0, 0});
            return ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
        }

        @Override
        public void write(byte[] data) throws IOException {
            log.add(data.clone());
            if (data.length == 3) set(data[0] & 0xFF, ((data[1] & 0xFF) << 8) | (data[2] & 0xFF));
        }

        @Override
        public byte[] writeRead(byte[] data, int n) throws IOException {
            log.add(data.clone());
            int w = word(data[0] & 0xFF);
            return java.util.Arrays.copyOf(new byte[]{(byte) (w >> 8), (byte) w}, n);
        }
    }

    @Test
    void constructionReadsDeviceIdOnly() throws IOException {
        PointerMock m = new PointerMock();
        new TMP007Minimal(m);
        assertEquals(1, m.log.size());
        assertArrayEquals(new byte[]{0x1F}, m.log.get(0));
    }

    @Test
    void wrongDeviceIdFails() {
        PointerMock m = new PointerMock();
        m.set(0x1F, 0);
        assertThrows(IOException.class, () -> new TMP007Minimal(m));
    }

    @Test
    void temperatureDecoding() throws IOException {
        PointerMock m = new PointerMock();
        TMP007Minimal s = new TMP007Minimal(m);
        m.set(0x03, 0x0C80);
        assertEquals(25.0, s.objectTemperature(), 1e-12);
        m.set(0x03, 0x3200);
        assertEquals(100.0, s.objectTemperature(), 1e-12);
        m.set(0x03, 0xE000);
        assertEquals(-64.0, s.objectTemperature(), 1e-12);
        m.set(0x03, 0xFFFC);
        assertEquals(-0.03125, s.objectTemperature(), 1e-12);
        m.set(0x01, 0x0C80);
        assertEquals(25.0, s.dieTemperature(), 1e-12);
        m.set(0x03, 0x3201);
        assertThrows(IllegalStateException.class, s::objectTemperature);
    }

    @Test
    void configReadModifyWrite() throws IOException {
        PointerMock m = new PointerMock();
        TMP007Full s = new TMP007Full(m);
        s.setConversionRate(3);
        assertEquals(0x1140 | (3 << 9), m.word(0x02));
        assertEquals(2.01, s.conversionTime(), 1e-12);
        s.setConversionRate(7);
        assertEquals(0x1140 | (7 << 9), m.word(0x02));
        assertThrows(IllegalArgumentException.class, () -> s.setConversionRate(8));
        s.setTransientCorrection(false);
        assertEquals(0, m.word(0x02) & 0x0040);
        s.setAlertMode(true);
        assertEquals(0x0020, m.word(0x02) & 0x0020);
        s.powerDown();
        assertEquals(0, m.word(0x02) & 0x1000);
        s.powerUp();
        assertEquals(0x1000, m.word(0x02) & 0x1000);
        m.log.clear();
        s.reset();
        assertArrayEquals(new byte[]{0x02, (byte) 0x80, 0x00}, m.log.get(0));
        assertArrayEquals(new byte[]{0x1F}, m.log.get(m.log.size() - 1));
    }

    @Test
    void rawAndStatus() throws IOException {
        PointerMock m = new PointerMock();
        TMP007Full s = new TMP007Full(m);
        m.set(0x03, 0x3200);
        m.set(0x01, 0x1900);
        m.set(0x00, 0x0100);
        assertEquals(0x0C80, s.objectTemperatureRaw());
        assertEquals(0x0640, s.dieTemperatureRaw());
        assertEquals(256 * 156.25e-9, s.sensorVoltage(), 1e-15);
        m.set(0x00, 0xFF00);
        assertEquals(-256 * 156.25e-9, s.sensorVoltage(), 1e-15);
        assertTrue(s.dataValid());
        m.set(0x03, 0x3201);
        assertFalse(s.dataValid());
        assertTrue(s.dataReady());
        m.set(0x04, 0xE200);
        assertEquals(0xE200, s.readStatus());
        assertEquals(0x0078, s.deviceId());
    }

    @Test
    void limits() throws IOException {
        PointerMock m = new PointerMock();
        TMP007Full s = new TMP007Full(m);
        s.setObjectLimits(20.0, 40.0);
        assertEquals(40 << 6, m.word(0x07));
        assertEquals(80 << 6, m.word(0x06));
        assertArrayEquals(new double[]{20.0, 40.0}, s.getObjectLimits());
        s.setDieLimits(-10.0, 85.5);
        assertEquals((-20 & 0x3FF) << 6, m.word(0x09));
        assertEquals(171 << 6, m.word(0x08));
        assertArrayEquals(new double[]{-10.0, 85.5}, s.getDieLimits());
        s.setObjectLimits(-300, 300);
        assertArrayEquals(new double[]{-256.0, 255.5}, s.getObjectLimits());
        s.setObjectLimits(0.24, 0.26);
        assertArrayEquals(new double[]{0.0, 0.5}, s.getObjectLimits());
    }

    @Test
    void coefficients() throws IOException {
        PointerMock m = new PointerMock();
        TMP007Full s = new TMP007Full(m);
        m.set(0x0A, 0x260E);
        m.set(0x0C, 0xFF9B);
        m.set(0x10, 0xFFF0);
        Map<String, Double> co = s.getCoefficients();
        assertEquals(9, co.size());
        assertEquals(0x260E * 4.5475e-18, co.get("S0"), 1e-24);
        assertEquals(-101 * 5.96e-08, co.get("A2"), 1e-15);
        assertEquals(-4.768e-02, co.get("C2"), 1e-12);
        s.setCoefficients(Map.of("A1", 0.001, "C2", -0.0477));
        assertEquals((int) Math.round(0.001 / 3.815e-06), m.word(0x0B));
        assertEquals((-1 & 0xFFF) << 4, m.word(0x10));
        assertThrows(IllegalArgumentException.class, () -> s.setCoefficients(Map.of("X1", 1.0)));
    }

    @Test
    void interruptMask() throws IOException {
        PointerMock m = new PointerMock();
        TMP007Full s = new TMP007Full(m);
        s.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH);
        assertEquals(0xA000, m.word(0x05));
        s.enableInterrupt(TMP007Full.SOURCE_OBJECT_LOW | TMP007Full.SOURCE_DATA_INVALID);
        assertEquals(0xB200, m.word(0x05));
        s.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH);
        assertEquals(0x9200, m.word(0x05));
        for (int bad : new int[]{0, 0x0001, 0x8000}) {
            assertThrows(IllegalArgumentException.class, () -> s.enableInterrupt(bad));
        }
        m.set(0x04, 0xA000);
        assertEquals(0xA000, s.pollInterrupt());
    }
}
