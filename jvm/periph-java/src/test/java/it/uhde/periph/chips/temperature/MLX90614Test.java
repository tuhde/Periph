package it.uhde.periph.chips.temperature;

import it.uhde.periph.connection.MockConnection;
import it.uhde.periph.connection.OutputPin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MLX90614Test {

    /** MLX90614 model: RAM/EEPROM words, flags and a PEC on every transfer. */
    static class SMBusMock extends MockConnection {
        final int sa;
        final Map<Integer, Integer> ram = new HashMap<>(Map.of(0x04, 0x0010, 0x05, 0x8020, 0x06, 0x3AD2, 0x07, 0x3AD2, 0x08, 0x3B00));
        final Map<Integer, Integer> eeprom = new HashMap<>(Map.of(0x00, 0x9993, 0x01, 0x62E3, 0x04, 0xFFFF, 0x05, 0x9FB4,
                0x0E, 0xBE5A, 0x1C, 0x1111, 0x1D, 0x2222, 0x1E, 0x3333, 0x1F, 0x4444));
        final List<byte[]> log = new ArrayList<>();
        final List<int[]> eeWrites = new ArrayList<>();
        boolean corrupt, stuck;

        SMBusMock(int sa) { this.sa = sa; }
        SMBusMock() { this(0x5A); }

        int word(int cmd) {
            if (cmd == 0xF0) return 0x0010;
            if (cmd < 0x20) return ram.getOrDefault(cmd, 0);
            return eeprom.getOrDefault(cmd - 0x20, 0);
        }

        @Override
        public void write(byte[] data) throws IOException {
            log.add(data.clone());
            int cmd = data[0] & 0xFF;
            if (data.length == 4 && cmd >= 0x20 && cmd < 0x40 && !stuck) {
                int lsb = data[1] & 0xFF, msb = data[2] & 0xFF;
                if ((data[3] & 0xFF) != MLX90614Minimal.crc8(sa << 1, cmd, lsb, msb)) throw new IOException("bad PEC");
                eeprom.put(cmd - 0x20, lsb | (msb << 8));
                eeWrites.add(new int[]{cmd - 0x20, lsb | (msb << 8)});
            }
        }

        @Override
        public byte[] writeRead(byte[] data, int n) {
            log.add(data.clone());
            int cmd = data[0] & 0xFF, w = word(cmd);
            int pec = MLX90614Minimal.crc8(sa << 1, cmd, (sa << 1) | 1, w & 0xFF, w >> 8);
            if (corrupt) pec ^= 1;
            return Arrays.copyOf(new byte[]{(byte) w, (byte) (w >> 8), (byte) pec}, n);
        }

        byte[] last() { return log.get(log.size() - 1); }
    }

    static class RecordingPin implements OutputPin {
        final List<Boolean> levels = new ArrayList<>();
        @Override public void set(boolean high) { levels.add(high); }
        @Override public void close() {}
    }

    @BeforeAll
    static void noWaits() {
        MLX90614Full.eepromWaitMs = 0;
        MLX90614Full.wakeLowMs = 0;
        MLX90614Full.wakeValidMs = 0;
    }

    @Test
    void pecDatasheetExamples() {
        assertEquals(0x30, MLX90614Minimal.crc8(0xB4, 0x07, 0xB5, 0xD2, 0x3A));
        assertEquals(0x48, MLX90614Minimal.crc8(0xB4, 0x22, 0x07, 0xC8));
        assertEquals(0xE8, MLX90614Minimal.crc8(0xB4, 0xFF));
    }

    @Test
    void objectTemperatureAndErrors() throws IOException {
        SMBusMock m = new SMBusMock();
        MLX90614Minimal s = new MLX90614Minimal(m);
        assertTrue(m.log.isEmpty());
        assertEquals(0x3AD2 * 0.02 - 273.15, s.readObjectTemperature(), 1e-9);
        assertArrayEquals(new byte[]{0x07}, m.last());
        m.ram.put(0x07, 0x27AD);
        assertEquals(-70.01, s.readObjectTemperature(), 0.005);
        m.ram.put(0x07, 0x7FFF);
        assertEquals(382.19, s.readObjectTemperature(), 0.005);
        m.ram.put(0x07, 0x8000);
        assertThrows(IOException.class, s::readObjectTemperature);
        m.ram.put(0x07, 0x3AD2);
        m.corrupt = true;
        assertThrows(IOException.class, s::readObjectTemperature);
    }

    @Test
    void customAddressPec() throws IOException {
        SMBusMock other = new SMBusMock(0x5B);
        new MLX90614Minimal(other, 0x5B).readObjectTemperature();
        assertThrows(IOException.class, () -> new MLX90614Minimal(other).readObjectTemperature());
    }

    @Test
    void fullReads() throws IOException {
        SMBusMock m = new SMBusMock();
        MLX90614Full s = new MLX90614Full(m);
        assertEquals(0x3AD2 * 0.02 - 273.15, s.readAmbientTemperature(), 1e-9);
        assertThrows(IOException.class, s::readObject2Temperature);
        m.eeprom.put(0x05, 0x9FB4 | 0x40);
        assertEquals(0x3B00 * 0.02 - 273.15, s.readObject2Temperature(), 1e-9);
        assertEquals(16, s.readRawIr(1));
        assertEquals(-32, s.readRawIr(2));
        assertThrows(IllegalArgumentException.class, () -> s.readRawIr(0));
        assertEquals(0x3AD2, s.readRam(0x06));
        assertEquals(0x9FF4, s.readEeprom(0x05));
        assertArrayEquals(new byte[]{0x25}, m.last());
        assertThrows(IllegalArgumentException.class, () -> s.readRam(0x20));
        assertEquals(0x0010, s.readFlags());
        assertEquals(0x4444333322221111L, s.readId());
        assertEquals(0x5A, s.getAddress());
    }

    @Test
    void eepromWriteSequenceAndProtection() throws IOException {
        SMBusMock m = new SMBusMock();
        MLX90614Full s = new MLX90614Full(m);
        s.writeEeprom(0x02, 0xC807);
        assertEquals(2, m.eeWrites.size());
        assertArrayEquals(new int[]{2, 0}, m.eeWrites.get(0));
        assertArrayEquals(new int[]{2, 0xC807}, m.eeWrites.get(1));
        assertTrue(m.log.stream().anyMatch(w -> Arrays.equals(w, new byte[]{0x22, 0x07, (byte) 0xC8, 0x48})));
        for (int cell : new int[]{0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20}) {
            assertThrows(IllegalArgumentException.class, () -> s.writeEeprom(cell, 0));
        }
        SMBusMock stuck = new SMBusMock();
        stuck.stuck = true;
        assertThrows(IOException.class, () -> new MLX90614Full(stuck).writeEeprom(0x02, 1));
    }

    @Test
    void settingsMasks() throws IOException {
        SMBusMock m = new SMBusMock();
        MLX90614Full s = new MLX90614Full(m);
        assertEquals(1.0, s.getEmissivity(), 1e-12);
        s.setEmissivity(0.95);
        assertEquals(62258, (int) m.eeprom.get(0x04));
        assertThrows(IllegalArgumentException.class, () -> s.setEmissivity(0.05));
        assertThrows(IllegalArgumentException.class, () -> s.setEmissivity(1.01));
        int filtered = (0x9FB4 & ~0x0707) | 0x0401;
        s.setFilters(128, 1);
        assertEquals(filtered, (int) m.eeprom.get(0x05));
        assertThrows(IllegalArgumentException.class, () -> s.setFilters(64, 0));
        assertThrows(IllegalArgumentException.class, () -> s.setFilters(128, 8));
        s.setGain(3);
        assertEquals((filtered & ~0x3800) | (3 << 11), (int) m.eeprom.get(0x05));
        assertThrows(IllegalArgumentException.class, () -> s.setGain(8));
        assertEquals((int) m.eeprom.get(0x05), s.getConfig());
        s.setAddress(0x5B);
        assertEquals(0xBE5B, (int) m.eeprom.get(0x0E));
        assertThrows(IllegalArgumentException.class, () -> s.setAddress(0x80));
        assertThrows(IllegalArgumentException.class, () -> s.setAddress(0));
        s.setRange(0.0, 50.0);
        assertEquals(27315, (int) m.eeprom.get(0x01));
        assertEquals(32315, (int) m.eeprom.get(0x00));
        double[] r = s.getRange();
        assertEquals(0.0, r[0], 1e-9);
        assertEquals(50.0, r[1], 1e-9);
        assertThrows(IllegalArgumentException.class, () -> s.setRange(50.0, 0.0));
    }

    @Test
    void sleepAndWake() throws IOException {
        SMBusMock m = new SMBusMock();
        RecordingPin pin = new RecordingPin();
        MLX90614Full s = new MLX90614Full(m, 0x5A, pin);
        s.sleep();
        assertArrayEquals(new byte[]{(byte) 0xFF, (byte) 0xE8}, m.last());
        s.wake();
        assertEquals(List.of(false, true), pin.levels);
        assertThrows(IOException.class, () -> new MLX90614Full(m).wake());
    }
}
