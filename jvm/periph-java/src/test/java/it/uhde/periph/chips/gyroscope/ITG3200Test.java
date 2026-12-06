package it.uhde.periph.chips.gyroscope;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ITG3200Test {

    private static int last(MockConnection m, int reg) {
        for (int i = m.writes().size() - 1; i >= 0; i--) {
            byte[] w = m.writes().get(i);
            if (w.length == 2 && (w[0] & 0xFF) == reg) return w[1] & 0xFF;
        }
        return -1;
    }

    private static void put16(MockConnection m, int reg, int v) {
        m.setRegister(reg, (v >> 8) & 0xFF, v & 0xFF);
    }

    private static MockConnection mock() {
        MockConnection m = new MockConnection();
        m.setRegister(0x00, 0x68);
        return m;
    }

    @Test
    void initWritesDefaultsAndReadsRates() throws IOException {
        MockConnection m = mock();
        ITG3200Minimal g = new ITG3200Minimal(m);
        assertEquals(0x18, last(m, 0x16));
        assertEquals(7, last(m, 0x15));
        assertEquals(0x01, last(m, 0x3E));
        put16(m, 0x1D, 14375);
        put16(m, 0x1F, -14375);
        put16(m, 0x21, 0);
        double[] r = g.readGyro();
        assertEquals(1000.0, r[0], 1e-6);
        assertEquals(-1000.0, r[1], 1e-6);
        assertEquals(0.0, r[2], 1e-6);
    }

    @Test
    void temperatureRawAndAll() throws IOException {
        MockConnection m = mock();
        ITG3200Full f = new ITG3200Full(m);
        put16(m, 0x1B, -13200);
        assertEquals(35.0, f.readTemperature(), 1e-9);
        put16(m, 0x1B, 280);
        put16(m, 0x1D, 1438);
        put16(m, 0x1F, 0);
        put16(m, 0x21, -1438);
        assertArrayEquals(new int[]{1438, 0, -1438}, f.readRaw());
        double[] a = f.readAll();
        assertEquals(35.0 + 13480.0 / 280, a[0], 1e-9);
        assertEquals(1438 / 14.375, a[1], 1e-9);
        assertEquals(-1438 / 14.375, a[3], 1e-9);
        assertEquals(0x68, f.whoAmI());
    }

    @Test
    void sampleRateAndDlpf() throws IOException {
        MockConnection m = mock();
        ITG3200Full f = new ITG3200Full(m);
        assertEquals(1000.0, f.getSampleRate(), 1e-9);
        f.setSampleRate(100);
        assertEquals(79, last(m, 0x15));
        assertEquals(100.0, f.getSampleRate(), 1e-9);
        f.setDlpf(42);
        assertEquals(0x1B, last(m, 0x16));
        assertEquals(9, last(m, 0x15));
        f.setSampleRate(1000);
        assertEquals(0, last(m, 0x15));
        f.setDlpf(256);
        assertEquals(0x18, last(m, 0x16));
        assertEquals(7, last(m, 0x15));
        assertThrows(IllegalArgumentException.class, () -> f.setSampleRate(10));
        assertThrows(IllegalArgumentException.class, () -> f.setDlpf(99));
        f.setDlpf(5);
        assertEquals(0x1E, last(m, 0x16));
    }

    @Test
    void powerManagementReadModifyWrite() throws IOException {
        MockConnection m = mock();
        ITG3200Full f = new ITG3200Full(m);
        f.setClockSource(3);
        assertEquals(0x03, last(m, 0x3E));
        f.setStandby(true, false, true);
        assertEquals(0x2B, last(m, 0x3E));
        f.sleep();
        assertEquals(0x6B, last(m, 0x3E));
        f.wake();
        assertEquals(0x2B, last(m, 0x3E));
        f.setStandby(false, false, false);
        assertEquals(0x03, last(m, 0x3E));
        assertThrows(IllegalArgumentException.class, () -> f.setClockSource(6));
        m.writes().clear();
        f.reset();
        assertArrayEquals(new byte[]{0x3E, (byte) 0x80}, m.writes().get(0));
        assertEquals(0x18, last(m, 0x16));
        assertEquals(7, last(m, 0x15));
        assertEquals(0x01, last(m, 0x3E));
    }

    @Test
    void offsetAndCalibration() throws IOException {
        MockConnection m = mock();
        ITG3200Full f = new ITG3200Full(m);
        f.setOffset(1, 2, -3);
        assertArrayEquals(new double[]{1, 2, -3}, f.getOffset(), 0);
        put16(m, 0x1D, 0);
        put16(m, 0x1F, 0);
        put16(m, 0x21, 0);
        assertArrayEquals(new double[]{-1, -2, 3}, f.readGyro(), 1e-9);
        put16(m, 0x1D, 144);
        put16(m, 0x1F, -72);
        put16(m, 0x21, 29);
        double[] off = f.calibrate(2);
        assertEquals(144 / 14.375, off[0], 1e-9);
        assertEquals(-72 / 14.375, off[1], 1e-9);
        assertEquals(29 / 14.375, off[2], 1e-9);
        assertArrayEquals(new double[]{0, 0, 0}, f.readGyro(), 1e-9);
        assertArrayEquals(new int[]{144, -72, 29}, f.readRaw());
        assertThrows(IllegalArgumentException.class, () -> f.calibrate(0));
    }

    @Test
    void interruptConfiguration() throws IOException {
        MockConnection m = mock();
        ITG3200Full f = new ITG3200Full(m);
        f.configureInterrupt(true, true, false, false);
        assertEquals(0xC0, last(m, 0x17));
        f.configureInterrupt(false, false, true, true);
        assertEquals(0x30, last(m, 0x17));
        f.enableInterrupt(ITG3200Full.SOURCE_DATA_READY);
        assertEquals(0x31, last(m, 0x17));
        f.enableInterrupt(ITG3200Full.SOURCE_PLL_READY);
        assertEquals(0x35, last(m, 0x17));
        f.disableInterrupt(ITG3200Full.SOURCE_DATA_READY);
        assertEquals(0x34, last(m, 0x17));
        f.configureInterrupt(false, false, true, false);
        assertEquals(0x24, last(m, 0x17));
        m.setRegister(0x1A, 0x05);
        assertEquals(0x05, f.pollInterrupt());
        m.setRegister(0x1A, 0x00);
        assertEquals(0, f.pollInterrupt());
        assertThrows(IllegalArgumentException.class, () -> f.enableInterrupt(0x02));
        assertTrue(ITG3200Minimal.DEFAULT_ADDRESS == 0x68);
    }
}
