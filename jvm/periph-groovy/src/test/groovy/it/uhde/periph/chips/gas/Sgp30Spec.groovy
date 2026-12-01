package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Sgp30Spec extends Specification {

    /** Driver that records its waits instead of sleeping. */
    static class FastSgp30 extends Sgp30Full {
        List<Long> waits = []
        FastSgp30(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) { waits << ms }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length]
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]
        r
    }

    static byte[] words(int... ws) {
        List<Byte> out = []
        ws.each { int w -> out.addAll(b(w >> 8, w, Sgp30Minimal.crc8(b(w >> 8, w), 0, 2)) as List) }
        out as byte[]
    }

    static byte[] cmd(int c, int... args) { ((b(c >> 8, c) as List) + (words(args) as List)) as byte[] }

    static List<List<Byte>> writesOf(MockConnection c) {
        List<List<Byte>> w = c.writes().collect { it as List<Byte> }
        c.writes().clear()
        w
    }

    static List<List<Byte>> seq(byte[]... ws) { ws.collect { it as List<Byte> } }

    /** A single expected write (a lone byte[] would be spread into seq's varargs). */
    static List<List<Byte>> one(byte[] w) { [w as List<Byte>] }

    static FastSgp30 full(MockConnection c) {
        FastSgp30 s = new FastSgp30(c)
        assert c.writes().isEmpty()
        c.queueRead(words(0x0000, 0x0123, 0x4567))
        s.init()
        assert writesOf(c) == seq(cmd(0x3682), cmd(0x2003))
        assert s.waits == [1L, 10L]
        s.waits.clear()
        s
    }

    def "CRC-8 matches the datasheet"() {
        expect:
        Sgp30Minimal.crc8(b(0xBE, 0xEF), 0, 2) == 0x92
    }

    def "read measures the air quality"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        expect:
        c.queueRead(words(400, 0))
        s.read() == new Sgp30Minimal.Measurement(400, 0)
        writesOf(c) == one(cmd(0x2008))
        s.waits == [12L]
        c.queueRead(words(60000, 5))
        s.readCo2eq() == 60000
        c.queueRead(words(400, 60000))
        s.readTvoc() == 60000
        c.queueRead(words(13600, 18200))
        c.writes().clear()
        s.readRaw() == new Sgp30Full.RawSignals(13600, 18200)
        writesOf(c) == one(cmd(0x2050))
    }

    def "CRC error and short read raise"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        byte[] bad = words(812, 1234)
        bad[5] = (byte) (bad[5] ^ 0xFF)

        when:
        c.queueRead(bad)
        s.read()
        then:
        thrown(Sgp30Minimal.Sgp30Exception)

        when:
        c.queueRead(words(812))
        s.read()
        then:
        thrown(Sgp30Minimal.Sgp30Exception)
    }

    def "baseline is written in TVOC, CO2eq order"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        c.queueRead(words(0x8A3C, 0x91B2))

        when:
        def base = s.getBaseline()
        s.setBaseline(base.co2eq(), base.tvoc())
        then:
        base == new Sgp30Full.Baseline(0x8A3C, 0x91B2)
        writesOf(c) == seq(cmd(0x2015), cmd(0x201E, 0x91B2, 0x8A3C))

        when:
        s.setBaseline(0x10000, 0)
        then:
        thrown(IllegalArgumentException)
    }

    def "humidity is sent as 8.8 fixed point"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        double ah = Sgp30Minimal.absoluteHumidity(50.0d, 25.0d)

        when:
        s.setHumidity(15.5d)
        s.setHumidity(0.0d)
        s.setHumidity(11.57d)
        s.setHumidity(255.996d)
        then:
        writesOf(c) == seq(cmd(0x2061, 0x0F80), cmd(0x2061, 0), cmd(0x2061, 0x0B92), cmd(0x2061, 0xFFFF))

        when:
        double sent = s.setHumidityFromRh(50.0d, 25.0d)
        then:
        Math.abs(ah - 11.5d) < 0.1
        sent == ah
        writesOf(c) == one(cmd(0x2061, (int) Math.floor(ah * 256 + 0.5)))

        when:
        s.setHumidity(256.0d)
        then:
        thrown(IllegalArgumentException)
    }

    def "diagnostics and the general-call soft reset"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        def gc = new MockConnection()

        when:
        s.initAirQuality()
        c.queueRead(words(0xD400))
        boolean passed = s.selfTest()
        c.queueRead(words(0))
        boolean failed = s.selfTest()
        c.queueRead(words(0x0020))
        int features = s.featureSet()
        c.queueRead(words(0x0000, 0x0123, 0x4567))
        long serial = s.serialId()
        c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF))
        long maxSerial = s.serialId()
        then:
        passed && !failed
        s.waits[1] == 220L
        features == 0x0020
        serial == 0x000001234567L
        maxSerial == 0xFFFFFFFFFFFFL
        writesOf(c) == seq(cmd(0x2003), cmd(0x2032), cmd(0x2032), cmd(0x202F), cmd(0x3682), cmd(0x3682))

        when:
        s.softReset(gc)
        then:
        writesOf(gc) == one(b(0x06))
        writesOf(c) == one(cmd(0x2003))

        when:
        s.softReset(null)
        then:
        thrown(Sgp30Minimal.Sgp30Exception)
    }

    def "raw command access appends CRCs"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        c.queueRead(words(0xBEEF))

        when:
        int w = s.readWord(0x202F)
        s.writeCommand(0x2061, b(0xBE, 0xEF))
        s.writeCommand(0x2003, new byte[0])
        then:
        w == 0xBEEF
        writesOf(c) == seq(cmd(0x202F), b(0x20, 0x61, 0xBE, 0xEF, 0x92), b(0x20, 0x03))

        when:
        s.writeCommand(0x2061, b(1))
        then:
        thrown(IllegalArgumentException)
    }
}
