package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class AK8975Spec extends Specification {

    /** Driver that skips its waits (the elapsed time is still counted). */
    static class FastAK8975 extends AK8975Full {
        FastAK8975(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) { elapsedMs += ms }
    }

    static MockConnection mock(int asax = 128, int asay = 128, int asaz = 128, int wia = 0x48) {
        MockConnection c = new MockConnection()
        c.setRegister(0x00, wia)
        c.setRegister(0x10, asax, asay, asaz)
        c
    }

    static void put(MockConnection c, int x, int y, int z, int st1 = 1, int st2 = 0) {
        c.setRegister(0x02, st1)
        c.setRegister(0x03, x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF, z & 0xFF, (z >> 8) & 0xFF, st2)
    }

    static FastAK8975 chip(MockConnection c) {
        FastAK8975 f = new FastAK8975(c)
        f.init()
        f
    }

    static List<List<Integer>> regWrites(MockConnection c, int... regs) {
        List<List<Integer>> out = []
        c.writes().each { byte[] w ->
            if (w.length == 2 && (w[0] & 0xFF) in regs.toList()) out << [w[0] & 0xFF, w[1] & 0xFF]
        }
        out
    }

    def "init sequence and sensitivity"() {
        given:
        MockConnection c = mock(128, 160, 96)
        FastAK8975 f = new FastAK8975(c)
        expect:
        c.writes().isEmpty()
        when:
        f.init()
        then:
        regWrites(c, 0x0A) == [[0x0A, 0x00], [0x0A, 0x0F], [0x0A, 0x00]]
        f.readSensitivity() == [128, 160, 96] as int[]
    }

    def "wrong WIA is rejected"() {
        when:
        new FastAK8975(mock(128, 128, 128, 0x49)).init()
        then:
        thrown(AK8975Minimal.AK8975Exception)
    }

    def "read field applies the sensitivity adjustment"() {
        given:
        MockConnection c = mock(128, 160, 96)
        FastAK8975 f = chip(c)
        put(c, 100, -200, 1000)
        c.writes().clear()
        when:
        double[] v = f.readField()
        then:
        c.writes()[0] == [0x0A, 0x01] as byte[]
        Math.abs(v[0] - 30.0) < 1e-9
        Math.abs(v[1] - (-200 * 1.125 * 0.3)) < 1e-9
        Math.abs(v[2] - (1000 * 0.875 * 0.3)) < 1e-9
        when:
        put(c, 0x0FFF, 1, -1)
        then:
        Math.abs(f.readField()[0] - 4095 * 0.3) < 1e-9
    }

    def "HOFL, DERR and a missing DRDY raise"() {
        given:
        MockConnection c = mock()
        FastAK8975 f = chip(c)
        when:
        put(c, 0, 0, 0, 1, 0x08)
        f.readField()
        then:
        thrown(AK8975Minimal.AK8975Exception)
        when:
        put(c, 0, 0, 0, 1, 0x04)
        f.readField()
        then:
        thrown(AK8975Minimal.AK8975Exception)
        when:
        put(c, 0, 0, 0, 0, 0)
        f.readField()
        then:
        thrown(AK8975Minimal.AK8975Exception)
    }

    def "raw, status, identity and offset"() {
        given:
        MockConnection c = mock(130, 128, 126)
        FastAK8975 f = chip(c)
        c.setRegister(0x01, 0x5A)
        put(c, 10, 20, 30)
        expect:
        f.whoAmI() == 0x48
        f.info() == 0x5A
        f.readRaw() == [10, 20, 30] as int[]
        when:
        f.setOffset(1, 2, -3)
        put(c, 100, 100, 100)
        double[] v = f.readField()
        then:
        f.getOffset() == [1, 2, -3] as double[]
        Math.abs(v[0] - (100 * (1 + 2 * 0.5 / 128) * 0.3 - 1)) < 1e-9
        Math.abs(v[1] - (100 * 0.3 - 2)) < 1e-9
        Math.abs(v[2] - (100 * (1 - 2 * 0.5 / 128) * 0.3 + 3)) < 1e-9
        when:
        f.setOffset(0, 0, 0)
        put(c, 0, 0, 0, 1, 0x0C)
        then:
        f.readStatus() == [true, true, true] as boolean[]
        when:
        put(c, 0, 0, 0, 0, 0)
        then:
        f.readStatus() == [false, false, false] as boolean[]
        !f.pollInterrupt()
        when:
        put(c, 0, 0, 0)
        then:
        f.pollInterrupt()
    }

    def "heading quadrants and declination"() {
        given:
        MockConnection c = mock()
        FastAK8975 f = chip(c)
        when:
        put(c, x, y, 0)
        then:
        Math.abs(f.heading(decl) - want) < 1e-9
        where:
        x    | y    | decl | want
        100  | 0    | 0    | 0
        0    | 100  | 0    | 90
        -100 | 0    | 0    | 180
        0    | -100 | 0    | 270
        0    | -100 | 10   | 280
        100  | 0    | -10  | 350
    }

    def "self-test sequence and verdict"() {
        given:
        MockConnection c = mock()
        FastAK8975 f = chip(c)
        put(c, 10, -20, -500)
        c.writes().clear()
        when:
        double[] r = f.selfTest()
        then:
        r[0] == 1.0d
        r[1] == 10.0d
        r[3] == -500.0d
        regWrites(c, 0x0A, 0x0C) == [[0x0A, 0x00], [0x0C, 0x40], [0x0A, 0x08], [0x0C, 0x00]]
        when:
        put(c, 10, -20, -200)
        then:
        f.selfTest()[0] == 0.0d
        when:
        put(c, 101, 0, -500)
        then:
        f.selfTest()[0] == 0.0d
        when:
        put(c, 0, 0, -500, 1, 0x08)
        f.selfTest()
        then:
        thrown(AK8975Minimal.AK8975Exception)
        c.writes().last() == [0x0C, 0x00] as byte[]
    }

    def "power down, disable I2C and calibrate"() {
        given:
        MockConnection c = mock()
        FastAK8975 f = chip(c)
        c.writes().clear()
        when:
        f.powerDown()
        then:
        c.writes()[0] == [0x0A, 0x00] as byte[]
        when:
        f.disableI2c(false)
        then:
        thrown(IllegalArgumentException)
        when:
        c.writes().clear()
        f.disableI2c(true)
        then:
        c.writes()[0] == [0x0F, 0x1B] as byte[]
        when:
        put(c, 100, 50, 20)
        double[] o = f.calibrate(0.05d)
        then:
        Math.abs(o[0] - 30.0) < 1e-9
        Math.abs(o[1] - 15.0) < 1e-9
        Math.abs(o[2] - 6.0) < 1e-9
        f.getOffset() == o
    }

    def "interrupt delivers through the polling thread and restarts"() {
        given:
        MockConnection c = mock()
        FastAK8975 f = chip(c)
        List<double[]> got = Collections.synchronizedList(new ArrayList<double[]>())
        put(c, 100, 0, 0)
        when:
        f.onInterrupt({ double x, double y, double z -> got << ([x, y, z] as double[]) })
        long deadline = System.currentTimeMillis() + 2000
        while (got.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        f.offInterrupt()
        then:
        !got.isEmpty()
        Math.abs(got[0][0] - 30.0) < 1e-9
        c.writes().last() == [0x0A, 0x00] as byte[]
    }
}
