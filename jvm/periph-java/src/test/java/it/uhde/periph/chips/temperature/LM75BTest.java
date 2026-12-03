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

class LM75BTest {

    /**
     * Pointer-addressed variant of {@link MockConnection}: {@code Temp}/{@code Thyst}/{@code Tos}
     * are 16 bits wide at consecutive pointer values and {@code Conf} is one byte, which would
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
        new LM75BMinimal(m);
        assertTrue(m.log.isEmpty());
    }

    @Test
    void temperatureDecoding() throws IOException {
        PointerMock m = new PointerMock();
        LM75BMinimal s = new LM75BMinimal(m);
        int[][] cases = {{0x7D00, 125000}, {0x1900, 25000}, {0x0020, 125}, {0x0000, 0}, {0xFFE0, -125},
                {0xE700, -25000}, {0xC900, -55000}, {0x649 << 5, -54875}, {0x191F, 25000}};
        for (int[] c : cases) {
            m.temp(c[0]);
            assertEquals(c[1] / 1000.0, s.readTemperature(), 0.0, String.format("0x%04X", c[0]));
        }
        assertArrayEquals(new byte[]{0x00}, m.log.get(m.log.size() - 1));
    }

    @Test
    void fullReadsConfAndRaw() throws IOException {
        PointerMock m = new PointerMock();
        m.regs.put(0x01, new byte[]{(byte) 0xFA});
        LM75BFull s = new LM75BFull(m);
        assertEquals(1, m.log.size());
        assertArrayEquals(new byte[]{0x01}, m.log.get(0));
        m.temp(0x1900);
        assertEquals(200, s.readRaw());
        m.temp(0xC900);
        assertEquals(-440, s.readRaw());
        assertEquals(0xFA, s.readConfig());
    }

    @Test
    void confReadModifyWrite() throws IOException {
        PointerMock m = new PointerMock();
        LM75BFull s = new LM75BFull(m);
        int[][] fq = {{6, 0x18}, {4, 0x10}, {2, 0x08}, {1, 0x00}};
        for (int[] c : fq) {
            s.setFaultQueue(c[0]);
            assertEquals(c[1], m.conf());
        }
        int before = m.log.size();
        assertThrows(IllegalArgumentException.class, () -> s.setFaultQueue(3));
        assertEquals(before, m.log.size());
        s.setOsPolarity(true);
        assertEquals(0x04, m.conf());
        s.setOsMode(true);
        assertEquals(0x06, m.conf());
        s.shutdown();
        assertEquals(0x07, m.conf());
        m.log.clear();
        assertTrue(s.isShutdown());
        assertEquals(1, m.log.size());
        s.wake();
        assertEquals(0x06, m.conf());
        assertFalse(s.isShutdown());
        s.setOsPolarity(false);
        s.setOsMode(false);
        assertEquals(0x00, m.conf());
        m.log.clear();
        s.setFaultQueue(2);
        assertEquals(1, m.log.size());
        assertArrayEquals(new byte[]{0x01, 0x08}, m.log.get(0));
        s.writeConfig(0xFF);
        assertEquals(0x1F, m.conf());
        m.regs.put(0x01, new byte[]{0x01});
        s.readConfig();
        s.setOsMode(true);
        assertEquals(0x03, m.conf());
    }

    @Test
    void limits() throws IOException {
        PointerMock m = new PointerMock();
        LM75BFull s = new LM75BFull(m);
        assertEquals(80.0, s.getTos(), 0.0);
        assertEquals(75.0, s.getThyst(), 0.0);
        s.setTos(80.0);
        assertEquals(0x5000, m.word(0x03));
        s.setThyst(75.0);
        assertEquals(0x4B00, m.word(0x02));
        s.setTos(30.3);
        assertEquals(30.5, s.getTos(), 0.0);
        s.setTos(30.8);
        assertEquals(31.0, s.getTos(), 0.0);
        s.setThyst(-25.0);
        assertEquals(0xE700, m.word(0x02));
        assertEquals(-25.0, s.getThyst(), 0.0);
        s.setThyst(-10.5);
        assertEquals(-10.5, s.getThyst(), 0.0);
        s.setTos(500.0);
        assertEquals(0x7D00, m.word(0x03));
        s.setTos(-500.0);
        assertEquals(0xC900, m.word(0x03));
        assertEquals(-55.0, s.getTos(), 0.0);
        m.regs.put(0x03, new byte[]{0x50, 0x7F});
        assertEquals(80.0, s.getTos(), 0.0);
    }

    @Test
    void pollInterruptModelsHysteresis() throws IOException {
        PointerMock m = new PointerMock();
        LM75BFull s = new LM75BFull(m);
        s.setTos(30.0);
        s.setThyst(28.0);
        int[][] steps = {{25, 0}, {30, 0}, {31, 1}, {29, 1}, {28, 0}, {29, 0}};
        for (int[] c : steps) {
            m.temp(c[0] << 8);
            m.log.clear();
            assertEquals(c[1] == 1, s.pollInterrupt(), c[0] + " °C");
            assertArrayEquals(new byte[]{0x00}, m.log.get(0));
        }
    }
}
