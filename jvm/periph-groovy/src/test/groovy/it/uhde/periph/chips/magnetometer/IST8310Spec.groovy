package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.OutputPin
import spock.lang.Specification

class IST8310Spec extends Specification {

    /** Driver that skips its waits (the elapsed time is still counted). */
    static class FastIST8310 extends IST8310Full {
        FastIST8310(MockConnection c, OutputPin p = null) { super(c, p) }
        @Override protected void delayMs(long ms) { elapsedMs += ms }
    }

    static class FastMinimal extends IST8310Minimal {
        FastMinimal(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) { elapsedMs += ms }
    }

    static class LogPin implements OutputPin {
        List<Boolean> log = []
        @Override void set(boolean high) { log << high }
        @Override void close() {}
    }

    static MockConnection mock(int wai = 0x10) {
        MockConnection c = new MockConnection()
        c.setRegister(0x00, wai)
        c
    }

    static void put(MockConnection c, int x, int y, int z, int stat1 = 1) {
        c.setRegister(0x02, stat1)
        c.setRegister(0x03, x & 0xFF, (x >> 8) & 0xFF, y & 0xFF, (y >> 8) & 0xFF, z & 0xFF, (z >> 8) & 0xFF)
    }

    static FastIST8310 chip(MockConnection c, OutputPin p = null) {
        FastIST8310 f = new FastIST8310(c, p)
        f.init()
        f
    }

    static List<List<Integer>> regWrites(MockConnection c) {
        List<List<Integer>> out = []
        c.writes().each { byte[] w ->
            if (w.length == 2) out << [w[0] & 0xFF, w[1] & 0xFF]
        }
        out
    }

    static List<Integer> last(MockConnection c) {
        byte[] w = c.writes().last()
        [w[0] & 0xFF, w[1] & 0xFF]
    }

    def "init applies the defaults"() {
        given:
        MockConnection c = mock()
        FastMinimal m = new FastMinimal(c)
        expect:
        c.writes().isEmpty()
        when:
        m.init()
        then:
        regWrites(c) == [[0x41, 0x24], [0x42, 0xC0]]
    }

    def "wrong WAI is rejected"() {
        when:
        new FastMinimal(mock(0x48)).init()
        then:
        thrown(IST8310Minimal.IST8310Exception)
    }

    def "read_field converts little-endian counts"() {
        given:
        MockConnection c = mock()
        FastMinimal m = new FastMinimal(c)
        m.init()
        put(c, 330, -660, 3300)
        c.writes().clear()
        when:
        double[] f = m.readField()
        then:
        [c.writes()[0][0] & 0xFF, c.writes()[0][1] & 0xFF] == [0x0A, 0x01]
        Math.abs(f[0] - 100.0d) < 1e-9
        Math.abs(f[1] + 200.0d) < 1e-9
        Math.abs(f[2] - 1000.0d) < 1e-9
        when:
        put(c, 32767, -32768, -1)
        f = m.readField()
        then:
        Math.abs(f[0] - 32767 / 3.3d) < 1e-9
        Math.abs(f[1] + 32768 / 3.3d) < 1e-9
        Math.abs(f[2] + 1 / 3.3d) < 1e-9
    }

    def "DRDY timeout"() {
        given:
        MockConnection c = mock()
        FastMinimal m = new FastMinimal(c)
        put(c, 0, 0, 0, 0)
        when:
        m.readField()
        then:
        thrown(IST8310Minimal.IST8310Exception)
    }

    def "full raw, identity and offset"() {
        given:
        MockConnection c = mock()
        FastIST8310 f = chip(c)
        expect:
        f.whoAmI() == 0x10
        when:
        put(c, 10, 20, -30)
        then:
        f.readRaw() == [10, 20, -30] as int[]
        when:
        f.setOffset(1.0d, 2.0d, -3.0d)
        put(c, 330, 330, 330)
        double[] r = f.readField()
        then:
        f.getOffset() == [1.0d, 2.0d, -3.0d] as double[]
        Math.abs(r[0] - 99.0d) < 1e-9
        Math.abs(r[1] - 98.0d) < 1e-9
        Math.abs(r[2] - 103.0d) < 1e-9
    }

    def "status flags"() {
        given:
        MockConnection c = mock()
        FastIST8310 f = chip(c)
        when:
        c.setRegister(0x02, stat1)
        then:
        f.dataReady() == ready
        f.dataOverrun() == dor
        where:
        stat1 | ready | dor
        0x00  | false | false
        0x01  | true  | false
        0x02  | false | true
        0x03  | true  | true
    }

    def "averaging codes"() {
        given:
        MockConnection c = mock()
        FastIST8310 f = chip(c)
        when:
        f.setAveraging(xz, y)
        then:
        last(c) == [0x41, code]
        where:
        xz | y  | code
        1  | 1  | 0x00
        16 | 2  | 0x0C
        4  | 8  | 0x1A
        16 | 16 | 0x24
    }

    def "invalid averaging is rejected"() {
        given:
        FastIST8310 f = chip(mock())
        when:
        f.setAveraging(3, 1)
        then:
        thrown(IllegalArgumentException)
        when:
        f.setAveraging(1, 32)
        then:
        thrown(IllegalArgumentException)
    }

    def "soft reset re-applies the defaults"() {
        given:
        MockConnection c = mock()
        FastIST8310 f = chip(c)
        c.writes().clear()
        when:
        f.softReset()
        then:
        regWrites(c) == [[0x0B, 0x01], [0x41, 0x24], [0x42, 0xC0]]
        when:
        f.resetPin()
        then:
        thrown(IllegalStateException)
    }

    def "reset pin pulses RSTN"() {
        given:
        MockConnection c = mock()
        LogPin pin = new LogPin()
        FastIST8310 f = chip(c, pin)
        expect:
        pin.log == [true]
        when:
        c.writes().clear()
        f.resetPin()
        then:
        pin.log == [true, false, true]
        regWrites(c) == [[0x41, 0x24], [0x42, 0xC0]]
    }

    def "heading quadrants"() {
        given:
        MockConnection c = mock()
        FastIST8310 f = chip(c)
        when:
        put(c, x, y, 0)
        then:
        Math.abs(f.heading(decl) - want) < 1e-9
        where:
        x    | y    | decl   | want
        100  | 0    | 0.0d   | 0.0d
        0    | 100  | 0.0d   | 90.0d
        -100 | 0    | 0.0d   | 180.0d
        0    | -100 | 0.0d   | 270.0d
        0    | -100 | 10.0d  | 280.0d
        100  | 0    | -10.0d | 350.0d
    }

    def "calibrate constant field"() {
        given:
        MockConnection c = mock()
        FastIST8310 f = chip(c)
        put(c, 99, 33, 66)
        when:
        double[] off = f.calibrate(0.05d)
        then:
        Math.abs(off[0] - 30.0d) < 1e-9
        Math.abs(off[1] - 10.0d) < 1e-9
        Math.abs(off[2] - 20.0d) < 1e-9
        f.getOffset() == off
    }
}
