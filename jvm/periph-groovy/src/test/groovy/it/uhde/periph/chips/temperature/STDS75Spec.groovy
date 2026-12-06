package it.uhde.periph.chips.temperature

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class STDS75Spec extends Specification {

    /**
     * Pointer-addressed variant of {@link MockConnection}: {@code TEMP}/{@code THYS}/{@code TOS} are
     * 16 bits wide at consecutive pointer values and {@code CONF} is one byte, which would overlap in
     * the shared mock's byte-slot model. Each pointer owns its bytes here.
     */
    static class PointerMock extends MockConnection {
        final Map<Integer, byte[]> regs = new ConcurrentHashMap<>([
                (0x00): [0x00, 0x00] as byte[], (0x01): [0x00] as byte[],
                (0x02): [0x4B, 0x00] as byte[], (0x03): [0x50, 0x00] as byte[]])
        final List<byte[]> log = new CopyOnWriteArrayList<>()

        @Override
        void write(byte[] data) throws IOException {
            log.add(data.clone())
            if (data.length > 1) regs[data[0] & 0xFF] = Arrays.copyOfRange(data, 1, data.length)
        }

        @Override
        byte[] writeRead(byte[] data, int n) throws IOException {
            log.add(data.clone())
            byte[] r = regs.getOrDefault(data[0] & 0xFF, new byte[0])
            byte[] out = new byte[n]
            System.arraycopy(r, 0, out, 0, Math.min(n, r.length))
            return out
        }

        void temp(int w) { regs[0x00] = [(byte) (w >> 8), (byte) w] as byte[] }

        int word(int reg) { ((regs[reg][0] & 0xFF) << 8) | (regs[reg][1] & 0xFF) }

        int conf() { regs[0x01][0] & 0xFF }
    }

    def "Minimal construction makes no bus access"() {
        given:
        def m = new PointerMock()

        when:
        new STDS75Minimal(m)

        then:
        m.log.isEmpty()
    }

    def "temperature #word decodes to #celsius °C"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Minimal(m)
        m.temp(word)

        expect:
        s.readTemperature() == celsius
        m.log.last() == [0x00] as byte[]

        where:
        word        | celsius
        0x7D00      | 125.0d
        0x1900      | 25.0d
        0x0A20      | 10.125d
        0x0080      | 0.5d
        0x0010      | 0.0625d
        0x0000      | 0.0d
        0xFF80      | -0.5d
        0xE700      | -25.0d
        0xC900      | -55.0d
    }

    def "Full reads CONF once at construction and decodes the raw count"() {
        given:
        def m = new PointerMock()
        m.regs[0x01] = [(byte) 0xFA] as byte[]

        when:
        def s = new STDS75Full(m)

        then:
        m.log.size() == 1
        m.log[0] == [0x01] as byte[]

        when:
        m.temp(0x1900)
        def a = s.readRaw()
        m.temp(0xC900)
        def b = s.readRaw()

        then:
        a == 0x1900
        b == -0x3700
        s.readConfig() == 0xFA
    }

    def "fault tolerance #count sets FT to #bits"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)

        when:
        s.setFaultTolerance(count)

        then:
        m.conf() == bits

        where:
        count | bits
        1     | 0x00
        2     | 0x08
        4     | 0x10
        6     | 0x18
    }

    def "resolution #bits sets RC to #code and conversion time #tc"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)

        when:
        s.setResolution(bits)

        then:
        m.conf() == code
        s.getResolution() == bits
        Math.abs(s.conversionTime() - tc) < 1e-9

        where:
        bits | code | tc
        9    | 0x00 | 0.15d
        10   | 0x20 | 0.3d
        11   | 0x40 | 0.6d
        12   | 0x60 | 1.2d
    }

    def "an unsupported resolution is rejected without bus access"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)
        def before = m.log.size()

        when:
        s.setResolution(bad)

        then:
        thrown(IllegalArgumentException)
        m.log.size() == before

        where:
        bad << [8, 13]
    }

    def "an unsupported fault tolerance is rejected without bus access"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)
        def before = m.log.size()

        when:
        s.setFaultTolerance(3)

        then:
        thrown(IllegalArgumentException)
        m.log.size() == before
    }

    def "CONF changes are read-modify-write on the shadow"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)

        when:
        s.setPolarity(true)
        s.setThermostatMode(true)
        s.setResolution(12)
        s.shutdown()

        then:
        m.conf() == 0x67

        when:
        m.log.clear()
        def down = s.isShutdown()

        then:
        down
        m.log.size() == 1

        when:
        s.wake()
        s.setPolarity(false)
        s.setThermostatMode(false)
        s.setResolution(9)

        then:
        m.conf() == 0x00
        !s.isShutdown()

        when:
        m.log.clear()
        s.setFaultTolerance(2)

        then:
        m.log.size() == 1
        m.log[0] == [0x01, 0x08] as byte[]

        when:
        s.writeConfig(0xFF)

        then:
        m.conf() == 0x7F

        when:
        m.regs[0x01] = [0x01] as byte[]
        s.readConfig()
        s.setThermostatMode(true)

        then:
        m.conf() == 0x03
    }

    def "limits are coded in 0.0625 °C steps and clamped"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)

        expect:
        s.getTos() == 80.0d
        s.getThys() == 75.0d

        when:
        s.setTos(80.0d)
        s.setThys(75.0d)

        then:
        m.word(0x03) == 0x5000
        m.word(0x02) == 0x4B00

        when:
        s.setTos(30.03d)
        def down = s.getTos()
        s.setTos(30.04d)
        def up = s.getTos()
        s.setThys(-25.0d)
        def negWord = m.word(0x02)
        def neg = s.getThys()
        s.setThys(-10.5d)
        def half = s.getThys()

        then:
        down == 30.0d
        up == 30.0625d
        negWord == 0xE700
        neg == -25.0d
        half == -10.5d

        when:
        s.setTos(500.0d)
        def high = m.word(0x03)
        s.setTos(-500.0d)

        then:
        high == 0x7D00
        m.word(0x03) == 0xC900
        s.getTos() == -55.0d

        when:
        m.regs[0x03] = [0x50, 0x0F] as byte[]

        then:
        s.getTos() == 80.0d
    }

    def "pollInterrupt models the TOS/THYS hysteresis"() {
        given:
        def m = new PointerMock()
        def s = new STDS75Full(m)
        s.setTos(30.0d)
        s.setThys(28.0d)
        def results = []

        when:
        [25, 30, 31, 29, 28, 29].each { int c ->
            m.temp(c << 8)
            m.log.clear()
            results << s.pollInterrupt()
            assert m.log[0] == [0x00] as byte[]
        }

        then:
        results == [false, false, true, true, false, false]
    }
}
