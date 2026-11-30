package it.uhde.periph.chips.gas

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Scd41Spec extends Specification {

    /** Driver on a fake clock: delays advance the clock instead of waiting. */
    static class FastScd41 extends Scd41Full {
        long clock
        FastScd41(MockConnection c) { super(c) }
        @Override protected void delayMs(long ms) { clock += ms }
        @Override protected long nowMs() { clock }
    }

    static byte[] b(int... v) {
        byte[] r = new byte[v.length]
        for (int i = 0; i < v.length; i++) r[i] = (byte) v[i]
        r
    }

    static byte[] word(int v) { b(v >> 8, v, Scd41Minimal.crc8(b(v >> 8, v), 0, 2)) }

    static byte[] words(int... ws) {
        List<Byte> out = []
        ws.each { int w -> out.addAll(word(w) as List) }
        out as byte[]
    }

    static byte[] cmd(int c) { b(c >> 8, c) }

    static byte[] cmd(int c, int a) { ((cmd(c) as List) + (word(a) as List)) as byte[] }

    static final byte[] STOP = cmd(0x3F86)
    static final byte[] START = cmd(0x21B1)
    static final byte[] START_LP = cmd(0x21AC)

    static List<List<Byte>> writesOf(MockConnection c) {
        List<List<Byte>> w = c.writes().collect { it as List<Byte> }
        c.writes().clear()
        w
    }

    static List<List<Byte>> seq(byte[]... ws) { ws.collect { it as List<Byte> } }

    static FastScd41 full(MockConnection c) {
        FastScd41 s = new FastScd41(c)
        assert c.writes().isEmpty()
        c.queueRead(words(0x1234, 0x5678, 0x9ABC))
        s.init()
        assert writesOf(c) == seq(STOP, cmd(0x3682), START)
        s
    }

    def "CRC-8 matches the datasheet"() {
        expect:
        Scd41Minimal.crc8(b(0xBE, 0xEF), 0, 2) == 0x92
        Scd41Minimal.crc8(b(0x07, 0xE6), 0, 2) == 0x48
    }

    def "read polls the data-ready status and converts the sample"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        c.queueRead(word(0)); c.queueRead(word(0x8000)); c.queueRead(word(0x8006))
        c.queueRead(b(0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C))

        when:
        def m = s.read()

        then:
        m.co2Ppm() == 500.0d
        Math.abs(m.temperatureC() - 25.0d) < 0.01
        Math.abs(m.humidityRh() - 37.0d) < 0.01
        writesOf(c) == seq(cmd(0xE4B8), cmd(0xE4B8), cmd(0xE4B8), cmd(0xEC05))
    }

    def "single values, data ready and read measurement"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        expect:
        c.queueRead(word(1)); c.queueRead(words(812, 0x6667, 0x5EB9))
        s.readCo2() == 812.0d
        c.queueRead(word(1)); c.queueRead(words(400, 0, 0x5EB9))
        s.readTemperature() == -45.0d
        c.queueRead(word(1)); c.queueRead(words(400, 0x6667, 0x8000))
        s.readHumidity() == 50.0d
        c.queueRead(word(0x07FF))
        s.dataReady()
        c.queueRead(word(0xF800))
        !s.dataReady()
        c.writes().clear()
        c.queueRead(words(1000, 0x6667, 0x5EB9))
        s.readMeasurement().co2Ppm() == 1000.0d
        writesOf(c) == [cmd(0xEC05) as List<Byte>]
    }

    def "CRC error, short read and timeout raise"() {
        given:
        def c = new MockConnection()
        def s = full(c)
        byte[] bad = words(1, 2, 3)
        bad[8] = (byte) (bad[8] ^ 1)

        when:
        c.queueRead(bad)
        s.readMeasurement()
        then:
        thrown(Scd41Minimal.Scd41Exception)

        when:
        c.queueRead(b(0, 1))
        s.readWord(0xE4B8)
        then:
        thrown(Scd41Minimal.Scd41Exception)

        when:
        s.clock = 0
        80.times { c.queueRead(word(0)) }
        s.read()
        then:
        thrown(Scd41Minimal.Scd41Exception)
        s.clock >= 6000 && s.clock < 6300
    }

    def "idle-only setters stop and restart the measurement"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.setTemperatureOffset(5.4d)
        then:
        writesOf(c) == seq(STOP, cmd(0x241D, 0x07E6), START)

        when:
        c.queueRead(word(1498))
        double offset = s.getTemperatureOffset()
        c.writes().clear()
        s.setAltitude(520)
        def alt = writesOf(c)
        c.queueRead(word(520))
        int altitude = s.getAltitude()
        c.writes().clear()
        s.setAmbientPressure(101325)
        s.setAmbientPressure(101350)
        def pressure = writesOf(c)
        s.setAutoCalibration(false)
        s.setAutoCalibration(true)
        def asc = writesOf(c)
        c.queueRead(word(1))
        boolean ascOn = s.getAutoCalibration()
        c.queueRead(word(0))
        boolean ascOff = s.getAutoCalibration()
        then:
        Math.abs(offset - 4.0d) < 0.01
        alt == seq(STOP, cmd(0x2427, 520), START)
        altitude == 520
        pressure == seq(cmd(0xE000, 1013), cmd(0xE000, 1014))
        asc == seq(STOP, cmd(0x2416, 0), START, STOP, cmd(0x2416, 1), START)
        ascOn
        !ascOff
    }

    def "out-of-range arguments are rejected"() {
        given:
        def s = full(new MockConnection())

        when:
        call(s)
        then:
        thrown(IllegalArgumentException)

        where:
        call << [
            { Scd41Full d -> d.setTemperatureOffset(-0.5d) },
            { Scd41Full d -> d.setTemperatureOffset(175.0d) },
            { Scd41Full d -> d.setAltitude(65536) },
            { Scd41Full d -> d.setAmbientPressure(6553550) },
            { Scd41Full d -> d.forceRecalibration(65536) },
            { Scd41Full d -> d.writeWord(0x10000, 0) },
        ]
    }

    def "forced recalibration returns the correction and restarts on failure"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(word(0x8000 - 20))
        int corr = s.forceRecalibration(420)
        then:
        corr == -20
        writesOf(c) == seq(STOP, cmd(0x362F, 420), START)

        when:
        c.queueRead(word(0xFFFF))
        s.forceRecalibration(420)
        then:
        thrown(Scd41Minimal.Scd41Exception)
        (c.writes().last() as List) == (START as List)
    }

    def "serial number, self test, persist, factory reset and reinit"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(words(0x1234, 0x5678, 0x9ABC))
        long serial = s.serialNumber()
        c.queueRead(word(0))
        boolean ok = s.selfTest()
        c.queueRead(word(1))
        boolean bad = s.selfTest()
        c.writes().clear()
        s.persistSettings()
        s.factoryReset()
        s.reinit()
        then:
        serial == 0x123456789ABCL
        ok
        !bad
        writesOf(c) == seq(STOP, cmd(0x3615), START, STOP, cmd(0x3632), START, STOP, cmd(0x3646), START)
    }

    def "modes: low power restart and idle without stop"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        s.startLowPowerPeriodic()
        s.setAltitude(0)
        def lp = writesOf(c)
        s.stopPeriodic()
        s.setAltitude(100)
        s.startPeriodic()
        then:
        lp == seq(STOP, START_LP, STOP, cmd(0x2427, 0), START_LP)
        writesOf(c) == seq(STOP, cmd(0x2427, 100), START)
    }

    def "single-shot measurements stop and restart the periodic measurement"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(words(650, 0x6667, 0x5EB9))
        def m = s.measureSingleShot()
        then:
        m.co2Ppm() == 650.0d
        Math.abs(m.temperatureC() - 25.0d) < 0.01d
        Math.abs(m.humidityRh() - 37.0d) < 0.01d
        writesOf(c) == seq(STOP, cmd(0x219D), cmd(0xEC05), START)

        when:
        c.queueRead(words(0, 0x6667, 0x8000))
        def r = s.measureSingleShotRhtOnly()
        then:
        Math.abs(r.temperatureC() - 25.0d) < 0.01d
        r.humidityRh() == 50.0d
        writesOf(c) == seq(STOP, cmd(0x2196), cmd(0xEC05), START)

        when:
        s.stopPeriodic()
        c.writes().clear()
        c.queueRead(words(700, 0x6667, 0x5EB9))
        def idle = s.measureSingleShot()
        then:
        idle.co2Ppm() == 700.0d
        writesOf(c) == seq(cmd(0x219D), cmd(0xEC05))

        when:
        byte[] bad = words(1, 2, 3)
        bad[2] = (byte) (bad[2] ^ 1)
        c.queueRead(bad)
        s.measureSingleShot()
        then:
        thrown(Scd41Minimal.Scd41Exception)
    }

    def "raw read and write"() {
        given:
        def c = new MockConnection()
        def s = full(c)

        when:
        c.queueRead(word(0xBEEF))
        int w = s.readWord(0x1234)
        s.writeWord(0x2427, 0xBEEF)
        then:
        w == 0xBEEF
        writesOf(c) == seq(cmd(0x1234), b(0x24, 0x27, 0xBE, 0xEF, 0x92))
    }
}
