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

class STDS75Test {

    /**
     * Pointer-addressed variant of {@link MockConnection}: {@code TEMP}/{@code THYS}/{@code TOS}
     * are 16 bits wide at consecutive pointer values and {@code CONF} is one byte, which would
     * overlap in the shared mock's byte-slot model. Each pointer owns its bytes here.
     */
    static class PointerMock extends MockConnection {
        final Map<Integer, byte[]> regs = new ConcurrentHashMap<>(Map.of(
                0x00, new byte[]{0x00, 0x00}, 0x01, new byte[]{0x00},
                0x02, new byte[]{0x4B, 0x00}, 0x03, new byte[]{0x50, 0x00}));
        final List<byte[]> log = new CopyOnWriteArrayList<>();

        @Override
        public void write(byte[] data) throws IOException {
            log.add(data.clone());
            if (data.length > 1) regs.put(data[0] & 0xFF, java.util.Arrays.copyOfRange(data, 1, data.length));
        }

        @Override
        public byte[] writeRead(byte[] data, int n) throws IOException {
            log.add(data.clone());
            byte[] r = regs.getOrDefault(data[0] & 0xFF, new byte[0]);
            byte[] out = new byte[n];
            System.arraycopy(r, 0, out, 0, Math.min(n, r.length));
            return out;
        }

        void temp(int w) {
            regs.put(0x00, new byte[]{(byte) (w >> 8), (byte) w});
        }

        int word(int reg) {
            byte[] b = regs.get(reg);
            return ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
        }

        int conf() {
            return regs.get(0x01)[0] & 0xFF;
        }
    }

    @Test
    void minimalMakesNoBusAccess() {
        PointerMock m = new PointerMock();
        new STDS75Minimal(m);
        assertTrue(m.log.isEmpty());
    }

    @Test
    void temperatureDecoding() throws IOException {
        PointerMock m = new PointerMock();
        STDS75Minimal s = new STDS75Minimal(m);
        double[][] cases = {{0x7D00, 125000}, {0x1900, 25000}, {0x0A20, 10125}, {0x0080, 500}, {0x0010, 62.5},
                {0x0000, 0}, {0xFF80, -500}, {0xE700, -25000}, {0xC900, -55000}};
        for (double[] c : cases) {
            m.temp((int) c[0]);
            assertEquals(c[1] / 1000.0, s.readTemperature(), 1e-9, String.format("0x%04X", (int) c[0]));
        }
        assertArrayEquals(new byte[]{0x00}, m.log.get(m.log.size() - 1));
    }

    @Test
    void fullReadsConfAndRaw() throws IOException {
        PointerMock m = new PointerMock();
        m.regs.put(0x01, new byte[]{(byte) 0xFA});
        STDS75Full s = new STDS75Full(m);
        assertEquals(1, m.log.size());
        assertArrayEquals(new byte[]{0x01}, m.log.get(0));
        m.temp(0x1900);
        assertEquals(0x1900, s.readRaw());
        m.temp(0xC900);
        assertEquals(-0x3700, s.readRaw());
        assertEquals(0xFA, s.readConfig());
    }

    @Test
    void confReadModifyWrite() throws IOException {
        PointerMock m = new PointerMock();
        STDS75Full s = new STDS75Full(m);
        int[][] res = {{10, 0x20}, {11, 0x40}, {12, 0x60}, {9, 0x00}};
        double[] tc = {0.3, 0.6, 1.2, 0.15};
        for (int i = 0; i < res.length; i++) {
            s.setResolution(res[i][0]);
            assertEquals(res[i][1], m.conf());
            assertEquals(res[i][0], s.getResolution());
            assertEquals(tc[i], s.conversionTime(), 1e-9);
        }
        assertThrows(IllegalArgumentException.class, () -> s.setResolution(8));
        assertThrows(IllegalArgumentException.class, () -> s.setResolution(13));
        int[][] fq = {{6, 0x18}, {4, 0x10}, {2, 0x08}, {1, 0x00}};
        for (int[] c : fq) {
            s.setFaultTolerance(c[0]);
            assertEquals(c[1], m.conf());
        }
        int before = m.log.size();
        assertThrows(IllegalArgumentException.class, () -> s.setFaultTolerance(3));
        assertEquals(before, m.log.size());
        s.setPolarity(true);
        assertEquals(0x04, m.conf());
        s.setThermostatMode(true);
        assertEquals(0x06, m.conf());
        s.setResolution(12);
        assertEquals(0x66, m.conf());
        s.shutdown();
        assertEquals(0x67, m.conf());
        m.log.clear();
        assertTrue(s.isShutdown());
        assertEquals(1, m.log.size());
        s.wake();
        assertEquals(0x66, m.conf());
        assertFalse(s.isShutdown());
        s.setPolarity(false);
        s.setThermostatMode(false);
        s.setResolution(9);
        assertEquals(0x00, m.conf());
        m.log.clear();
        s.setFaultTolerance(2);
        assertEquals(1, m.log.size());
        assertArrayEquals(new byte[]{0x01, 0x08}, m.log.get(0));
        s.writeConfig(0xFF);
        assertEquals(0x7F, m.conf());
        m.regs.put(0x01, new byte[]{0x01});
        s.readConfig();
        s.setThermostatMode(true);
        assertEquals(0x03, m.conf());
    }

    @Test
    void limits() throws IOException {
        PointerMock m = new PointerMock();
        STDS75Full s = new STDS75Full(m);
        assertEquals(80.0, s.getTos(), 0.0);
        assertEquals(75.0, s.getThys(), 0.0);
        s.setTos(80.0);
        assertEquals(0x5000, m.word(0x03));
        s.setThys(75.0);
        assertEquals(0x4B00, m.word(0x02));
        s.setTos(30.0625);
        assertEquals(0x1E10, m.word(0x03));
        assertEquals(30.0625, s.getTos(), 0.0);
        s.setTos(30.03);
        assertEquals(30.0, s.getTos(), 0.0);
        s.setTos(30.04);
        assertEquals(30.0625, s.getTos(), 0.0);
        s.setThys(-25.0);
        assertEquals(0xE700, m.word(0x02));
        assertEquals(-25.0, s.getThys(), 0.0);
        s.setThys(-10.5);
        assertEquals(-10.5, s.getThys(), 0.0);
        s.setTos(500.0);
        assertEquals(0x7D00, m.word(0x03));
        s.setTos(-500.0);
        assertEquals(0xC900, m.word(0x03));
        assertEquals(-55.0, s.getTos(), 0.0);
        m.regs.put(0x03, new byte[]{0x50, 0x0F});
        assertEquals(80.0, s.getTos(), 0.0);
    }

    @Test
    void pollInterruptModelsHysteresis() throws IOException {
        PointerMock m = new PointerMock();
        STDS75Full s = new STDS75Full(m);
        s.setTos(30.0);
        s.setThys(28.0);
        int[][] steps = {{25, 0}, {30, 0}, {31, 1}, {29, 1}, {28, 0}, {29, 0}};
        for (int[] c : steps) {
            m.temp(c[0] << 8);
            m.log.clear();
            assertEquals(c[1] == 1, s.pollInterrupt(), c[0] + " °C");
            assertArrayEquals(new byte[]{0x00}, m.log.get(0));
        }
    }
}
