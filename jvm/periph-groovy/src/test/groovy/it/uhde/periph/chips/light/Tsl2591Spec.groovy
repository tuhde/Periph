package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Tsl2591Spec extends Specification {

    def setupSpec() {
        Tsl2591Minimal.waitPercent = 0   // skip the waits
    }

    static double ref(double ch0, double ch1, double again, double ms) {
        (ch0 - ch1) * (1d - ch1 / ch0) / (ms * again / 408d)
    }

    static boolean near(double a, double b) { Math.abs(a - b) <= 1e-9 * Math.max(1d, Math.abs(b)) }

    static void counts(MockConnection c, int ch0, int ch1) {
        c.setRegister(0xB4, ch0 & 0xFF, ch0 >> 8, ch1 & 0xFF, ch1 >> 8)
    }

    static MockConnection mock() {
        def c = new MockConnection()
        c.setRegister(0xB2, 0x50, 0x01)
        return c
    }

    static List<List<Integer>> regWrites(MockConnection c) {
        c.writes().findAll { it.length > 1 }.collect { byte[] w -> w.collect { it & 0xFF } }
    }

    static List<Integer> last(MockConnection c) { regWrites(c).last() }

    /** Counts follow the CONFIG gain: the light level is fixed. */
    static class LightMock extends MockConnection {
        final double base

        LightMock(double base) {
            this.base = base
            setRegister(0xB2, 0x50, 0x01)
        }

        @Override
        byte[] writeRead(byte[] data, int n) throws IOException {
            if ((data[0] & 0xFF) == 0xB4) {
                double f = [1d, 25d, 428d, 9876d][(registers().getOrDefault(0xA1, 0) >> 4) & 3]
                counts(this, (int) Math.min(65535d, Math.floor(base * f)), (int) Math.min(65535d, Math.floor(base * f * 0.2d)))
            }
            return super.writeRead(data, n)
        }
    }

    static class FakePin implements InputPin {
        EdgeHandler handler
        void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h }
        void offEdge(EdgeHandler h) { if (handler.is(h)) handler = null }
        boolean isHigh() { false }
        void close() {}
    }

    def "init checks the ID, selects medium gain / 100 ms and enables the ALS"() {
        given:
        def c = mock()

        when:
        def chip = new Tsl2591Full(c)

        then:
        regWrites(c) == [[0xA1, 0x10], [0xA0, 0x03]]
        chip.getGain() == Tsl2591Minimal.GAIN_MEDIUM
        chip.getIntegrationTime() == 0
    }

    def "init rejects a wrong ID"() {
        given:
        def c = new MockConnection()
        c.setRegister(0xB2, 0x00, 0x01)

        when:
        new Tsl2591Minimal(c)

        then:
        thrown(IOException)
    }

    def "init times out without AVALID"() {
        given:
        def c = new MockConnection()
        c.setRegister(0xB2, 0x50, 0x00)

        when:
        new Tsl2591Minimal(c)

        then:
        thrown(IOException)
    }

    def "read applies the ams formula"() {
        given:
        def c = mock()
        counts(c, 1000, 200)
        def chip = new Tsl2591Full(c)

        when:
        double lux = chip.read()

        then:
        near(lux, ref(1000, 200, 25, 100))
        Math.abs(lux - 104.448d) < 1e-3
        near(chip.readLux(), lux)
        chip.readRaw() == [1000, 200] as int[]
    }

    def "zero and saturated readings"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)

        when:
        counts(c, 0, 0)
        then:
        chip.read() == 0d

        when:
        counts(c, 36863, 100)
        chip.read()
        then:
        def e = thrown(Tsl2591Minimal.SaturatedException)
        e.ch0 == 36863

        when:
        counts(c, 40000, 100)
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_200MS)
        then:
        chip.read() > 0

        when:
        counts(c, 65535, 100)
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_600MS)
        chip.read()
        then:
        thrown(Tsl2591Minimal.SaturatedException)
    }

    def "calculateLux covers every gain and integration time"() {
        expect:
        near(Tsl2591Minimal.calculateLux(5000, 1200, g << 4, a), ref(5000, 1200, [1d, 25d, 428d, 9876d][g], (a + 1) * 100d))

        where:
        [g, a] << [0..3, 0..5].combinations()
    }

    def "calculateLux rejects invalid settings and saturationCount follows the integration time"() {
        when:
        Tsl2591Minimal.calculateLux(1, 0, 0x40, 0)
        then:
        thrown(IllegalArgumentException)

        when:
        Tsl2591Minimal.calculateLux(1, 0, 0, 6)
        then:
        thrown(IllegalArgumentException)

        expect:
        Tsl2591Minimal.saturationCount(0) == 36863
        Tsl2591Minimal.saturationCount(5) == 65535
    }

    def "gain and integration time restart the integration"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)

        when:
        c.writes().clear()
        chip.setGain(Tsl2591Minimal.GAIN_HIGH)
        then:
        regWrites(c) == [[0xA1, 0x20], [0xA0, 0x01], [0xA0, 0x03]]
        chip.getGain() == Tsl2591Minimal.GAIN_HIGH

        when:
        c.writes().clear()
        chip.setIntegrationTime(Tsl2591Minimal.ATIME_300MS)
        then:
        regWrites(c)[0] == [0xA1, 0x22]
        chip.getIntegrationTime() == 2
        Math.abs(chip.integrationTime() - 0.3d) < 1e-12

        when:
        chip.setGain(0x15)
        then:
        thrown(IllegalArgumentException)

        when:
        chip.setIntegrationTime(6)
        then:
        thrown(IllegalArgumentException)

        when:
        chip.disable()
        c.writes().clear()
        chip.setGain(Tsl2591Minimal.GAIN_LOW)
        then:
        regWrites(c) == [[0xA1, 0x02]]
    }

    def "autoGain steps toward the target range"() {
        expect:
        new Tsl2591Full(new LightMock(base)).autoGain(lo, hi) == expected

        where:
        base   | lo  | hi    || expected
        0.5d   | 100 | 30000 || Tsl2591Minimal.GAIN_HIGH
        2000d  | 100 | 30000 || Tsl2591Minimal.GAIN_LOW
        100d   | 100 | 30000 || Tsl2591Minimal.GAIN_MEDIUM
        0.001d | 100 | 30000 || Tsl2591Minimal.GAIN_MAX
        1e6d   | 100 | 30000 || Tsl2591Minimal.GAIN_LOW
        10d    | 10  | 100   || Tsl2591Minimal.GAIN_LOW
    }

    def "power, status and ID"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)

        when:
        c.writes().clear()
        chip.disable()
        chip.enable()
        then:
        regWrites(c) == [[0xA0, 0x00], [0xA0, 0x03]]
        chip.dataValid()

        when:
        c.setRegister(0xB3, 0x00)
        then:
        !chip.dataValid()

        when:
        c.setRegister(0xB3, 0x31)
        def st = chip.status()
        then:
        st.avalid && st.aint && st.npintr

        when:
        c.setRegister(0xB3, 0x10)
        st = chip.status()
        then:
        !st.avalid && st.aint && !st.npintr
        chip.deviceId() == 0x50
    }

    def "thresholds, persistence and sleep-after-interrupt"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)

        when:
        chip.setThresholds(0x1234, 0xABCD)
        then:
        last(c) == [0xA4, 0x34, 0x12, 0xCD, 0xAB]

        when:
        chip.setThresholds(100, 200, true)
        then:
        last(c) == [0xA8, 100, 0, 200, 0]

        when:
        chip.setThresholds(-1, 10)
        then:
        thrown(IllegalArgumentException)

        when:
        def codes = [3, 60, 4, 12].collect { int cycles -> chip.setPersistence(cycles); last(c) }
        then:
        codes == [[0xAC, 3], [0xAC, 15], [0xAC, 3], [0xAC, 5]]

        when:
        chip.setPersistence(61)
        then:
        thrown(IllegalArgumentException)

        when:
        chip.setSleepAfterInterrupt(true)
        then:
        last(c) == [0xA0, 0x43]

        when:
        chip.setSleepAfterInterrupt(false)
        then:
        last(c) == [0xA0, 0x03]
    }

    def "interrupt enables and special functions"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)

        when:
        chip.enableInterrupt(Tsl2591Full.SOURCE_ALS)
        then:
        last(c) == [0xA0, 0x13]

        when:
        chip.enableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST)
        then:
        last(c) == [0xA0, 0x93]

        when:
        chip.disable()
        then:
        last(c) == [0xA0, 0x90]

        when:
        chip.enable()
        chip.disableInterrupt(Tsl2591Full.SOURCE_ALS | Tsl2591Full.SOURCE_NO_PERSIST)
        then:
        last(c) == [0xA0, 0x03]

        when:
        c.writes().clear()
        chip.forceInterrupt()
        chip.clearInterrupt()
        chip.clearInterrupt(true, false)
        chip.clearInterrupt(false, true)
        then:
        c.writes().collect { byte[] w -> w.collect { it & 0xFF } } == [[0xE4], [0xE6], [0xEA], [0xE7]]
    }

    def "pollInterrupt clears what it reports"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)
        c.setRegister(0xB3, status)
        c.writes().clear()

        when:
        int r = chip.pollInterrupt()
        def single = c.writes().findAll { it.length == 1 && (it[0] & 0xFF) >= 0xE0 }.collect { it[0] & 0xFF }

        then:
        r == expected
        single == clear

        where:
        status || expected | clear
        0x01   || 0x00     | []
        0x11   || 0x10     | [0xE6]
        0x21   || 0x20     | [0xEA]
        0x31   || 0x30     | [0xE7]
    }

    def "onInterrupt delivers the pending sources on an edge"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)
        def pin = new FakePin()
        def seen = []

        when:
        chip.onInterrupt({ int s -> seen << s } as java.util.function.IntConsumer, pin)
        c.setRegister(0xB3, 0x11)
        pin.handler.onEdge()
        c.setRegister(0xB3, 0x01)
        pin.handler.onEdge()
        then:
        seen == [0x10]

        when:
        chip.offInterrupt()
        then:
        pin.handler == null
    }

    def "reset re-applies the Minimal defaults despite a NACK"() {
        given:
        def c = mock()
        def chip = new Tsl2591Full(c)
        chip.setGain(Tsl2591Minimal.GAIN_MAX)
        chip.enableInterrupt(Tsl2591Full.SOURCE_ALS)
        c.writes().clear()
        c.failNextWrites(1, 0)

        when:
        chip.reset()

        then:
        regWrites(c) == [[0xA1, 0x80], [0xA1, 0x10], [0xA0, 0x03]]
        chip.getGain() == Tsl2591Minimal.GAIN_MEDIUM
        chip.getIntegrationTime() == 0
    }
}
