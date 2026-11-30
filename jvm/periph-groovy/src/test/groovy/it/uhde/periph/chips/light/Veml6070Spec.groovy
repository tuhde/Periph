package it.uhde.periph.chips.light

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList

class Veml6070Spec extends Specification {

    MockConnection lsb
    MockConnection msb
    MockConnection ara
    Veml6070Full s

    static class FakePin implements InputPin {
        EdgeHandler handler
        void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h }
        void offEdge(EdgeHandler h) { if (handler.is(h)) handler = null }
        boolean isHigh() { true }
        void close() {}
    }

    static List<Integer> cmds(MockConnection c) {
        c.writes().collect { byte[] w -> w[0] & 0xFF }
    }

    static void queueUva(MockConnection lsb, MockConnection msb, int v) {
        msb.queueRead([(byte) (v >> 8)] as byte[])
        lsb.queueRead([(byte) v] as byte[])
    }

    def setup() {
        lsb = new MockConnection()
        msb = new MockConnection()
        ara = new MockConnection()
        s = new Veml6070Full(lsb, msb, ara)
    }

    def "minimal init writes 0x06 and readUva reads MSB then LSB"() {
        given:
        def l = new MockConnection()
        def m = new MockConnection()
        def d = new Veml6070Minimal(l, m)

        expect:
        l.writes().isEmpty()

        when:
        d.init()
        queueUva(l, m, 0x1234)

        then:
        cmds(l) == [0x06]
        d.readUva() == 0x1234
        m.writes().isEmpty()
    }

    def "full init ignores an ARA NACK"() {
        when:
        ara.failNextReads(1)
        s.init()

        then:
        cmds(lsb) == [0x06]
        s.command() == 0x06
    }

    def "integration time #factor writes #cmd"() {
        when:
        s.setIntegrationTime(factor)

        then:
        cmds(lsb).last() == cmd
        s.getIntegrationTime() == factor

        where:
        factor | cmd
        0.5d   | 0x02
        1.0d   | 0x06
        2.0d   | 0x0A
        4.0d   | 0x0E
    }

    def "invalid integration time is rejected"() {
        when:
        s.setIntegrationTime(3.0d)

        then:
        thrown(IllegalArgumentException)
        lsb.writes().isEmpty()
    }

    def "refresh time and irradiance"() {
        expect:
        Math.abs(s.refreshTime(300.0d) - 0.125d) < 1e-9
        Math.abs(s.refreshTime(240.0d) - 0.100d) < 1e-9

        when:
        queueUva(lsb, msb, 100)
        double e240 = s.readIrradiance(240.0d)
        queueUva(lsb, msb, 100)
        double e300 = s.readIrradiance()

        then:
        Math.abs(e240 - 5.0d) < 1e-9
        Math.abs(e300 - 4.0d) < 1e-9

        when:
        s.refreshTime(0.0d)

        then:
        thrown(IllegalArgumentException)
    }

    def "shutdown, wake and ACK keep the other bits"() {
        when:
        s.setIntegrationTime(2.0d)
        s.shutdown()
        int sd = cmds(lsb).last()
        s.wake()
        int wk = cmds(lsb).last()
        s.setIntegrationTime(1.0d)
        s.setAck(true, 145)
        int ack145 = s.command()
        s.disableInterrupt()
        int off = s.command()
        s.enableInterrupt()
        int on = s.command()

        then:
        sd == 0x0B
        wk == 0x0A
        ack145 == 0x36
        off == 0x16
        on == 0x26
        cmds(lsb).every { (it & 0xC2) == 0x02 }

        when:
        s.setAck(true, 100)

        then:
        thrown(IllegalArgumentException)
        s.command() == 0x26
    }

    def "pollInterrupt reads the ARA"() {
        when:
        ara.queueRead([0x71] as byte[])
        int ack = s.pollInterrupt()
        ara.failNextReads(1)
        int nack = s.pollInterrupt()

        then:
        ack == 1
        nack == 0
        ara.writes().isEmpty()
    }

    def "no ARA connection is unsupported"() {
        given:
        def noAra = new Veml6070Full(new MockConnection(), new MockConnection())

        when:
        noAra.pollInterrupt()

        then:
        thrown(UnsupportedOperationException)
    }

    def "interrupt through a pin and through polling"() {
        given:
        def got = new CopyOnWriteArrayList<Integer>()
        def pin = new FakePin()

        when:
        s.onInterrupt({ int v -> got.add(v) } as java.util.function.IntConsumer, pin)
        pin.handler.onEdge()
        ara.failNextReads(1)
        pin.handler.onEdge()
        s.offInterrupt()

        then:
        got == [1]
        pin.handler == null

        when:
        got.clear()
        s.onInterrupt({ int v -> got.add(v) } as java.util.function.IntConsumer, null)
        Thread.sleep(50)
        s.offInterrupt()

        then:
        !got.isEmpty()
    }
}
