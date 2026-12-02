package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Sgp40Spec extends Specification {

    /** Driver that records its waits instead of sleeping. */
    static class FastSgp40 extends Sgp40Full {
        List<Long> waits = []
        FastSgp40(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) { waits << ms }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length]
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]
        r
    }

    static byte[] words(int... ws) {
        List<Byte> out = []
        ws.each { int w -> out.addAll(b(w >> 8, w, Sgp40Minimal.crc8(b(w >> 8, w), 0, 2)) as List) }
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

    static byte[] defaultCmd() { cmd(0x260F, 0x8000, 0x6666) }

    static FastSgp40 full(MockConnection c) {
        FastSgp40 s = new FastSgp40(c)
        assert c.writes().isEmpty()
        c.queueRead(words(0x0000, 0x0123, 0x4567))
        s.init()
        assert writesOf(c) == one(cmd(0x3682))
        s.waits.clear()
        s
    }

    def "CRC-8 matches the datasheet"() {
        expect:
        Sgp40Minimal.crc8(b(0xBE, 0xEF), 0, 2) == 0x92
        Sgp40Minimal.crc8(b(0x80, 0x00), 0, 2) == 0xA2
        Sgp40Minimal.crc8(b(0x66, 0x66), 0, 2) == 0x93
        Sgp40Minimal.crc8(b(0x00, 0x00), 0, 2) == 0x81
        Sgp40Minimal.crc8(b(0xFF, 0xFF), 0, 2) == 0xAC
    }

    def "read measures the VOC signal with the default compensation"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        expect:
        c.queueRead(words(30000))
        s.read() == new Sgp40Minimal.Measurement(30000, 0)
        writesOf(c) == one(defaultCmd())
        s.waits == [30L]
    }

    def "CRC error and short read raise"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        byte[] bad = words(31000)
        bad[2] = (byte) (bad[2] ^ 0xFF)

        when:
        c.queueRead(bad)
        s.read()

        then:
        thrown(Sgp40Minimal.Sgp40Exception)

        when:
        c.queueRead(b(0x79, 0x18))
        s.read()

        then:
        thrown(Sgp40Minimal.Sgp40Exception)
    }

    def "Gas Index Algorithm has a blackout, a sane range and reacts to a VOC event"() {
        given:
        def a = new Sgp40Minimal.GasIndexAlgorithm()
        def b = new Sgp40Minimal.GasIndexAlgorithm()

        expect:
        (0..<46).every { a.process(30000) == 0 }
        (0..<300).every { int v = a.process(30000); v >= 1 && v <= 500 }

        when:
        (0..<1500).each { b.process(30000) }
        int steady = b.process(30000)
        int drop = 0
        (0..<120).each { drop = b.process(25000) }

        then:
        steady >= 50 && steady <= 150
        drop > steady

        when:
        b.reset()

        then:
        b.process(30000) == 0
    }

    def "compensation words are converted, clamped and stored"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        byte[] live = cmd(0x260F, 29491, 25278)

        when:
        [null, [50d, 25d], [100d, 130d], [0d, -45d], [150d, 200d], [45d, 22.5d]].each { pair ->
            c.queueRead(words(31000))
            if (pair == null) s.readRaw() else s.readRaw((double) pair[0], (double) pair[1])
        }

        then:
        writesOf(c) == seq(defaultCmd(), defaultCmd(), cmd(0x260F, 0xFFFF, 0xFFFF), cmd(0x260F, 0, 0),
                cmd(0x260F, 0xFFFF, 0xFFFF), live)

        when:
        s.setCompensation(45d, 22.5d)
        3.times { c.queueRead(words(31000)) }
        s.readRaw()
        s.read()
        s.readVocIndex()

        then:
        writesOf(c) == seq(live, live, live)

        when:
        s.clearCompensation()
        c.queueRead(words(31000))
        s.readRaw()

        then:
        writesOf(c) == one(defaultCmd())
    }

    def "VOC index follows the blackout and restarts after reset"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        expect:
        (0..<46).every { c.queueRead(words(30000)); s.readVocIndex() == 0 }
        c.queueRead(words(30000))
        s.readVocIndex() in 1..500
        c.queueRead(words(30000))
        s.readVocIndex(50d, 25d) in 1..500
        s.resetAlgorithm()
        c.queueRead(words(30000))
        s.readVocIndex() == 0
    }

    def "diagnostics and the general-call reset"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        def gc = new MockConnection()

        when:
        c.queueRead(words(0xD400))
        boolean ok = s.selfTest()
        c.queueRead(words(0x4B00))
        boolean failed = s.selfTest()
        c.queueRead(words(0xD4FF))
        boolean ignored = s.selfTest()
        s.heaterOff()
        c.queueRead(words(0x0000, 0x0123, 0x4567))
        long serial = s.serialNumber()
        c.queueRead(words(0xFFFF, 0xFFFF, 0xFFFF))
        long serialMax = s.serialNumber()

        then:
        ok
        !failed
        ignored
        serial == 0x000001234567L
        serialMax == 0xFFFFFFFFFFFFL
        s.waits[0] == 320L
        writesOf(c) == seq(cmd(0x280E), cmd(0x280E), cmd(0x280E), cmd(0x3615), cmd(0x3682), cmd(0x3682))

        when:
        s.softReset(gc)

        then:
        writesOf(gc) == one(b(0x06))
        c.writes().isEmpty()

        when:
        s.softReset(null)

        then:
        thrown(Sgp40Minimal.Sgp40Exception)
    }

    def "raw access appends CRCs and validates arguments"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(words(0xBEEF))
        int w = s.readWord(0x3682)
        s.writeCommand(0x260F, b(0xBE, 0xEF))
        s.writeCommand(0x3615, new byte[0])

        then:
        w == 0xBEEF
        writesOf(c) == seq(cmd(0x3682), b(0x26, 0x0F, 0xBE, 0xEF, 0x92), b(0x36, 0x15))

        when:
        s.writeCommand(0x260F, b(1))

        then:
        thrown(IllegalArgumentException)

        when:
        s.readWord(0x10000)

        then:
        thrown(IllegalArgumentException)
    }
}
