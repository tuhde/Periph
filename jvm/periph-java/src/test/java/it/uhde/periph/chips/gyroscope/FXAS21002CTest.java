package it.uhde.periph.chips.gyroscope;

import it.uhde.periph.connection.MockConnection;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class FXAS21002CTest {

    private static final int REG_OUT_X_MSB = 0x01, REG_DR_STATUS = 0x07, REG_F_STATUS = 0x08, REG_F_SETUP = 0x09,
        REG_INT_SRC_FLAG = 0x0B, REG_WHO_AM_I = 0x0C, REG_CTRL_REG0 = 0x0D, REG_RT_CFG = 0x0E, REG_RT_SRC = 0x0F,
        REG_RT_THS = 0x10, REG_RT_COUNT = 0x11, REG_TEMP = 0x12, REG_CTRL_REG1 = 0x13, REG_CTRL_REG2 = 0x14,
        REG_CTRL_REG3 = 0x15;
    private static final double K = Math.PI / 180.0;

    private static MockConnection mock() {
        MockConnection c = new MockConnection();
        c.setRegister(REG_WHO_AM_I, 0xD7);
        return c;
    }

    private static int reg(MockConnection c, int r) {
        return c.registers().get(r);
    }

    /** Data bytes of every single-byte write to {@code r}, in order. */
    private static List<Integer> writesTo(MockConnection c, int r) {
        List<Integer> out = new ArrayList<>();
        for (byte[] w : c.writes()) {
            if (w.length == 2 && (w[0] & 0xFF) == r) {
                out.add(w[1] & 0xFF);
            }
        }
        return out;
    }

    @Test
    void minimalInitAndGyro() throws Exception {
        MockConnection c = mock();
        FXAS21002CMinimal gyro = new FXAS21002CMinimal(c);
        assertEquals(0x03, reg(c, REG_CTRL_REG0));
        assertEquals(0x0E, reg(c, REG_CTRL_REG1));
        List<Integer> w1 = writesTo(c, REG_CTRL_REG1);
        assertEquals(0x0C, (int) w1.get(0));
        assertEquals(0x0E, (int) w1.get(w1.size() - 1));

        // X = 256, Y = 0, Z = -256 (big-endian)
        c.setRegister(REG_OUT_X_MSB, 0x01, 0x00, 0x00, 0x00, 0xFF, 0x00);
        double[] xyz = gyro.gyro();
        double exp = 256 * 7.8125e-3 * K;
        assertEquals(exp, xyz[0], 1e-9);
        assertEquals(0.0, xyz[1], 1e-12);
        assertEquals(-exp, xyz[2], 1e-9);
    }

    @Test
    void rejectsWrongWhoAmI() {
        MockConnection c = new MockConnection();
        c.setRegister(REG_WHO_AM_I, 0xD4);
        assertThrows(IOException.class, () -> new FXAS21002CMinimal(c));
    }

    @Test
    void configureAndConversions() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        c.writes().clear();
        gyro.configure(200, 500, 1, true);
        assertEquals(0x42, reg(c, REG_CTRL_REG0));
        assertEquals(1, reg(c, REG_CTRL_REG3) & 0x01);
        assertEquals(0x0A | 0x02, reg(c, REG_CTRL_REG1));
        List<Integer> w1 = writesTo(c, REG_CTRL_REG1);
        assertEquals(0, w1.get(0) & 0x03);
        assertEquals(0x02, w1.get(w1.size() - 1) & 0x03);

        c.setRegister(REG_OUT_X_MSB, 0x00, 0x64, 0, 0, 0, 0);
        assertArrayEquals(new int[] {100, 0, 0}, gyro.gyroRaw());
        assertEquals(100 * 31.25e-3, gyro.gyroDps()[0], 1e-9);

        assertThrows(IllegalArgumentException.class, () -> gyro.configure(100.5, 250, 0, false));
        assertThrows(IllegalArgumentException.class, () -> gyro.configure(100, 300, 0, false));
        assertThrows(IllegalArgumentException.class, () -> gyro.configure(100, 250, 3, false));
    }

    @Test
    void modesStatusAndReset() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        gyro.setMode(FXAS21002CFull.MODE_STANDBY);
        assertEquals(0, reg(c, REG_CTRL_REG1) & 0x03);
        gyro.setMode(FXAS21002CFull.MODE_READY);
        assertEquals(1, reg(c, REG_CTRL_REG1) & 0x03);
        gyro.setMode(FXAS21002CFull.MODE_ACTIVE);
        assertEquals(2, reg(c, REG_CTRL_REG1) & 0x03);
        assertThrows(IllegalArgumentException.class, () -> gyro.setMode("sleep"));

        c.setRegister(REG_TEMP, 0xE2);
        assertEquals(-30, gyro.temperature());
        c.setRegister(REG_DR_STATUS, 0x08);
        assertTrue(gyro.dataReady());
        assertEquals(0x08, gyro.readStatus());
        c.setRegister(REG_DR_STATUS, 0x07);
        assertFalse(gyro.dataReady());
        assertEquals(0xD7, gyro.whoAmI());

        c.writes().clear();
        c.failNextWrites(1, 0);
        gyro.reset();
        assertEquals(0x40, (int) writesTo(c, REG_CTRL_REG1).get(0));
        assertEquals(0x0C, reg(c, REG_CTRL_REG1));
        assertEquals(0x03, reg(c, REG_CTRL_REG0));
    }

    @Test
    void filtersAndFifo() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        gyro.setHighPass(true, 2);
        assertEquals(0x14, reg(c, REG_CTRL_REG0) & 0x1C);
        assertEquals(0x03, reg(c, REG_CTRL_REG0) & 0x03);
        gyro.setHighPass(false, 0);
        assertEquals(0, reg(c, REG_CTRL_REG0) & 0x1C);
        assertThrows(IllegalArgumentException.class, () -> gyro.setHighPass(true, 4));

        gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 10);
        assertEquals(0x4A, reg(c, REG_F_SETUP));
        gyro.setFifo(FXAS21002CFull.FIFO_STOP, 32);
        assertEquals(0xA0, reg(c, REG_F_SETUP));
        gyro.setFifo(FXAS21002CFull.FIFO_OFF, 0);
        assertEquals(0x00, reg(c, REG_F_SETUP));
        assertThrows(IllegalArgumentException.class, () -> gyro.setFifo("bogus", 0));
        assertThrows(IllegalArgumentException.class, () -> gyro.setFifo(FXAS21002CFull.FIFO_CIRCULAR, 33));

        c.setRegister(REG_F_STATUS, 0xC3);
        assertEquals(3, gyro.fifoCount());
        c.setRegister(REG_F_STATUS, 0x02);
        c.setRegister(REG_OUT_X_MSB, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30);
        List<double[]> samples = gyro.readFifo();
        assertEquals(2, samples.size());
        assertEquals(0x30 * 7.8125e-3 * K, samples.get(0)[2], 1e-9);

        gyro.setWrapToOne(true);
        assertEquals(0x08, reg(c, REG_CTRL_REG3) & 0x08);
        gyro.setWrapToOne(false);
        assertEquals(0, reg(c, REG_CTRL_REG3) & 0x08);
    }

    @Test
    void rateThreshold() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        // ±250 dps: one THS step = 2.0 dps, 100 dps -> THS 49
        gyro.setRateThreshold(100.0, "xz", 5, true, true);
        assertEquals(0x08 | 0x05, reg(c, REG_RT_CFG));
        assertEquals(0x80 | 49, reg(c, REG_RT_THS));
        assertEquals(5, reg(c, REG_RT_COUNT));
        gyro.setRateThreshold(100000.0, "xyz", 1, false, false);
        assertEquals(127, reg(c, REG_RT_THS));
        assertThrows(IllegalArgumentException.class, () -> gyro.setRateThreshold(1, "q", 1, false, false));
        c.setRegister(REG_RT_SRC, 0x6A);
        assertEquals(0x6A, gyro.readRateThreshold());
    }

    @Test
    void interrupts() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        gyro.setInterruptPin(true, true);
        assertEquals(0x03, reg(c, REG_CTRL_REG2) & 0x03);
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_DATA_READY, 1);
        assertEquals(0x0C, reg(c, REG_CTRL_REG2) & 0x0C);
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_RATE_THRESHOLD, 2);
        assertEquals(0x10, reg(c, REG_CTRL_REG2) & 0x30);
        gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 1);
        assertEquals(0xC0, reg(c, REG_CTRL_REG2) & 0xC0);
        assertEquals(0x03, reg(c, REG_CTRL_REG2) & 0x03);
        gyro.disableInterrupt(FXAS21002CFull.SOURCE_DATA_READY);
        assertEquals(0, reg(c, REG_CTRL_REG2) & 0x04);
        assertThrows(IllegalArgumentException.class, () -> gyro.enableInterrupt(FXAS21002CFull.SOURCE_FIFO, 3));
        assertThrows(IllegalArgumentException.class, () -> gyro.enableInterrupt(0x03, 1));
        c.setRegister(REG_INT_SRC_FLAG, 0x0F);
        assertEquals(0x07, gyro.pollInterrupt());
    }

    @Test
    void onInterruptPollingDispatchesStatus() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        List<Integer> seen = new CopyOnWriteArrayList<>();
        gyro.onInterrupt(seen::add);
        c.setRegister(REG_INT_SRC_FLAG, 0x01);
        Thread.sleep(80);
        gyro.offInterrupt();
        assertTrue(seen.contains(0x01));
        assertThrows(IllegalArgumentException.class, () -> gyro.onInterrupt(s -> { }, 3));
    }

    @Test
    void selfTest() throws Exception {
        MockConnection c = mock();
        FXAS21002CFull gyro = new FXAS21002CFull(c);
        c.setRegister(REG_OUT_X_MSB, 0x00, 0x10, 0x00, 0x20, 0x00, 0x30);
        assertEquals(3, gyro.selfTest().length);
        assertEquals(0x0E, reg(c, REG_CTRL_REG1));
        assertEquals(0x03, reg(c, REG_CTRL_REG0));
        assertTrue(writesTo(c, REG_CTRL_REG1).stream().anyMatch(v -> (v & 0x20) != 0));
    }
}
