package it.uhde.periph.chips.gyroscope

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class ITG3200Spec extends Specification {

    static int last(MockConnection m, int reg) {
        for (int i = m.writes().size() - 1; i >= 0; i--) {
            byte[] w = m.writes().get(i)
            if (w.length == 2 && (w[0] & 0xFF) == reg) return w[1] & 0xFF
        }
        return -1
    }

    static void put16(MockConnection m, int reg, int v) {
        m.setRegister(reg, (v >> 8) & 0xFF, v & 0xFF)
    }

    static MockConnection mock() {
        MockConnection m = new MockConnection()
        m.setRegister(0x00, 0x68)
        return m
    }

    def "init writes the defaults and readGyro converts counts"() {
        given:
        MockConnection m = mock()
        ITG3200Minimal g = new ITG3200Minimal(m)
        put16(m, 0x1D, 14375)
        put16(m, 0x1F, -14375)
        put16(m, 0x21, 0)

        expect:
        last(m, 0x16) == 0x18
        last(m, 0x15) == 7
        last(m, 0x3E) == 0x01
        Math.abs(g.readGyro()[0] - 1000.0d) < 1e-6d
        Math.abs(g.readGyro()[1] + 1000.0d) < 1e-6d
    }

    def "temperature, raw counts and readAll"() {
        given:
        MockConnection m = mock()
        ITG3200Full f = new ITG3200Full(m)
        put16(m, 0x1B, -13200)

        expect:
        Math.abs(f.readTemperature() - 35.0d) < 1e-9d
        f.whoAmI() == 0x68

        when:
        put16(m, 0x1B, 280)
        put16(m, 0x1D, 1438)
        put16(m, 0x1F, 0)
        put16(m, 0x21, -1438)
        double[] a = f.readAll()

        then:
        f.readRaw() == [1438, 0, -1438] as int[]
        Math.abs(a[0] - (35.0d + 13480.0d / 280)) < 1e-9d
        Math.abs(a[1] - 1438 / 14.375d) < 1e-9d
        Math.abs(a[3] + 1438 / 14.375d) < 1e-9d
    }

    def "sample rate follows the divider and the low-pass keeps it"() {
        given:
        MockConnection m = mock()
        ITG3200Full f = new ITG3200Full(m)

        when:
        f.setSampleRate(100)

        then:
        last(m, 0x15) == 79
        f.getSampleRate() == 100.0d

        when:
        f.setDlpf(42)

        then:
        last(m, 0x16) == 0x1B
        last(m, 0x15) == 9

        when:
        f.setSampleRate(1000)
        f.setDlpf(256)

        then:
        last(m, 0x16) == 0x18
        last(m, 0x15) == 7

        when:
        f.setSampleRate(10)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setDlpf(99)

        then:
        thrown(IllegalArgumentException)
    }

    def "PWR_MGM changes are read-modify-write"() {
        given:
        MockConnection m = mock()
        ITG3200Full f = new ITG3200Full(m)

        when:
        f.setClockSource(3)

        then:
        last(m, 0x3E) == 0x03

        when:
        f.setStandby(true, false, true)

        then:
        last(m, 0x3E) == 0x2B

        when:
        f.sleep()

        then:
        last(m, 0x3E) == 0x6B

        when:
        f.wake()

        then:
        last(m, 0x3E) == 0x2B

        when:
        m.writes().clear()
        f.reset()

        then:
        m.writes().get(0) == [0x3E, 0x80] as byte[]
        last(m, 0x3E) == 0x01
        last(m, 0x15) == 7
    }

    def "offset and calibration"() {
        given:
        MockConnection m = mock()
        ITG3200Full f = new ITG3200Full(m)
        put16(m, 0x1D, 144)
        put16(m, 0x1F, -72)
        put16(m, 0x21, 29)

        when:
        double[] off = f.calibrate(2)

        then:
        Math.abs(off[0] - 144 / 14.375d) < 1e-9d
        Math.abs(off[1] + 72 / 14.375d) < 1e-9d
        Math.abs(off[2] - 29 / 14.375d) < 1e-9d
        Math.abs(f.readGyro()[0]) < 1e-9d
        f.readRaw() == [144, -72, 29] as int[]

        when:
        f.setOffset(1, 2, -3)

        then:
        f.getOffset() == [1.0d, 2.0d, -3.0d] as double[]

        when:
        f.calibrate(0)

        then:
        thrown(IllegalArgumentException)
    }

    def "interrupt configuration keeps the enable bits"() {
        given:
        MockConnection m = mock()
        ITG3200Full f = new ITG3200Full(m)

        when:
        f.configureInterrupt(true, true, false, false)

        then:
        last(m, 0x17) == 0xC0

        when:
        f.configureInterrupt(false, false, true, true)
        f.enableInterrupt(ITG3200Full.SOURCE_DATA_READY)

        then:
        last(m, 0x17) == 0x31

        when:
        f.enableInterrupt(ITG3200Full.SOURCE_PLL_READY)

        then:
        last(m, 0x17) == 0x35

        when:
        f.disableInterrupt(ITG3200Full.SOURCE_DATA_READY)

        then:
        last(m, 0x17) == 0x34

        when:
        m.setRegister(0x1A, 0x05)

        then:
        f.pollInterrupt() == 0x05

        when:
        f.enableInterrupt(0x02)

        then:
        thrown(IllegalArgumentException)
    }
}
