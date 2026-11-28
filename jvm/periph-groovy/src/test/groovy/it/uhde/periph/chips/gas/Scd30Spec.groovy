package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Scd30Spec extends Specification {

    static byte[] b(int... v) {
        byte[] r = new byte[v.length]
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]
        r
    }

    static byte[] word(int v) { b(v >> 8, v, Scd30Minimal.crc8(b(v >> 8, v), 0, 2)) }

    static byte[] cmd(int c) { b(c >> 8, c) }

    static byte[] cmd(int c, int a) { ((cmd(c) as List) + (word(a) as List)) as byte[] }

    static byte[] meas(float co2, float t, float rh) {
        List<Byte> out = []
        [co2, t, rh].each { float f ->
            int bits = Float.floatToIntBits(f)
            out.addAll(word(bits >>> 16) as List)
            out.addAll(word(bits & 0xFFFF) as List)
        }
        out as byte[]
    }

    static byte[] last(MockConnection c) { c.writes().get(c.writes().size() - 1) }

    static Scd30Full full(MockConnection c) {
        Scd30Full s = new Scd30Full(c)
        s.readDelayMs = 0
        s.pollMs = 0
        s.resetMs = 0
        c.queueRead(word(0x0342))
        c.queueRead(word(2))
        s.init()
        s
    }

    def "CRC-8 matches the interface description"() {
        expect:
        Scd30Minimal.crc8(b(0xBE, 0xEF), 0, 2) == 0x92
        Scd30Minimal.crc8(b(0, 0), 0, 2) == 0x81
    }

    def "init reads firmware and interval, starts; read polls until ready"() {
        given:
        def c = new MockConnection()
        def m = new Scd30Minimal(c)

        expect:
        c.writes().isEmpty()

        when:
        m.readDelayMs = 0
        m.pollMs = 0
        c.queueRead(word(0x0342))
        c.queueRead(word(2))
        m.init()

        then:
        c.writes()[0] == cmd(0xD100)
        c.writes()[1] == cmd(0x4600)
        c.writes()[2] == cmd(0x0010, 0)

        when:
        c.writes().clear()
        c.queueRead(word(0))
        c.queueRead(word(1))
        c.queueRead(meas(812.5f, 23.25f, 45.5f))
        def r = m.read()

        then:
        r == new Scd30Minimal.Measurement(812.5, 23.25, 45.5)
        c.writes().size() == 3
        last(c) == cmd(0x0300)
    }

    def "single values, data ready and current measurement"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(word(1)); c.queueRead(meas(400f, 20f, 50f))
        def co2 = s.readCo2()
        c.queueRead(word(1)); c.queueRead(meas(400f, -5.5f, 50f))
        def t = s.readTemperature()
        c.queueRead(word(1)); c.queueRead(meas(400f, 20f, 61.25f))
        def h = s.readHumidity()
        c.queueRead(word(1))
        def r1 = s.dataReady()
        c.queueRead(word(0))
        def r2 = s.dataReady()
        c.writes().clear()
        c.queueRead(meas(1000f, 21f, 40f))
        def m = s.readMeasurement()

        then:
        co2 == 400.0d
        t == -5.5d
        h == 61.25d
        r1
        !r2
        m.co2Ppm() == 1000.0d
        c.writes().size() == 1
    }

    def "CRC errors, bus errors and timeouts raise"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        byte[] bad = meas(1f, 2f, 3f)
        bad[17] = (byte) (bad[17] ^ 1)

        when:
        c.queueRead(bad)
        s.readMeasurement()

        then:
        thrown(Scd30Minimal.Scd30Exception)

        when:
        c.failNextReads(1)
        s.readWord(0x0202)

        then:
        thrown(IOException)

        when:
        s.@interval = 0
        s.marginMs = 0
        c.queueRead(word(0))
        s.read()

        then:
        thrown(Scd30Minimal.Scd30Exception)
    }

    def "start converts Pa to mbar, rejects out-of-range pressure, stop"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.start(pa)

        then:
        last(c) == cmd(0x0010, mbar)

        where:
        pa     | mbar
        101325 | 1013
        70049  | 700
        70050  | 701
        0      | 0
    }

    def "start rejects out-of-range pressure without bus traffic"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        int n = c.writes().size()

        when:
        s.start(pa)

        then:
        thrown(IllegalArgumentException)
        c.writes().size() == n

        where:
        pa << [69999, 140001]
    }

    def "stop"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.stop()

        then:
        last(c) == cmd(0x0104)
    }

    def "settings"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.setInterval(5)
        def w1 = last(c)
        c.queueRead(word(5))
        def iv = s.getInterval()
        s.setAutoCalibration(true)
        def w2 = last(c)
        s.setAutoCalibration(false)
        def w3 = last(c)
        c.queueRead(word(1))
        def asc = s.getAutoCalibration()
        s.setForcedCalibration(420)
        def w4 = last(c)
        c.queueRead(word(400))
        def frc = s.getForcedCalibration()
        s.setTemperatureOffset(1.5)
        def w5 = last(c)
        s.setTemperatureOffset(0.014)
        def w6 = last(c)
        c.queueRead(word(275))
        def off = s.getTemperatureOffset()
        s.setAltitude(520)
        def w7 = last(c)
        c.queueRead(word(520))
        def alt = s.getAltitude()
        c.queueRead(word(0x0342))
        def fw = s.firmwareVersion()

        then:
        w1 == cmd(0x4600, 5)
        iv == 5
        w2 == cmd(0x5306, 1)
        w3 == cmd(0x5306, 0)
        asc
        w4 == cmd(0x5204, 420)
        frc == 400
        w5 == cmd(0x5403, 150)
        w6 == cmd(0x5403, 1)
        Math.abs(off - 2.75) < 1e-9
        w7 == cmd(0x5102, 520)
        alt == 520
        fw == [3, 66] as int[]
    }

    def "setters reject out-of-range arguments"() {
        given:
        def s = full(new MockConnection())

        when:
        call(s)

        then:
        thrown(IllegalArgumentException)

        where:
        call << [
            { Scd30Full x -> x.setInterval(1) },
            { Scd30Full x -> x.setInterval(1801) },
            { Scd30Full x -> x.setForcedCalibration(399) },
            { Scd30Full x -> x.setForcedCalibration(2001) },
            { Scd30Full x -> x.setTemperatureOffset(-0.5) },
            { Scd30Full x -> x.setTemperatureOffset(655.36) },
            { Scd30Full x -> x.setTemperatureOffset(Double.NaN) },
            { Scd30Full x -> x.setAltitude(65536) },
            { Scd30Full x -> x.writeWord(0x10000, 0) },
        ]
    }

    def "raw access and soft reset"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(word(0xBEEF))
        def w = s.readWord(0x1234)
        def w1 = last(c)
        s.writeWord(0x5102, 0xBEEF)
        def w2 = last(c)
        s.start(95000)
        c.writes().clear()
        s.softReset()
        def n1 = c.writes().size()
        def w3 = last(c)
        s.stop()
        c.writes().clear()
        s.softReset()
        def n2 = c.writes().size()

        then:
        w == 0xBEEF
        w1 == cmd(0x1234)
        w2 == b(0x51, 0x02, 0xBE, 0xEF, 0x92)
        n1 == 2
        w3 == cmd(0x0010, 950)
        n2 == 1
    }

    def "an out-of-range stored interval falls back to 2 s"() {
        given:
        def c = new MockConnection()
        def s = new Scd30Full(c)
        s.readDelayMs = 0
        c.queueRead(word(0x0342))
        c.queueRead(word(0))

        when:
        s.init()

        then:
        s.@interval == 2
    }
}
