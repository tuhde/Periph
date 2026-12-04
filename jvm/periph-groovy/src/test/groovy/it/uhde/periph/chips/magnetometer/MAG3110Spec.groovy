package it.uhde.periph.chips.magnetometer

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class MAG3110Spec extends Specification {

    /** Drivers that skip their waits. */
    static class FastFull extends MAG3110Full {
        FastFull(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) {}
    }

    static class FastMinimal extends MAG3110Minimal {
        FastMinimal(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) {}
    }

    static class FakePin implements InputPin {
        EdgeHandler handler
        @Override void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h }
        @Override void offEdge(EdgeHandler h) { handler = null }
        @Override boolean isHigh() { false }
        @Override void close() {}
    }

    static MockConnection mock(int who = 0xC4) {
        MockConnection c = new MockConnection()
        c.setRegister(0x07, who)
        c
    }

    static void put(MockConnection c, int x, int y, int z, int status = 0x0F) {
        c.setRegister(0x00, status)
        c.setRegister(0x01, (x >> 8) & 0xFF, x & 0xFF, (y >> 8) & 0xFF, y & 0xFF, (z >> 8) & 0xFF, z & 0xFF)
    }

    static int reg(MockConnection c, int r) {
        c.registers().getOrDefault(r, 0)
    }

    static List<List<Integer>> writesTo(MockConnection c, int r) {
        List<List<Integer>> out = []
        c.writes().each { byte[] w ->
            if (w.length >= 2 && (w[0] & 0xFF) == r) out << (w[1..-1].collect { (it as int) & 0xFF })
        }
        out
    }

    static FastFull chip(MockConnection c) {
        FastFull f = new FastFull(c)
        f.init()
        f
    }

    def "init configures the chip and read_field converts 0.1 uT/LSB"() {
        given:
        MockConnection c = mock()
        FastMinimal m = new FastMinimal(c)

        expect:
        c.writes().isEmpty()

        when:
        m.init()
        put(c, 4660, -1000, 10000)
        double[] f = m.readField()

        then:
        writesTo(c, 0x11) == [[0x80]]
        reg(c, 0x10) == 0x01
        Math.abs(f[0] - 466.0) < 1e-9
        Math.abs(f[1] + 100.0) < 1e-9
        Math.abs(f[2] - 1000.0) < 1e-9

        when:
        put(c, 32767, -32768, -1, 0x08)

        then:
        m.readRaw() as List == [32767, -32768, -1]

        when:
        put(c, 0, 0, 0, 0x07)
        m.readField()

        then:
        thrown(MAG3110Minimal.MAG3110Exception)
    }

    def "wrong WHO_AM_I is rejected"() {
        when:
        new FastMinimal(mock(0x48)).init()

        then:
        thrown(MAG3110Minimal.MAG3110Exception)
    }

    def "rate selection"() {
        given:
        MockConnection c = mock()
        FastFull f = chip(c)
        c.writes().clear()

        when:
        f.setRate(0.63d, 32)
        double[] r = f.getRate()

        then:
        writesTo(c, 0x10) == [[0x00], [0xC9]]
        Math.abs(r[0] - 0.625d) < 1e-9
        r[1] == 32.0d
        f.timeoutMs >= 3200

        when:
        f.setRate(5.0d, 128)

        then:
        reg(c, 0x10) == ((1 << 5) | (3 << 3) | 0x01)

        when:
        f.setRate(10.0d, 48)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setRate(0.0d)

        then:
        thrown(IllegalArgumentException)
    }

    def "standby, active, trigger, fast read and raw mode"() {
        given:
        MockConnection c = mock()
        FastFull f = chip(c)

        when:
        f.standby()

        then:
        (reg(c, 0x10) & 0x01) == 0

        when:
        f.active()
        put(c, 100, 200, 300, 0x08)
        c.writes().clear()
        double[] t = f.trigger()

        then:
        writesTo(c, 0x10).last() == [0x02]
        Math.abs(t[0] - 10.0) < 1e-9 && Math.abs(t[1] - 20.0) < 1e-9 && Math.abs(t[2] - 30.0) < 1e-9

        when:
        f.active()
        f.setFastRead(true)
        c.setRegister(0x00, 0x08)
        c.setRegister(0x01, 0x12, 0xFE, 0x7F) // FR: the burst skips the LSB registers

        then:
        reg(c, 0x10) == 0x05
        f.readRaw() as List == [0x12 * 256, -2 * 256, 0x7F * 256]

        when:
        f.setFastRead(false)
        f.setRawMode(true)
        int rawOn = reg(c, 0x11)
        f.setRawMode(false)

        then:
        reg(c, 0x10) == 0x01
        rawOn == 0xA0
        reg(c, 0x11) == 0x80
    }

    def "offsets and calibration"() {
        given:
        MockConnection c = mock()
        FastFull f = chip(c)

        when:
        f.setOffsets(1000, -1, -10000)

        then:
        (c.writes().last() as List).collect { (it as int) & 0xFF } == [0x09, 0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0]
        f.getOffsets() as List == [1000, -1, -10000]

        when:
        f.setOffsets(10001, 0, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        put(c, 300, -50, 21, 0x08)
        c.writes().clear()
        int[] off = f.calibrateOffsets(3)

        then:
        off as List == [300, -50, 21]
        writesTo(c, 0x11) == [[0xA0], [0x80]]
        f.getOffsets() as List == [300, -50, 21]

        when:
        f.calibrateOffsets(0)

        then:
        thrown(IllegalArgumentException)
    }

    def "status, temperature, sensor reset and heading"() {
        given:
        MockConnection c = mock()
        FastFull f = chip(c)

        when:
        c.setRegister(0x0F, 0xF6)
        c.setRegister(0x00, 0x88)

        then:
        f.whoAmI() == 0xC4
        f.readTemperature() == -10.0d
        f.readStatus() == 0x88
        f.pollInterrupt()

        when:
        c.setRegister(0x00, 0x07)

        then:
        !f.pollInterrupt()

        when:
        c.writes().clear()
        f.sensorReset()

        then:
        thrown(MAG3110Minimal.MAG3110Exception)
        writesTo(c, 0x11).first() == [0x90]
    }

    def "heading quadrants"() {
        given:
        MockConnection c = mock()
        FastFull f = chip(c)
        put(c, x, y, 0, 0x08)

        expect:
        Math.abs(f.heading() - want) < 1e-9

        where:
        x    | y    | want
        100  | 0    | 0.0d
        0    | 100  | 90.0d
        -100 | 0    | 180.0d
        0    | -100 | 270.0d
    }

    def "interrupt delivers the field through the pin"() {
        given:
        MockConnection c = mock()
        FastFull f = chip(c)
        FakePin pin = new FakePin()
        List<List<Double>> got = []

        when:
        f.onInterrupt({ double x, double y, double z -> got << [x, y, z] }, pin)
        put(c, 10, 20, 30, 0x08)
        pin.handler.onEdge()

        then:
        got.size() == 1
        Math.abs(got[0][0] - 1.0d) < 1e-9 && Math.abs(got[0][2] - 3.0d) < 1e-9

        when:
        f.offInterrupt()

        then:
        pin.handler == null
    }
}
