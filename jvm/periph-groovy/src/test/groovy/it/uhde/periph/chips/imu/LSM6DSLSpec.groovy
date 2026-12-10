package it.uhde.periph.chips.imu

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class LSM6DSLSpec extends Specification {

    static final double G = 9.80665
    static final double D2R = Math.PI / 180.0

    /** I²C fake: SW_RESET self-clears, STATUS_REG reports data, self-test shifts the outputs, FIFO_DATA is a queue. */
    static class LsmMock extends MockConnection {
        final Map<Integer, Integer> regs = [:]
        final List<int[]> log = []
        final LinkedList<Integer> fifo = new LinkedList<>()
        boolean stShift = true

        LsmMock() {
            regs.put(0x0F, 0x6A)
            regs.put(0x1E, 0x07)
        }

        void set(int reg, int... values) {
            for (int i = 0; i < values.length; i++) regs.put(reg + i, values[i] & 0xFF)
        }

        void setLe(int reg, int... vals) {
            for (int i = 0; i < vals.length; i++) set(reg + 2 * i, vals[i] & 0xFF, (vals[i] >> 8) & 0xFF)
        }

        boolean wrote(int... bytes) {
            for (int[] w : log) if (Arrays.equals(w, bytes)) return true
            return false
        }

        /** Last value written to a register, -1 if never written. */
        int last(int reg) {
            int v = -1
            for (int[] w : log) if (w.length == 2 && w[0] == reg) v = w[1]
            return v
        }

        int count(int reg) {
            int n = 0
            for (int[] w : log) if (w.length == 2 && w[0] == reg) n++
            return n
        }

        @Override
        void write(byte[] data) {
            int[] e = new int[data.length]
            for (int i = 0; i < data.length; i++) e[i] = data[i] & 0xFF
            log.add(e)
            for (int i = 1; i < data.length; i++) regs.put(e[0] + i - 1, e[i])
            if (data.length == 2 && e[0] == 0x12) regs.put(0x12, e[1] & ~0x01)
            if (data.length == 2 && e[0] == 0x14 && stShift) {
                int on = e[1] & 0x0F
                if ((on & 0x01) != 0) setLe(0x28, 3278, 3278, 3278)
                else if ((on & 0x04) != 0) setLe(0x22, 4286, 4286, 4286)
                else { setLe(0x28, 0, 0, 0); setLe(0x22, 0, 0, 0); }
            }
        }

        @Override
        byte[] writeRead(byte[] data, int n) {
            byte[] out = new byte[n]
            int reg = data[0] & 0xFF
            for (int i = 0; i < n; i++) {
                out[i] = reg == 0x3E ? (byte) (fifo.isEmpty() ? 0 : fifo.poll())
                                     : (byte) (int) regs.getOrDefault(reg + i, 0)
            }
            return out
        }
    }

    private LsmMock mock
    private LSM6DSLFull s

    private void make() throws IOException {
        mock = new LsmMock()
        s = new LSM6DSLFull(mock)
    }

    def "init sequence"() {
        when:
        make()
        assert (([0x12, 0x01] as int[]) as List) == ((mock.log.get(0)) as List)
        assert mock.wrote(0x12, 0x44)
        assert mock.wrote(0x10, 0x40)
        assert (([0x11, 0x40] as int[]) as List) == ((mock.log.get(mock.log.size() - 1)) as List)

        then:
        noExceptionThrown()
    }

    def "who am i mismatch throws"() {
        when:
        MockConnection bad = new MockConnection()
        try { new LSM6DSLMinimal(bad); assert false } catch (IOException e) { }

        then:
        noExceptionThrown()
    }

    def "accel gyro conversion"() {
        when:
        make()
        mock.setLe(0x28, 16384, -8192, 0)
        double[] a = s.accel()
        assert Math.abs((16384 * 0.061 / 1000 * G) - (a[0])) <= 1e-3
        assert Math.abs((-8192 * 0.061 / 1000 * G) - (a[1])) <= 1e-3
        assert Math.abs((0.0) - (a[2])) <= 1e-9
        mock.setLe(0x22, 1000, -2000, 0)
        double[] g = s.gyro()
        assert Math.abs((1000 * 8.75 / 1000 * D2R) - (g[0])) <= 1e-4
        assert Math.abs((-2000 * 8.75 / 1000 * D2R) - (g[1])) <= 1e-4

        then:
        noExceptionThrown()
    }

    def "raw read all temperature"() {
        when:
        make()
        mock.setLe(0x20, 512, 1, 2, 3, 4, 5, 6)
        LSM6DSLFull.Sample smp = s.readAll()
        assert Math.abs((27.0) - (smp.tempC)) <= 1e-3
        assert Math.abs((8.75 / 1000 * D2R) - (smp.gyro[0])) <= 1e-5
        assert Math.abs((6 * 0.061 / 1000 * G) - (smp.accel[2])) <= 1e-5
        assert Math.abs((27.0) - (s.temperature())) <= 1e-3
        mock.setLe(0x28, 16384, -8192, 0)
        assert (([16384, -8192, 0] as int[]) as List) == ((s.accelRaw()) as List)
        mock.setLe(0x22, 1000, -2000, 0)
        assert (([1000, -2000, 0] as int[]) as List) == ((s.gyroRaw()) as List)
        mock.set(0x1E, 0x05)
        boolean[] r = s.dataReady()
        assert r[0]
        assert !(r[1])
        assert r[2]

        then:
        noExceptionThrown()
    }

    def "configure"() {
        when:
        make()
        s.configureAccel(3, 6, false)
        assert (0x64) == (mock.last(0x10))
        mock.setLe(0x28, 1000, 0, 0)
        assert Math.abs((1000 * 0.488 / 1000 * G) - (s.accel()[0])) <= 1e-3
        s.configureAccel(1, 4, false)
        assert (0x48) == (mock.last(0x10))
        s.configureAccel(0, 11, false)
        assert (mock.last(0x15) & 0x10) != 0
        s.configureAccel(0, 4, false)
        assert (0) == (mock.last(0x15) & 0x10)
        s.configureGyro(0, 3, false)
        assert (0x32) == (mock.last(0x11))
        s.configureGyro(4, 7, true)
        assert (0x7C) == (mock.last(0x11))
        assert (mock.last(0x16) & 0x80) != 0
        mock.setLe(0x22, 100, 0, 0)
        assert Math.abs((100 * 70.0 / 1000 * D2R) - (s.gyro()[0])) <= 1e-4
        try { s.configureAccel(4, 4, false); assert false } catch (IllegalArgumentException e) { }
        try { s.configureGyro(5, 4, false); assert false } catch (IllegalArgumentException e) { }

        then:
        noExceptionThrown()
    }

    def "filters timestamp offsets"() {
        when:
        make()
        s.configureAccelFilters(true, true, true, 2, false, true)
        assert (0x03) == (mock.last(0x10) & 0x03)
        assert (0xC8) == (mock.last(0x17))
        assert (mock.last(0x19) & 0x04) != 0
        s.configureAccelFilters(false, false, false, 0, false, false)
        assert (0) == (mock.last(0x19) & 0x04)
        s.configureGyroFilters(true, 2, true, 3)
        assert (mock.last(0x13) & 0x02) != 0
        assert (0x02) == (mock.last(0x15) & 0x03)
        assert (0x70) == (mock.last(0x16) & 0x70)
        s.setGyroSleep(true)
        assert (mock.last(0x13) & 0x40) != 0
        s.enableTimestamp(true, true)
        assert (mock.last(0x19) & 0x20) != 0
        assert (mock.last(0x5C) & 0x10) != 0
        mock.set(0x40, 1, 2, 3)
        assert (0x030201) == (s.timestamp())
        s.resetTimestamp()
        assert (0xAA) == (mock.last(0x42))
        s.setAccelOffset(G * 0.0625, 0, G * 0.0625)
        assert (64) == (mock.last(0x73))
        assert (0xC0) == (mock.last(0x75))
        assert (0) == (mock.last(0x15) & 0x08)
        s.setAccelOffset(G, 0, 0)
        assert (64) == (mock.last(0x73))
        assert (mock.last(0x15) & 0x08) != 0

        then:
        noExceptionThrown()
    }

    def "fifo"() {
        when:
        make()
        mock.log.clear()
        s.configureFifo(6, 4, 1, 2, 300, true, true)
        assert (([0x0A, 0] as int[]) as List) == ((mock.log.get(0)) as List)
        assert (300 & 0xFF) == (mock.last(0x06))
        assert (0x09) == (mock.last(0x07))
        assert (0x0A) == (mock.last(0x08))
        assert (0x88) == (mock.last(0x09))
        assert (0x26) == (mock.last(0x0A))
        mock.set(0x3A, 0x03, 0x01, 0x05, 0x01)
        assert (0x103) == (s.fifoCount())
        assert (0x105) == (s.fifoPattern())
        mock.set(0x3B, 0xA0)
        assert (0xA0) == (s.fifoStatus())
        mock.set(0x3A, 0x02, 0x00)
        mock.fifo.addAll(Arrays.asList(1, 2, 3, 4))
        assert (([1, 2, 3, 4] as byte[]) as List) == ((s.readFifo(-1)) as List)
        mock.set(0x3A, 0x05, 0x00)
        assert (2) == (s.readFifo(1).length)
        mock.log.clear()
        s.resetFifo()
        assert (2) == (mock.count(0x0A))
        assert (0x26) == (mock.last(0x0A))
        s.configureFifo(0, 4, 1, 1, 0, false, false)
        assert (0) == (mock.last(0x0A))
        try { s.configureFifo(2, 4, 1, 1, 0, false, false); assert false } catch (IllegalArgumentException e) { }

        then:
        noExceptionThrown()
    }

    def "embedded functions"() {
        when:
        make()
        s.configureWakeUp(0.5, 2, false)
        assert (16) == (mock.last(0x5B))
        assert (0x40) == (mock.last(0x5C) & 0x60)
        assert (0x90) == (mock.last(0x58) & 0x90)
        s.configureFreeFall(300, 35)
        assert (((35 & 0x1F) << 3) | 3) == (mock.last(0x5D))
        assert (mock.last(0x5C) & 0x80) != 0
        s.configureTap(1.0, 0x05, 1, 2, 5, true)
        assert (16) == (mock.last(0x59) & 0x1F)
        assert (0x0A) == (mock.last(0x58) & 0x0E)
        assert (0x59) == (mock.last(0x5A))
        assert (mock.last(0x5B) & 0x80) != 0
        mock.set(0x1C, 0x3C)
        LSM6DSLFull.TapStatus t = s.tapStatus()
        assert (2) == (t.count)
        assert (1) == (t.axes)
        assert t.negative
        mock.set(0x1C, 0x21)
        t = s.tapStatus()
        assert (1) == (t.count)
        assert (4) == (t.axes)
        assert !(t.negative)
        s.configureOrientation(60, true)
        assert (0xC0) == (mock.last(0x59) & 0xE0)
        mock.set(0x1D, 0x42)
        assert (0x42) == (s.orientation())
        s.configureInactivity(2, 3)
        assert (0x40) == (mock.last(0x58) & 0x60)
        assert (3) == (mock.last(0x5C) & 0x0F)
        try { s.configureInactivity(4, 0); assert false } catch (IllegalArgumentException e) { }

        then:
        noExceptionThrown()
    }

    def "pedometer tilt significant motion"() {
        when:
        make()
        mock.log.clear()
        s.configurePedometer(20, true, 10, 5)
        assert mock.wrote(0x01, 0x80)
        assert mock.wrote(0x0F, 0x94)
        assert mock.wrote(0x14, 0x55)
        assert (0) == (mock.last(0x01))
        assert (0) == (mock.log.get(0)[1] & 0xF0)
        s.enablePedometer(true)
        assert (0x14) == (mock.last(0x19) & 0x14)
        s.enableTilt(true)
        assert (0x0C) == (mock.last(0x19) & 0x0C)
        s.enablePedometer(false)
        assert (mock.last(0x19) & 0x04) != 0
        s.enableTilt(false)
        assert (0) == (mock.last(0x19) & 0x04)
        mock.log.clear()
        s.configureSignificantMotion(10)
        assert mock.wrote(0x13, 0x0A)
        s.enableSignificantMotion(true)
        assert (0x05) == (mock.last(0x19) & 0x05)
        mock.set(0x4B, 0x34, 0x12)
        assert (0x1234) == (s.stepCount())
        mock.log.clear()
        s.resetStepCount()
        assert (2) == (mock.count(0x19))
        assert (0) == (mock.last(0x19) & 0x02)

        then:
        noExceptionThrown()
    }

    def "self test"() {
        when:
        make()
        LSM6DSLFull.SelfTestResult a = s.selfTestAccel()
        assert a.passed
        assert Math.abs((3278 * 0.061 / 1000 * G) - (a.values[0])) <= 0.01
        assert s.selfTestGyro().passed
        mock.stShift = false
        assert !(s.selfTestAccel().passed)
        assert (0) == (mock.last(0x14))
        assert (0x40) == (mock.last(0x10))

        then:
        noExceptionThrown()
    }

    def "interrupts"() {
        when:
        make()
        mock.log.clear()
        s.enableInterrupt(LSM6DSLFull.SOURCE_DATA_READY_XL, 1)
        assert (0x01) == (mock.last(0x0D))
        s.enableInterrupt(LSM6DSLFull.SOURCE_FIFO_THRESHOLD, 2)
        assert (0x08) == (mock.last(0x0E))
        s.enableInterrupt(LSM6DSLFull.SOURCE_SINGLE_TAP, 1)
        assert (0x40) == (mock.last(0x5E))
        s.enableInterrupt(LSM6DSLFull.SOURCE_STEP_DETECTED, 1)
        assert (0x81) == (mock.last(0x0D))
        try { s.enableInterrupt(LSM6DSLFull.SOURCE_STEP_DETECTED, 2); assert false } catch (IllegalArgumentException e) { }
        try { s.enableInterrupt(0x0003, 1); assert false } catch (IllegalArgumentException e) { }
        s.disableInterrupt(LSM6DSLFull.SOURCE_SINGLE_TAP, 1)
        assert (0) == (mock.last(0x5E))
        assert (0) == (mock.last(0x58) & 0x80)
        s.configureInterruptPins(true, true, true, true, true)
        assert (0x30) == (mock.last(0x12) & 0x30)
        assert (mock.last(0x58) & 0x01) != 0
        assert (0x80) == (mock.last(0x0B))
        assert (mock.last(0x13) & 0x20) != 0
        mock.set(0x1B, 0x28, 0x20, 0x40, 0x07)
        mock.set(0x3B, 0xE0)
        mock.set(0x53, 0x78)
        int want = LSM6DSLFull.SOURCE_DATA_READY_XL | LSM6DSLFull.SOURCE_DATA_READY_G | LSM6DSLFull.SOURCE_DATA_READY_TEMP
                | LSM6DSLFull.SOURCE_FIFO_THRESHOLD | LSM6DSLFull.SOURCE_FIFO_OVERRUN | LSM6DSLFull.SOURCE_FIFO_FULL
                | LSM6DSLFull.SOURCE_WAKE_UP | LSM6DSLFull.SOURCE_FREE_FALL | LSM6DSLFull.SOURCE_SINGLE_TAP
                | LSM6DSLFull.SOURCE_ORIENTATION | LSM6DSLFull.SOURCE_TILT | LSM6DSLFull.SOURCE_STEP_DETECTED
                | LSM6DSLFull.SOURCE_SIGNIFICANT_MOTION | LSM6DSLFull.SOURCE_STEP_OVERFLOW
        assert (want) == (s.pollInterrupt())

        then:
        noExceptionThrown()
    }

    def "reset restores sensitivity"() {
        when:
        make()
        s.configureAccel(3, 6, false)
        mock.log.clear()
        s.reset()
        assert (([0x12, 0x01] as int[]) as List) == ((mock.log.get(0)) as List)
        mock.setLe(0x28, 16384, 0, 0)
        assert Math.abs((16384 * 0.061 / 1000 * G) - (s.accel()[0])) <= 1e-3

        then:
        noExceptionThrown()
    }
}
