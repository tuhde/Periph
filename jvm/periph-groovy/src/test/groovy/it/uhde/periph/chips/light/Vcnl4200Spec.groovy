package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Vcnl4200Spec extends Specification {

    /** One 16-bit word per command code (low byte first on the bus); INT_FLAG clears on read. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = [(0x0E): 0x1058]
        InputPin pin

        int word(int cmd) { words.getOrDefault(cmd, 0) }

        @Override
        byte[] read(int reg, int length) throws IOException {
            super.read(reg, length)
            int w = word(reg)
            if (reg == 0x0D) words[reg] = 0
            return [(byte) w, (byte) (w >> 8)] as byte[]
        }

        @Override
        void write(int reg, byte[] data) throws IOException {
            super.write(reg, data)
            words[reg] = (data[0] & 0xFF) | ((data[1] & 0xFF) << 8)
        }

        @Override
        InputPin intPin() { pin }
    }

    static class FakePin implements InputPin {
        EdgeHandler handler

        boolean isHigh() { true }
        void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h }
        void offEdge(EdgeHandler h) { handler = null }
        void close() {}
    }

    def setupSpec() {
        Vcnl4200Minimal.waitPercent = 0   // skip the waits
    }

    def "init checks the ID and writes the Minimal defaults low byte first"() {
        given:
        def m = new WordMock()

        when:
        new Vcnl4200Full(m)

        then:
        m.writes()[0] == [0x0E] as byte[]
        m.writes()[1] == [0x00, 0x00, 0x01] as byte[]
        m.writes()[2] == [0x03, 0x00, 0x08] as byte[]
        m.word(0x00) == 0x0100
        m.word(0x03) == 0x0800
        m.word(0x04) == 0x0000
    }

    def "init rejects a wrong ID"() {
        given:
        def bad = new WordMock()
        bad.words[0x0E] = 0x0186

        when:
        new Vcnl4200Minimal(bad)

        then:
        thrown(IOException)
    }

    def "init accepts any version code"() {
        given:
        def m = new WordMock()
        m.words[0x0E] = 0x1358

        when:
        new Vcnl4200Minimal(m)

        then:
        noExceptionThrown()
    }

    def "data conversion"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4200Full(m)
        m.words[0x08] = 0x1234
        m.words[0x09] = 1000
        m.words[0x0A] = 777

        expect:
        d.readProximity() == 0x1234
        Math.abs(d.readLux() - 24d) < 1e-9
        d.readAls() == 1000
        d.readWhite() == 777
        Vcnl4200Minimal.alsSensitivity(400) == 0.003d
        Vcnl4200Minimal.alsMaxRange(50) == 1573d
        Vcnl4200Minimal.alsMaxRange(400) == 197d
    }

    def "ALS_CONF fields keep their neighbours"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4200Full(m)
        m.words[0x00] = 0x012E

        when:
        d.setAlsIntegrationTime(200)
        then:
        m.word(0x00) == 0x01AE
        d.getAlsIntegrationTime() == 200

        when:
        m.words[0x09] = 4000
        then:
        Math.abs(d.readLux() - 24d) < 1e-9

        when:
        d.setAlsPersistence(2)
        then:
        m.word(0x00) == 0x01A6

        when:
        d.alsDisable()
        then:
        m.word(0x00) == 0x01A7

        when:
        d.alsEnable()
        then:
        m.word(0x00) == 0x01A6

        when:
        d.setAlsInterruptChannel(false)
        then:
        m.word(0x00) == 0x0186

        when:
        d.setAlsInterruptChannel(true)
        then:
        m.word(0x00) == 0x01A6

        when:
        d.setAlsThresholds(100, 50000)
        then:
        d.getAlsThresholds() == [100, 50000] as int[]
    }

    def "invalid ALS arguments are rejected"() {
        given:
        def d = new Vcnl4200Full(new WordMock())

        when:
        d.setAlsIntegrationTime(80)
        then:
        thrown(IllegalArgumentException)

        when:
        Vcnl4200Minimal.alsMaxRange(80)
        then:
        thrown(IllegalArgumentException)

        when:
        d.setAlsPersistence(3)
        then:
        thrown(IllegalArgumentException)
    }

    def "PS_CONF1/2 field #name"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4200Full(m)
        m.words[0x03] = 0x0B3A

        when:
        action(d)

        then:
        m.word(0x03) == expected

        where:
        name               | action                                   | expected
        'duty 160'         | { Vcnl4200Full x -> x.setPsDuty(160) }   | 0x0B3A
        'duty 1280'        | { Vcnl4200Full x -> x.setPsDuty(1280) }  | 0x0BFA
        'integration 1.5T' | { Vcnl4200Full x -> x.setPsIntegrationTime(1.5d) } | 0x0B32
        'integration 9T'   | { Vcnl4200Full x -> x.setPsIntegrationTime(9d) }   | 0x0B3A
        'persistence 2'    | { Vcnl4200Full x -> x.setPsPersistence(2) }        | 0x0B1A
        'resolution 12'    | { Vcnl4200Full x -> x.setPsResolution(12) }        | 0x033A
        'disable'          | { Vcnl4200Full x -> x.psDisable() }      | 0x0B3B
    }

    def "invalid PS arguments are rejected"() {
        given:
        def d = new Vcnl4200Full(new WordMock())

        when:
        d.setPsDuty(40)
        then:
        thrown(IllegalArgumentException)

        when:
        d.setPsIntegrationTime(2.5d)
        then:
        thrown(IllegalArgumentException)
    }

    def "PS_CONF3/PS_MS field #name"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4200Full(m)
        m.words[0x04] = 0x1F1B

        when:
        action(d)

        then:
        m.word(0x04) == expected

        where:
        name               | action                                                       | expected
        'multi-pulse 8'    | { Vcnl4200Full x -> x.setPsMultiPulse(8) }                   | 0x1F7B
        'LED 75 mA'        | { Vcnl4200Full x -> x.setLedCurrent(75) }                    | 0x191B
        'sunlight off'     | { Vcnl4200Full x -> x.setPsSunlight(false) }                 | 0x0718
        'sunlight all'     | { Vcnl4200Full x -> x.setPsSunlight(true, true, true, true) } | 0x1F1B
        'sunlight + 0xFF'  | { Vcnl4200Full x -> x.setPsSunlight(true, false, false, true) } | 0x0F19
        'smart pers off'   | { Vcnl4200Full x -> x.setPsSmartPersistence(false) }         | 0x1F0B
        'AF off'           | { Vcnl4200Full x -> x.setPsActiveForce(false) }              | 0x1F13
        'logic output'     | { Vcnl4200Full x -> x.setPsLogicOutput(true) }               | 0x3F1B
    }

    def "active force trigger, PS thresholds and cancellation"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4200Full(m)
        m.words[0x08] = 4321

        when:
        d.setPsActiveForce(true)
        int v = d.triggerPs()
        then:
        v == 4321
        m.word(0x04) == 0x000C

        when:
        d.setPsThresholds(300, 60000)
        then:
        d.getPsThresholds() == [300, 60000] as int[]

        when:
        d.setPsResolution(12)
        d.setPsThresholds(0, 4096)
        then:
        thrown(IllegalArgumentException)

        when:
        d.setPsCancellation(0xABCD)
        then:
        m.writes().last() == [0x05, 0xCD, 0xAB] as byte[]
    }

    def "status and interrupt enables"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4200Full(m)
        m.words[0x0D] = 0xF300
        m.words[0x00] = 0x0140
        m.words[0x03] = 0x0800

        expect:
        d.deviceId() == 0x1058
        d.status() == 0xF3
        d.status() == 0
        Vcnl4200Minimal.FLAG_PS_SATURATED == 0x80
        Vcnl4200Minimal.FLAG_SUNLIGHT_PROTECT == 0x40

        when:
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_HIGH | Vcnl4200Minimal.SOURCE_PS_CLOSE | Vcnl4200Minimal.SOURCE_PS_AWAY)
        then:
        m.word(0x00) == 0x0142
        m.word(0x03) == 0x0B00

        when:
        d.disableInterrupt(Vcnl4200Minimal.SOURCE_PS_CLOSE)
        then:
        m.word(0x03) == 0x0A00

        when:
        d.enableInterrupt(0x04)
        then:
        thrown(IllegalArgumentException)

        when:
        d.setPsLogicOutput(true)
        d.enableInterrupt(Vcnl4200Minimal.SOURCE_ALS_LOW)
        then:
        thrown(IllegalStateException)
    }

    def "interrupt delivery through the pin"() {
        given:
        def m = new WordMock()
        def pin = new FakePin()
        m.pin = pin
        def d = new Vcnl4200Full(m)
        List<Integer> got = []

        when:
        d.onInterrupt({ int f -> got << f } as java.util.function.IntConsumer)
        m.words[0x0D] = 0x1100
        pin.handler.onEdge()
        pin.handler.onEdge()
        then:
        got == [0x11]

        when:
        d.offInterrupt()
        then:
        pin.handler == null
    }
}
