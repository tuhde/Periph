package it.uhde.periph.chips.imu;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LSM6DSLTest {

    static final double G = 9.80665;
    static final double D2R = Math.PI / 180.0;

    /** I²C fake: SW_RESET self-clears, STATUS_REG reports data, self-test shifts the outputs, FIFO_DATA is a queue. */
    static class LsmMock extends MockConnection {
        final Map<Integer, Integer> regs = new HashMap<>();
        final List<int[]> log = new ArrayList<>();
        final Deque<Integer> fifo = new ArrayDeque<>();
        boolean stShift = true;

        LsmMock() {
            regs.put(0x0F, 0x6A);
            regs.put(0x1E, 0x07);
        }

        void set(int reg, int... values) {
            for (int i = 0; i < values.length; i++) regs.put(reg + i, values[i] & 0xFF);
        }

        void setLe(int reg, int... vals) {
            for (int i = 0; i < vals.length; i++) set(reg + 2 * i, vals[i] & 0xFF, (vals[i] >> 8) & 0xFF);
        }

        boolean wrote(int... bytes) {
            for (int[] w : log) if (Arrays.equals(w, bytes)) return true;
            return false;
        }

        /** Last value written to a register, -1 if never written. */
        int last(int reg) {
            int v = -1;
            for (int[] w : log) if (w.length == 2 && w[0] == reg) v = w[1];
            return v;
        }

        int count(int reg) {
            int n = 0;
            for (int[] w : log) if (w.length == 2 && w[0] == reg) n++;
            return n;
        }

        @Override
        public void write(byte[] data) {
            int[] e = new int[data.length];
            for (int i = 0; i < data.length; i++) e[i] = data[i] & 0xFF;
            log.add(e);
            for (int i = 1; i < data.length; i++) regs.put(e[0] + i - 1, e[i]);
            if (data.length == 2 && e[0] == 0x12) regs.put(0x12, e[1] & ~0x01);
            if (data.length == 2 && e[0] == 0x14 && stShift) {
                int on = e[1] & 0x0F;
                if ((on & 0x01) != 0) setLe(0x28, 3278, 3278, 3278);
                else if ((on & 0x04) != 0) setLe(0x22, 4286, 4286, 4286);
                else { setLe(0x28, 0, 0, 0); setLe(0x22, 0, 0, 0); }
            }
        }

        @Override
        public byte[] writeRead(byte[] data, int n) {
            byte[] out = new byte[n];
            int reg = data[0] & 0xFF;
            for (int i = 0; i < n; i++) {
                out[i] = reg == 0x3E ? (byte) (fifo.isEmpty() ? 0 : fifo.poll())
                                     : (byte) (int) regs.getOrDefault(reg + i, 0);
            }
            return out;
        }
    }

    private LsmMock mock;
    private LSM6DSLFull s;

    private void make() throws IOException {
        mock = new LsmMock();
        s = new LSM6DSLFull(mock);
    }

    @Test
    void initSequence() throws IOException {
        make();
        assertArrayEquals(new int[]{0x12, 0x01}, mock.log.get(0));
        assertTrue(mock.wrote(0x12, 0x44));
        assertTrue(mock.wrote(0x10, 0x40));
        assertArrayEquals(new int[]{0x11, 0x40}, mock.log.get(mock.log.size() - 1));
    }

    @Test
    void whoAmIMismatchThrows() {
        MockConnection bad = new MockConnection();
        assertThrows(IOException.class, () -> new LSM6DSLMinimal(bad));
    }

    @Test
    void accelGyroConversion() throws IOException {
        make();
        mock.setLe(0x28, 16384, -8192, 0);
        double[] a = s.accel();
        assertEquals(16384 * 0.061 / 1000 * G, a[0], 1e-3);
        assertEquals(-8192 * 0.061 / 1000 * G, a[1], 1e-3);
        assertEquals(0.0, a[2], 1e-9);
        mock.setLe(0x22, 1000, -2000, 0);
        double[] g = s.gyro();
        assertEquals(1000 * 8.75 / 1000 * D2R, g[0], 1e-4);
        assertEquals(-2000 * 8.75 / 1000 * D2R, g[1], 1e-4);
    }

    @Test
    void rawReadAllTemperature() throws IOException {
        make();
        mock.setLe(0x20, 512, 1, 2, 3, 4, 5, 6);
        LSM6DSLFull.Sample smp = s.readAll();
        assertEquals(27.0, smp.tempC, 1e-3);
        assertEquals(8.75 / 1000 * D2R, smp.gyro[0], 1e-5);
        assertEquals(6 * 0.061 / 1000 * G, smp.accel[2], 1e-5);
        assertEquals(27.0, s.temperature(), 1e-3);
        mock.setLe(0x28, 16384, -8192, 0);
        assertArrayEquals(new int[]{16384, -8192, 0}, s.accelRaw());
        mock.setLe(0x22, 1000, -2000, 0);
        assertArrayEquals(new int[]{1000, -2000, 0}, s.gyroRaw());
        mock.set(0x1E, 0x05);
        boolean[] r = s.dataReady();
        assertTrue(r[0]);
        assertFalse(r[1]);
        assertTrue(r[2]);
    }

    @Test
    void configure() throws IOException {
        make();
        s.configureAccel(3, 6, false);
        assertEquals(0x64, mock.last(0x10));
        mock.setLe(0x28, 1000, 0, 0);
        assertEquals(1000 * 0.488 / 1000 * G, s.accel()[0], 1e-3);
        s.configureAccel(1, 4, false);
        assertEquals(0x48, mock.last(0x10));
        s.configureAccel(0, 11, false);
        assertTrue((mock.last(0x15) & 0x10) != 0);
        s.configureAccel(0, 4, false);
        assertEquals(0, mock.last(0x15) & 0x10);
        s.configureGyro(0, 3, false);
        assertEquals(0x32, mock.last(0x11));
        s.configureGyro(4, 7, true);
        assertEquals(0x7C, mock.last(0x11));
        assertTrue((mock.last(0x16) & 0x80) != 0);
        mock.setLe(0x22, 100, 0, 0);
        assertEquals(100 * 70.0 / 1000 * D2R, s.gyro()[0], 1e-4);
        assertThrows(IllegalArgumentException.class, () -> s.configureAccel(4, 4, false));
        assertThrows(IllegalArgumentException.class, () -> s.configureGyro(5, 4, false));
    }

    @Test
    void filtersTimestampOffsets() throws IOException {
        make();
        s.configureAccelFilters(true, true, true, 2, false, true);
        assertEquals(0x03, mock.last(0x10) & 0x03);
        assertEquals(0xC8, mock.last(0x17));
        assertTrue((mock.last(0x19) & 0x04) != 0);
        s.configureAccelFilters(false, false, false, 0, false, false);
        assertEquals(0, mock.last(0x19) & 0x04);
        s.configureGyroFilters(true, 2, true, 3);
        assertTrue((mock.last(0x13) & 0x02) != 0);
        assertEquals(0x02, mock.last(0x15) & 0x03);
        assertEquals(0x70, mock.last(0x16) & 0x70);
        s.setGyroSleep(true);
        assertTrue((mock.last(0x13) & 0x40) != 0);
        s.enableTimestamp(true, true);
        assertTrue((mock.last(0x19) & 0x20) != 0);
        assertTrue((mock.last(0x5C) & 0x10) != 0);
        mock.set(0x40, 1, 2, 3);
        assertEquals(0x030201, s.timestamp());
        s.resetTimestamp();
        assertEquals(0xAA, mock.last(0x42));
        s.setAccelOffset(G * 0.0625, 0, G * 0.0625);
        assertEquals(64, mock.last(0x73));
        assertEquals(0xC0, mock.last(0x75));
        assertEquals(0, mock.last(0x15) & 0x08);
        s.setAccelOffset(G, 0, 0);
        assertEquals(64, mock.last(0x73));
        assertTrue((mock.last(0x15) & 0x08) != 0);
    }

    @Test
    void fifo() throws IOException {
        make();
        mock.log.clear();
        s.configureFifo(6, 4, 1, 2, 300, true, true);
        assertArrayEquals(new int[]{0x0A, 0}, mock.log.get(0));
        assertEquals(300 & 0xFF, mock.last(0x06));
        assertEquals(0x09, mock.last(0x07));
        assertEquals(0x0A, mock.last(0x08));
        assertEquals(0x88, mock.last(0x09));
        assertEquals(0x26, mock.last(0x0A));
        mock.set(0x3A, 0x03, 0x01, 0x05, 0x01);
        assertEquals(0x103, s.fifoCount());
        assertEquals(0x105, s.fifoPattern());
        mock.set(0x3B, 0xA0);
        assertEquals(0xA0, s.fifoStatus());
        mock.set(0x3A, 0x02, 0x00);
        mock.fifo.addAll(Arrays.asList(1, 2, 3, 4));
        assertArrayEquals(new byte[]{1, 2, 3, 4}, s.readFifo(-1));
        mock.set(0x3A, 0x05, 0x00);
        assertEquals(2, s.readFifo(1).length);
        mock.log.clear();
        s.resetFifo();
        assertEquals(2, mock.count(0x0A));
        assertEquals(0x26, mock.last(0x0A));
        s.configureFifo(0, 4, 1, 1, 0, false, false);
        assertEquals(0, mock.last(0x0A));
        assertThrows(IllegalArgumentException.class, () -> s.configureFifo(2, 4, 1, 1, 0, false, false));
    }

    @Test
    void embeddedFunctions() throws IOException {
        make();
        s.configureWakeUp(0.5, 2, false);
        assertEquals(16, mock.last(0x5B));
        assertEquals(0x40, mock.last(0x5C) & 0x60);
        assertEquals(0x90, mock.last(0x58) & 0x90);
        s.configureFreeFall(300, 35);
        assertEquals(((35 & 0x1F) << 3) | 3, mock.last(0x5D));
        assertTrue((mock.last(0x5C) & 0x80) != 0);
        s.configureTap(1.0, 0x05, 1, 2, 5, true);
        assertEquals(16, mock.last(0x59) & 0x1F);
        assertEquals(0x0A, mock.last(0x58) & 0x0E);
        assertEquals(0x59, mock.last(0x5A));
        assertTrue((mock.last(0x5B) & 0x80) != 0);
        mock.set(0x1C, 0x3C);
        LSM6DSLFull.TapStatus t = s.tapStatus();
        assertEquals(2, t.count);
        assertEquals(1, t.axes);
        assertTrue(t.negative);
        mock.set(0x1C, 0x21);
        t = s.tapStatus();
        assertEquals(1, t.count);
        assertEquals(4, t.axes);
        assertFalse(t.negative);
        s.configureOrientation(60, true);
        assertEquals(0xC0, mock.last(0x59) & 0xE0);
        mock.set(0x1D, 0x42);
        assertEquals(0x42, s.orientation());
        s.configureInactivity(2, 3);
        assertEquals(0x40, mock.last(0x58) & 0x60);
        assertEquals(3, mock.last(0x5C) & 0x0F);
        assertThrows(IllegalArgumentException.class, () -> s.configureInactivity(4, 0));
    }

    @Test
    void pedometerTiltSignificantMotion() throws IOException {
        make();
        mock.log.clear();
        s.configurePedometer(20, true, 10, 5);
        assertTrue(mock.wrote(0x01, 0x80));
        assertTrue(mock.wrote(0x0F, 0x94));
        assertTrue(mock.wrote(0x14, 0x55));
        assertEquals(0, mock.last(0x01));
        assertEquals(0, mock.log.get(0)[1] & 0xF0);
        s.enablePedometer(true);
        assertEquals(0x14, mock.last(0x19) & 0x14);
        s.enableTilt(true);
        assertEquals(0x0C, mock.last(0x19) & 0x0C);
        s.enablePedometer(false);
        assertTrue((mock.last(0x19) & 0x04) != 0);
        s.enableTilt(false);
        assertEquals(0, mock.last(0x19) & 0x04);
        mock.log.clear();
        s.configureSignificantMotion(10);
        assertTrue(mock.wrote(0x13, 0x0A));
        s.enableSignificantMotion(true);
        assertEquals(0x05, mock.last(0x19) & 0x05);
        mock.set(0x4B, 0x34, 0x12);
        assertEquals(0x1234, s.stepCount());
        mock.log.clear();
        s.resetStepCount();
        assertEquals(2, mock.count(0x19));
        assertEquals(0, mock.last(0x19) & 0x02);
    }

    @Test
    void selfTest() throws IOException {
        make();
        LSM6DSLFull.SelfTestResult a = s.selfTestAccel();
        assertTrue(a.passed);
        assertEquals(3278 * 0.061 / 1000 * G, a.values[0], 0.01);
        assertTrue(s.selfTestGyro().passed);
        mock.stShift = false;
        assertFalse(s.selfTestAccel().passed);
        assertEquals(0, mock.last(0x14));
        assertEquals(0x40, mock.last(0x10));
    }

    @Test
    void interrupts() throws IOException {
        make();
        mock.log.clear();
        s.enableInterrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1);
        assertEquals(0x01, mock.last(0x0D));
        s.enableInterrupt(LSM6DSLFull.SOURCE_FIFO_THRESHOLD, 2);
        assertEquals(0x08, mock.last(0x0E));
        s.enableInterrupt(LSM6DSLFull.SOURCE_SINGLE_TAP, 1);
        assertEquals(0x40, mock.last(0x5E));
        s.enableInterrupt(LSM6DSLFull.SOURCE_STEP_DETECTED, 1);
        assertEquals(0x81, mock.last(0x0D));
        assertThrows(IllegalArgumentException.class, () -> s.enableInterrupt(LSM6DSLFull.SOURCE_STEP_DETECTED, 2));
        assertThrows(IllegalArgumentException.class, () -> s.enableInterrupt(0x0003, 1));
        s.disableInterrupt(LSM6DSLFull.SOURCE_SINGLE_TAP, 1);
        assertEquals(0, mock.last(0x5E));
        assertEquals(0, mock.last(0x58) & 0x80);
        s.configureInterruptPins(true, true, true, true, true);
        assertEquals(0x30, mock.last(0x12) & 0x30);
        assertTrue((mock.last(0x58) & 0x01) != 0);
        assertEquals(0x80, mock.last(0x0B));
        assertTrue((mock.last(0x13) & 0x20) != 0);
        mock.set(0x1B, 0x28, 0x20, 0x40, 0x07);
        mock.set(0x3B, 0xE0);
        mock.set(0x53, 0x78);
        int want = LSM6DSLFull.SOURCE_DATA_READY_XL | LSM6DSLFull.SOURCE_DATA_READY_G | LSM6DSLFull.SOURCE_DATA_READY_TEMP
                | LSM6DSLFull.SOURCE_FIFO_THRESHOLD | LSM6DSLFull.SOURCE_FIFO_OVERRUN | LSM6DSLFull.SOURCE_FIFO_FULL
                | LSM6DSLFull.SOURCE_WAKE_UP | LSM6DSLFull.SOURCE_FREE_FALL | LSM6DSLFull.SOURCE_SINGLE_TAP
                | LSM6DSLFull.SOURCE_ORIENTATION | LSM6DSLFull.SOURCE_TILT | LSM6DSLFull.SOURCE_STEP_DETECTED
                | LSM6DSLFull.SOURCE_SIGNIFICANT_MOTION | LSM6DSLFull.SOURCE_STEP_OVERFLOW;
        assertEquals(want, s.pollInterrupt());
    }

    @Test
    void resetRestoresSensitivity() throws IOException {
        make();
        s.configureAccel(3, 6, false);
        mock.log.clear();
        s.reset();
        assertArrayEquals(new int[]{0x12, 0x01}, mock.log.get(0));
        mock.setLe(0x28, 16384, 0, 0);
        assertEquals(16384 * 0.061 / 1000 * G, s.accel()[0], 1e-3);
    }
}
