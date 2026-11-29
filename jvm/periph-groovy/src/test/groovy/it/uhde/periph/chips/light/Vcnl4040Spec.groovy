package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Vcnl4040Spec extends Specification {

    /** One 16-bit word per command code (low byte first on the bus); INT_FLAG clears on read. */
    static class WordMock extends MockConnection {
        final Map<Integer, Integer> words = [(0x0C): 0x0186]
        InputPin pin

        int word(int cmd) { words.getOrDefault(cmd, 0) }

        @Override
        byte[] read(int reg, int length) throws IOException {
            super.read(reg, length)
            int w = word(reg)
            if (reg == 0x0B) words[reg] = 0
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
        Vcnl4040Minimal.waitPercent = 0   // skip the waits
    }

    def "init checks the ID and writes the Minimal defaults low byte first"() {
        given:
        def m = new WordMock()

        when:
        new Vcnl4040Full(m)

        then:
        m.writes()[0] == [0x0C] as byte[]
        m.writes()[2] == [0x03, 0x80, 0x08] as byte[]
        m.word(0x00) == 0x0000
        m.word(0x03) == 0x0880
        m.word(0x04) == 0x8000
    }

    def "init rejects a wrong ID"() {
        given:
        def bad = new WordMock()
        bad.words[0x0C] = 0

        when:
        new Vcnl4040Minimal(bad)

        then:
        thrown(IOException)
    }

    def "data conversion"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4040Full(m)
        m.words[0x08] = 0x1234
        m.words[0x09] = 1000
        m.words[0x0A] = 777

        expect:
        d.readProximity() == 0x1234
        Math.abs(d.readLux() - 100d) < 1e-9
        d.readAls() == 1000
        d.readWhite() == 777
        Vcnl4040Minimal.alsSensitivity(640) == 0.0125d
        Math.abs(Vcnl4040Minimal.alsMaxRange(80) - 6553.5d) < 1e-9
    }

    def "ALS_CONF fields keep their neighbours"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4040Full(m)
        m.words[0x00] = 0x000E

        when:
        d.setAlsIntegrationTime(320)
        then:
        m.word(0x00) == 0x008E
        d.getAlsIntegrationTime() == 320

        when:
        m.words[0x09] = 4000
        then:
        Math.abs(d.readLux() - 100d) < 1e-9

        when:
        d.setAlsPersistence(2)
        then:
        m.word(0x00) == 0x0086

        when:
        d.alsDisable()
        then:
        m.word(0x00) == 0x0087

        when:
        d.alsEnable()
        then:
        m.word(0x00) == 0x0086

        when:
        d.setAlsThresholds(100, 50000)
        then:
        d.getAlsThresholds() == [100, 50000] as int[]
    }

    def "invalid ALS arguments are rejected"() {
        given:
        def d = new Vcnl4040Full(new WordMock())

        when:
        d.setAlsIntegrationTime(100)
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
        def d = new Vcnl4040Full(m)
        m.words[0x03] = 0x0B3E

        when:
        action(d)

        then:
        m.word(0x03) == expected

        where:
        name               | action                                  | expected
        'duty 40'          | { Vcnl4040Full x -> x.setPsDuty(40) }   | 0x0B3E
        'duty 320'         | { Vcnl4040Full x -> x.setPsDuty(320) }  | 0x0BFE
        'integration 1.5T' | { Vcnl4040Full x -> x.setPsIntegrationTime(1.5d) } | 0x0B32
        'integration 8T'   | { Vcnl4040Full x -> x.setPsIntegrationTime(8d) }   | 0x0B3E
        'persistence 2'    | { Vcnl4040Full x -> x.setPsPersistence(2) }        | 0x0B1E
        'resolution 12'    | { Vcnl4040Full x -> x.setPsResolution(12) }        | 0x033E
        'disable'          | { Vcnl4040Full x -> x.psDisable() }     | 0x0B3F
    }

    def "PS_CONF3/PS_MS field #name"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4040Full(m)
        m.words[0x04] = 0x8719

        when:
        action(d)

        then:
        m.word(0x04) == expected

        where:
        name             | action                                               | expected
        'multi-pulse 8'  | { Vcnl4040Full x -> x.setPsMultiPulse(8) }           | 0x8779
        'LED 75 mA'      | { Vcnl4040Full x -> x.setLedCurrent(75) }            | 0x8119
        'white on'       | { Vcnl4040Full x -> x.setWhiteChannel(true) }        | 0x0719
        'sunlight off'   | { Vcnl4040Full x -> x.setPsSunlightCancel(false) }   | 0x8718
        'smart pers off' | { Vcnl4040Full x -> x.setPsSmartPersistence(false) } | 0x8709
        'AF off'         | { Vcnl4040Full x -> x.setPsActiveForce(false) }      | 0x8711
        'logic output'   | { Vcnl4040Full x -> x.setPsLogicOutput(true) }       | 0xC719
    }

    def "active force trigger, PS thresholds and cancellation"() {
        given:
        def m = new WordMock()
        def d = new Vcnl4040Full(m)
        m.words[0x08] = 4321

        when:
        d.setPsActiveForce(true)
        int v = d.triggerPs()
        then:
        v == 4321
        m.word(0x04) == 0x800C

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
        def d = new Vcnl4040Full(m)
        m.words[0x0B] = 0x7300
        m.words[0x00] = 0x0040
        m.words[0x03] = 0x0880

        expect:
        d.deviceId() == 0x0186
        d.status() == 0x73
        d.status() == 0

        when:
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_HIGH | Vcnl4040Minimal.SOURCE_PS_CLOSE | Vcnl4040Minimal.SOURCE_PS_AWAY)
        then:
        m.word(0x00) == 0x0042
        m.word(0x03) == 0x0B80

        when:
        d.disableInterrupt(Vcnl4040Minimal.SOURCE_PS_CLOSE)
        then:
        m.word(0x03) == 0x0A80

        when:
        d.enableInterrupt(0x04)
        then:
        thrown(IllegalArgumentException)

        when:
        d.setPsLogicOutput(true)
        d.enableInterrupt(Vcnl4040Minimal.SOURCE_ALS_LOW)
        then:
        thrown(IllegalStateException)
    }

    def "interrupt delivery through the pin"() {
        given:
        def m = new WordMock()
        def pin = new FakePin()
        m.pin = pin
        def d = new Vcnl4040Full(m)
        List<Integer> got = []

        when:
        d.onInterrupt({ int f -> got << f } as java.util.function.IntConsumer)
        m.words[0x0B] = 0x1100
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
