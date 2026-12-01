package it.uhde.periph.chips.light

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Veml7700Spec extends Specification {

    /** One 16-bit word per command code; with lux > 0 the ALS count follows that illuminance. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = [(0x00): 0x0001, (0x07): 0xC481]
        double lux = 0

        int word(int cmd) { words.getOrDefault(cmd, 0) }

        @Override
        byte[] read(int reg, int length) throws IOException {
            super.read(reg, length)
            if (reg == 0x04 && lux > 0) {
                int conf = word(0x00)
                double gain = ([1.0d, 2.0d, 0.125d, 0.25d] as double[])[(conf >> 11) & 3]
                int it = [(12): 25, (8): 50, (0): 100, (1): 200, (2): 400, (3): 800][(conf >> 6) & 15]
                words[0x04] = (int) Math.min(65535d, lux / Veml7700Minimal.resolutionFor(gain, it))
            }
            int w = word(reg)
            return [(byte) w, (byte) (w >> 8)] as byte[]
        }

        @Override
        void write(int reg, byte[] data) throws IOException {
            super.write(reg, data)
            words[reg] = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8)
        }
    }

    def setupSpec() {
        Veml7700Minimal.waitPercent = 0   // skip the waits
    }

    def "init checks the ID, powers on and turns power saving off"() {
        given:
        def m = new WordMock()
        m.words[0x03] = 0x0007
        def option = new WordMock()
        option.words[0x07] = 0xD481

        when:
        new Veml7700Minimal(m)
        new Veml7700Minimal(option)

        then:
        m.writes()[0] == [0x07] as byte[]
        m.writes()[1] == [0x00, 0x00, 0x00] as byte[]
        m.writes()[2] == [0x03, 0x00, 0x00] as byte[]
        option.word(0x00) == 0x0000
    }

    def "init rejects a wrong ID"() {
        given:
        def bad = new WordMock()
        bad.words[0x07] = 0x0026

        when:
        new Veml7700Minimal(bad)

        then:
        thrown(IOException)
    }

    def "lux, resolution and channels"() {
        given:
        def m = new WordMock()
        m.words[0x04] = 1000
        m.words[0x05] = 0x1357
        def d = new Veml7700Full(m)

        expect:
        Math.abs(d.readLux() - 67.2) < 1e-9
        Math.abs(Veml7700Minimal.resolutionFor(2, 800) - 0.0042) < 1e-12
        Math.abs(Veml7700Minimal.resolutionFor(0.125, 25) - 2.1504) < 1e-12
        d.readRaw() == 1000
        d.readWhite() == 0x1357
        d.readId() == 0xC481
    }

    def "gain #gain sets ALS_GAIN code #code and keeps the other fields"() {
        given:
        def m = new WordMock()
        def d = new Veml7700Full(m)
        d.setPersistence(8)
        d.enableThresholdFlags(true)

        when:
        d.setGain(gain)

        then:
        m.word(0x00) == ((code << 11) | 0x0032)
        d.getGain() == gain

        where:
        gain  | code
        2     | 1
        0.125 | 2
        0.25  | 3
        1     | 0
    }

    def "integration time #ms ms sets ALS_IT code #code"() {
        given:
        def m = new WordMock()
        def d = new Veml7700Full(m)

        when:
        d.setIntegrationTime(ms)

        then:
        m.word(0x00) == code << 6
        d.getIntegrationTime() == ms
        Math.abs(d.resolution() - Veml7700Minimal.resolutionFor(1, ms)) < 1e-12

        where:
        ms  | code
        25  | 12
        50  | 8
        100 | 0
        200 | 1
        400 | 2
        800 | 3
    }

    def "invalid arguments are rejected"() {
        given:
        def d = new Veml7700Full(new WordMock())

        when:
        call(d)

        then:
        thrown(IllegalArgumentException)

        where:
        call << [
            { Veml7700Full x -> x.setGain(4) },
            { Veml7700Full x -> x.setIntegrationTime(150) },
            { Veml7700Full x -> x.setPersistence(3) },
            { Veml7700Full x -> x.setPowerSaving(5) },
            { Veml7700Full x -> x.setThresholds(0, 0x10000) },
        ]
    }

    def "persistence, flags, shutdown, power saving and thresholds"() {
        given:
        def m = new WordMock()
        def d = new Veml7700Full(m)
        d.setGain(0.25)

        when:
        d.setPersistence(4)
        d.enableThresholdFlags(true)
        d.shutdown()
        def shut = m.word(0x00)
        d.wake()
        d.setPowerSaving(4)
        def psm = m.word(0x03)
        d.setPowerSaving(3, false)
        d.setThresholds(0x0102, 0xFEDC)
        m.words[0x06] = 0xFFFF

        then:
        shut == 0x1823
        m.word(0x00) == 0x1822
        psm == 0x0007
        m.word(0x03) == 0x0004
        d.getThresholds() == new Veml7700Full.Thresholds(0x0102, 0xFEDC)
        d.readInterruptFlags() == 0xC000
    }

    def "auto range for #lux lx ends at gain #gain and #it ms"() {
        given:
        def m = new WordMock()
        m.lux = lux
        def d = new Veml7700Full(m)

        when:
        def result = d.autoRange()

        then:
        d.getGain() == gain
        d.getIntegrationTime() == it
        lux < 10 || lux >= 100000 || Math.abs(result - lux) <= lux * 1e-3

        where:
        lux    | gain  | it
        1000   | 1     | 100
        10     | 2     | 400
        30000  | 0.25  | 25
        0.001  | 2     | 800
        500000 | 0.125 | 25
    }
}
