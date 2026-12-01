package it.uhde.periph.chips.light

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Veml6075Spec extends Specification {

    /** One 16-bit word per command code (low byte first on the bus). */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = [(0x0C): 0x0026]

        int word(int cmd) { words.getOrDefault(cmd, 0) }

        WordMock data() {
            words[0x07] = 1000
            words[0x09] = 800
            words[0x0A] = 100
            words[0x0B] = 50
            this
        }

        @Override
        byte[] read(int reg, int length) throws IOException {
            super.read(reg, length)
            int w = word(reg)
            return [(byte) w, (byte) (w >> 8)] as byte[]
        }

        @Override
        void write(int reg, byte[] data) throws IOException {
            super.write(reg, data)
            words[reg] = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8)
        }
    }

    static final double EXPECTED =
            ((1000 - 2.22 * 100 - 1.33 * 50) * 0.001461 + (800 - 2.95 * 100 - 1.74 * 50) * 0.002591) / 2

    def setupSpec() {
        Veml6075Minimal.waitPercent = 0   // skip the waits
    }

    def "init checks the masked ID and writes UV_CONF low byte first"() {
        given:
        def m = new WordMock()
        def masked = new WordMock()
        masked.words[0x0C] = 0x1026

        when:
        new Veml6075Minimal(m)
        new Veml6075Minimal(masked)

        then:
        m.writes()[0] == [0x0C] as byte[]
        m.writes()[1] == [0x00, 0x10, 0x00] as byte[]
        masked.word(0x00) == 0x0010
    }

    def "init rejects a wrong ID"() {
        given:
        def bad = new WordMock()
        bad.words[0x0C] = 0x0086

        when:
        new Veml6075Minimal(bad)

        then:
        thrown(IOException)
    }

    def "read returns the counts and the compensated UV index"() {
        given:
        def m = new WordMock().data()
        def d = new Veml6075Full(m)

        when:
        def r = d.read()

        then:
        r.uva() == 1000
        r.uvb() == 800
        Math.abs(r.uvIndex() - EXPECTED) < 1e-9
        Math.abs(d.readUvIndex() - EXPECTED) < 1e-9
        d.readUva() == 1000
        d.readUvb() == 800
        d.readComp() == [100, 50] as int[]
        d.readAll() == new Veml6075Minimal.Channels(1000, 800, 100, 50)
    }

    def "UV index scales with the integration time"() {
        given:
        def d = new Veml6075Full(new WordMock().data())

        when:
        d.setIntegrationTime(200)

        then:
        Math.abs(d.readUvIndex() - EXPECTED / 2) < 1e-9
    }

    def "custom coefficients replace the defaults"() {
        given:
        def d = new Veml6075Full(new WordMock().data())

        when:
        d.setCompensationCoefficients(1, 2, 3, 4, 0.01, 0.02)

        then:
        Math.abs(d.readUvIndex() - ((1000 - 100 - 100) * 0.01 + (800 - 300 - 200) * 0.02) / 2) < 1e-9
    }

    def "irradiance follows the responsivity and the integration time"() {
        given:
        def m = new WordMock()
        m.words[0x07] = 930
        m.words[0x09] = 2100
        def d = new Veml6075Full(m)

        expect:
        Math.abs(d.readUvaIrradiance() - 930 / (0.93 * 2) * 0.01) < 1e-9
        Math.abs(d.readUvbIrradiance() - 2100 / (2.1 * 2) * 0.01) < 1e-9

        when:
        d.setIntegrationTime(50)

        then:
        Math.abs(d.readUvaIrradiance() - 10.0) < 1e-9
    }

    def "UV_IT keeps the neighbouring bits"() {
        given:
        def m = new WordMock()
        def d = new Veml6075Full(m)
        m.words[0x00] = 0x0B

        when:
        d.setIntegrationTime(800)

        then:
        m.word(0x00) == 0x4B
        d.getIntegrationTime() == 800
    }

    def "invalid and reserved integration times are rejected"() {
        given:
        def m = new WordMock()
        def d = new Veml6075Full(m)

        when:
        d.setIntegrationTime(150)

        then:
        thrown(IllegalArgumentException)

        when:
        m.words[0x00] = 0x50
        d.getIntegrationTime()

        then:
        thrown(IOException)
    }

    def "UV_CONF bit #name writes #expected"() {
        given:
        def m = new WordMock()
        def d = new Veml6075Full(m)
        m.words[0x00] = start

        when:
        action(d)

        then:
        m.word(0x00) == expected

        where:
        name               | start  | action                                   || expected
        'hd on'            | 0x33   | { Veml6075Full x -> x.setHighDynamic(true) }  || 0x3B
        'hd off'           | 0x3B   | { Veml6075Full x -> x.setHighDynamic(false) } || 0x33
        'power on'         | 0x33   | { Veml6075Full x -> x.powerOn() }             || 0x32
        'shutdown'         | 0x32   | { Veml6075Full x -> x.shutdown() }            || 0x33
        'af off'           | 0x33   | { Veml6075Full x -> x.setActiveForce(false) } || 0x31
        'af on'            | 0x31   | { Veml6075Full x -> x.setActiveForce(true) }  || 0x33
        'reserved cleared' | 0xFF84 | { Veml6075Full x -> x.setHighDynamic(true) }  || 0x08
    }

    def "trigger measures once and reads the channels"() {
        given:
        def m = new WordMock().data()
        def d = new Veml6075Full(m)
        d.setActiveForce(true)

        when:
        def ch = d.trigger()

        then:
        ch == new Veml6075Minimal.Channels(1000, 800, 100, 50)
        m.word(0x00) == 0x16
    }

    def "device ID returns the full word"() {
        given:
        def m = new WordMock()
        def d = new Veml6075Full(m)
        m.words[0x0C] = 0x1026

        expect:
        d.deviceId() == 0x1026
    }
}
