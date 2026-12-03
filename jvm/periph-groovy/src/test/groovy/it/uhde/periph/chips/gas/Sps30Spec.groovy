package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

class Sps30Spec extends Specification {

    /** Driver that records its waits instead of sleeping. */
    static class FastSps30 extends Sps30Full {
        List<Long> waits = []
        FastSps30(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) { waits << ms }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length]
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]
        r
    }

    /** Splits data into 2-byte words, each followed by its CRC. */
    static byte[] words(byte[] data) {
        byte[] out = new byte[data.length.intdiv(2) * 3]
        for (int i = 0; i < data.length.intdiv(2); i++) {
            out[3 * i] = data[2 * i]
            out[3 * i + 1] = data[2 * i + 1]
            out[3 * i + 2] = (byte) Sps30Minimal.crc8(data, 2 * i, 2)
        }
        out
    }

    static byte[] ptr(int p, byte[] data = new byte[0]) { ((b(p >> 8, p) as List) + (words(data) as List)) as byte[] }

    static byte[] string(String s) { words(Arrays.copyOf(s.getBytes(StandardCharsets.US_ASCII), 32)) }

    static byte[] measured() {
        ByteBuffer bb = ByteBuffer.allocate(40)
        [1.5f, 2.25f, 3.0f, 4.75f, 10.0f, 12.5f, 13.0f, 13.5f, 14.0f, 0.5f].each { bb.putFloat(it as float) }
        words(bb.array())
    }

    static final byte[] READY = words(b(0x00, 0x01))
    static final byte[] NOT_READY = words(b(0x00, 0x00))
    static final byte[] START = b(0x00, 0x10, 0x03, 0x00, 0xAC)
    static final Sps30Minimal.Mass MASS = new Sps30Minimal.Mass(1.5, 2.25, 3.0, 4.75)
    static final Sps30Minimal.NumberConcentration NUMBER = new Sps30Minimal.NumberConcentration(10.0, 12.5, 13.0, 13.5, 14.0)

    static List<List<Byte>> writesOf(MockConnection c) {
        List<List<Byte>> w = c.writes().collect { it as List<Byte> }
        c.writes().clear()
        w
    }

    static List<List<Byte>> seq(byte[]... ws) { ws.collect { it as List<Byte> } }

    /** A single expected write (a lone byte[] would be spread into seq's varargs). */
    static List<List<Byte>> one(byte[] w) { [w as List<Byte>] }

    static FastSps30 full(MockConnection c) {
        FastSps30 s = new FastSps30(c)
        assert c.writes().isEmpty()
        c.queueRead(string("00080000"))
        s.init()
        assert writesOf(c) == seq(ptr(0xD025), START)
        assert s.waits == [20L]
        s.waits.clear()
        s
    }

    def "CRC-8 matches the datasheet"() {
        expect:
        Sps30Minimal.crc8(b(0xBE, 0xEF), 0, 2) == 0x92
        Sps30Minimal.crc8(b(0x03, 0x00), 0, 2) == 0xAC
        Sps30Minimal.crc8(b(0x00, 0x00), 0, 2) == 0x81
    }

    def "read polls data-ready and returns the mass concentrations"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(READY)
        c.queueRead(measured())
        def m = s.read()

        then:
        m == MASS
        writesOf(c) == seq(ptr(0x0202), ptr(0x0300))
        s.waits.isEmpty()

        when:
        c.queueRead(NOT_READY)
        c.queueRead(NOT_READY)
        c.queueRead(READY)
        c.queueRead(measured())
        s.read()

        then:
        writesOf(c) == seq(ptr(0x0202), ptr(0x0202), ptr(0x0202), ptr(0x0300))
        s.waits == [100L, 100L]
    }

    def "read times out after 4 s"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        40.times { c.queueRead(NOT_READY) }

        when:
        s.read()

        then:
        thrown(Sps30Minimal.Sps30Exception)
        s.waits.sum() == 4000L
    }

    def "read rejects a CRC mismatch and a short read"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        byte[] bad = measured()
        bad[58] = (byte) (bad[58] ^ 0x01)

        when:
        c.queueRead(READY)
        c.queueRead(bad)
        s.read()

        then:
        thrown(Sps30Minimal.Sps30Exception)

        when:
        c.queueRead(READY)
        c.queueRead(new byte[30])
        s.read()

        then:
        thrown(Sps30Minimal.Sps30Exception)
    }

    def "init does not start the measurement after a CRC error"() {
        given:
        def c = new MockConnection()
        def s = new FastSps30(c)
        byte[] bad = string("00080000")
        bad[2] = (byte) (bad[2] ^ 0xFF)
        c.queueRead(bad)

        when:
        s.init()

        then:
        thrown(Sps30Minimal.Sps30Exception)
        c.writes().size() == 1
    }

    def "readAll and readNumberConcentration"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(READY)
        c.queueRead(measured())
        def all = s.readAll()
        c.queueRead(READY)
        c.queueRead(measured())
        def n = s.readNumberConcentration()

        then:
        all == new Sps30Minimal.Measurement(MASS, NUMBER, 0.5)
        n == NUMBER
    }

    def "dataReady checks the low byte"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        c.queueRead(READY)
        c.queueRead(NOT_READY)
        c.queueRead(words(b(0x01, 0x00)))

        expect:
        s.dataReady()
        !s.dataReady()
        !s.dataReady()
        writesOf(c) == seq(ptr(0x0202), ptr(0x0202), ptr(0x0202))
    }

    def "start and stop"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.stop()
        s.start()

        then:
        writesOf(c) == seq(ptr(0x0104), START)
        s.waits == [20L, 20L]
    }

    def "cleaning interval"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.setCleaningInterval(345600)
        s.setCleaningInterval(0xFFFFFFFFL)
        s.setCleaningInterval(0)

        then:
        writesOf(c) == seq(ptr(0x8004, b(0x00, 0x05, 0x46, 0x00)), ptr(0x8004, b(0xFF, 0xFF, 0xFF, 0xFF)), ptr(0x8004, b(0, 0, 0, 0)))

        when:
        s.setCleaningInterval(1L << 32)

        then:
        thrown(IllegalArgumentException)

        when:
        c.queueRead(words(b(0x00, 0x09, 0x3A, 0x80)))
        def v = s.getCleaningInterval()
        c.queueRead(words(b(0xFF, 0xFF, 0xFF, 0xFF)))
        def max = s.getCleaningInterval()

        then:
        v == 604800L
        max == 0xFFFFFFFFL
        writesOf(c) == seq(ptr(0x8004), ptr(0x8004))
    }

    def "fan cleaning and reset"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.startFanCleaning()
        s.reset()

        then:
        writesOf(c) == seq(ptr(0x5607), ptr(0xD304))
        s.waits == [10000L, 100L]
    }

    def "article code and serial number"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        c.queueRead(string("00080000"))
        c.queueRead(string("AB12CD34EF56GH78"))
        c.queueRead(words(("X" * 32).getBytes(StandardCharsets.US_ASCII)))

        expect:
        s.articleCode() == "00080000"
        s.serialNumber() == "AB12CD34EF56GH78"
        s.serialNumber() == "X" * 32
        writesOf(c) == seq(ptr(0xD025), ptr(0xD033), ptr(0xD033))
    }

    def "raw access"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(words(b(0xBE, 0xEF)))
        def w = s.readWord(0x0202)
        s.writeCommand(0x0010, b(0x03, 0x00))
        s.writeCommand(0x0104)

        then:
        w == b(0xBE, 0xEF)
        writesOf(c) == seq(ptr(0x0202), START, b(0x01, 0x04))

        when:
        s.writeCommand(0x0010, b(0x03))

        then:
        thrown(IllegalArgumentException)

        when:
        s.readWord(0x10000)

        then:
        thrown(IllegalArgumentException)
    }
}
