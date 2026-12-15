package it.uhde.periph.chips.comms

import it.uhde.periph.connection.Connection
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.OutputPin
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList

class SX1272Spec extends Specification {

    /** SX1272 register model: the write bit is bit 7 of the address byte. */
    static class Radio implements Connection {
        int[] regs = new int[128]
        byte[] fifo = new byte[0]
        List<int[]> log = []
        byte[] rxPacket = null
        boolean rxCrcError, txNeverDone, cadDetect
        InputPin pin

        Radio() {
            regs[0x42] = 0x22
            regs[0x31] = 0xC3
        }

        int last(int reg) {
            for (int i = log.size() - 1; i >= 0; i--) {
                if (log[i][0] == reg) return log[i][1]
            }
            return -1
        }

        boolean wrote(int reg, int v) { log.any { it[0] == reg && it[1] == v } }

        void deliver() {
            fifo = rxPacket.clone()
            regs[0x10] = 0
            regs[0x13] = rxPacket.length
            regs[0x12] = regs[0x12] | 0x40 | (rxCrcError ? 0x20 : 0)
        }

        void write(byte[] data) {
            int reg = data[0] & 0x7F
            if (reg == 0x00) {
                fifo = Arrays.copyOfRange(data, 1, data.length)
                return
            }
            int v = data[1] & 0xFF
            log << ([reg, v] as int[])
            if (reg == 0x12) {
                regs[0x12] = regs[0x12] & ~v
                return
            }
            regs[reg] = v
            if (reg == 0x01) {
                int mode = v & 0x07
                if (mode == 0x03) {
                    if (!txNeverDone) regs[0x12] = regs[0x12] | 0x08
                } else if (mode == 0x05 || mode == 0x06) {
                    if (rxPacket != null) deliver()
                    else if (mode == 0x06) regs[0x12] = regs[0x12] | 0x80
                } else if (mode == 0x07) {
                    regs[0x12] = regs[0x12] | 0x04 | (cadDetect ? 0x01 : 0)
                }
            }
        }

        byte[] read(int n) { new byte[n] }

        byte[] writeRead(byte[] data, int n) {
            int reg = data[0] & 0x7F
            byte[] out = new byte[n]
            for (int i = 0; i < n; i++) {
                out[i] = (byte) (reg == 0 ? (i < fifo.length ? fifo[i] : 0) : regs[reg + i])
            }
            return out
        }

        void enable() {}
        void disable() {}
        boolean isEnabled() { true }
        InputPin intPin() { pin }
        OutputPin enPin() { null }
        void close() {}
    }

    static class FakeInputPin implements InputPin {
        List<EdgeHandler> handlers = new CopyOnWriteArrayList<>()
        volatile boolean level
        void onEdge(EdgeHandler handler, EdgeTrigger trigger) { handlers.add(handler) }
        void offEdge(EdgeHandler handler) { handlers.remove(handler) }
        boolean isHigh() { level }
        void close() {}
        void fire() { handlers.each { it.onEdge() } }
    }

    static class FakeOutputPin implements OutputPin {
        List<Boolean> calls = []
        void set(boolean high) { calls << high }
        void close() {}
    }

    static SX1272Full full(Radio r) { new SX1272Full(r, 868_000_000L, true) }

    def "init writes the SX1272 register map"() {
        when:
        def r = new Radio()
        new SX1272Minimal(r, 868_000_000L, true)

        then:
        r.last(0x06) == 0xD9
        r.last(0x07) == 0x00
        r.last(0x1D) == 0x0A
        r.last(0x1E) == 0x74
        r.last(0x26) == -1
        r.last(0x09) == 0x8F
        r.last(0x5A) == 0x84
        r.last(0x31) == 0x43
        r.last(0x33) == 0x27
        r.last(0x3B) == 0x1D
        r.last(0x01) == 0x81

        when:
        def r2 = new Radio()
        new SX1272Minimal(r2, 915_000_000L, false)

        then:
        r2.last(0x06) == 0xE4
        r2.last(0x07) == 0xC0
        r2.last(0x09) == 0x0F

        when:
        def bad = new Radio()
        bad.regs[0x42] = 0x12
        new SX1272Minimal(bad, 868_000_000L, true)

        then:
        thrown(IOException)

        when:
        new SX1272Minimal(new Radio(), 433_000_000L, true)

        then:
        thrown(IllegalArgumentException)
    }

    def "send and receive"() {
        given:
        def r = new Radio()
        def m = new SX1272Minimal(r, 868_000_000L, true)
        r.log.clear()

        when:
        m.send('hello'.bytes)

        then:
        r.fifo == 'hello'.bytes
        r.last(0x22) == 5
        r.last(0x40) == 0x40
        r.wrote(0x01, 0x83)
        r.last(0x01) == 0x81

        when:
        m.send(new byte[0])

        then:
        thrown(IllegalArgumentException)

        when:
        r.txNeverDone = true
        m.send([1] as byte[])

        then:
        thrown(IOException)
        r.last(0x01) == 0x81

        when:
        r.rxPacket = [1, 2, 3] as byte[]

        then:
        m.receive(500) == ([1, 2, 3] as byte[])

        when:
        r.rxCrcError = true

        then:
        m.receive(500) == null

        when:
        r.rxPacket = null

        then:
        m.receive(100) == null
        r.last(0x1F) == 98

        when:
        m.receive(1)

        then:
        r.last(0x1F) == 4

        when:
        m.receive(5000)

        then:
        r.last(0x1E) == 0x77
        r.last(0x1F) == 0xFF
    }

    def "configure"() {
        given:
        def r = new Radio()
        def f = full(r)

        when:
        f.configure(12, 125, 8, false, 0)

        then:
        r.last(0x1D) == ((4 << 3) | 0x01)
        (r.last(0x1E) >> 4) == 12

        when:
        f.configure(7, 500, 6, true, 0)

        then:
        r.last(0x1D) == ((2 << 6) | (2 << 3) | 0x02)

        when:
        f.configure(12, 250, 5, true, 0)

        then:
        (r.last(0x1D) & 1) == 1

        when:
        f.configure(12, 500, 5, true, 0)

        then:
        (r.last(0x1D) & 1) == 0

        when:
        f.configure(6, 125, 5, true, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        f.configure(13, 125, 5, true, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        f.configure(6, 125, 5, true, 10)

        then:
        (r.last(0x1D) & 0x04) == 0x04
        (r.last(0x31) & 7) == 5
        r.last(0x37) == 0x0C
        r.last(0x22) == 10

        when:
        f.send('abc'.bytes)

        then:
        thrown(IllegalArgumentException)

        when:
        f.configure(7, 125, 5, true, 0)

        then:
        (r.last(0x31) & 7) == 3
        r.last(0x37) == 0x0A

        when:
        def f3 = new SX1273Full(new Radio(), 868_000_000L, true)
        f3.configure(10, 125, 5, true, 0)

        then:
        thrown(IllegalArgumentException)
    }

    def "power, frequency, IQ and time on air"() {
        given:
        def r = new Radio()
        def f = full(r)

        expect:
        Math.abs(f.timeOnAir(10) - 0.041216d) < 1e-9

        when:
        f.configure(12, 125, 5, true, 0)

        then:
        Math.abs(f.timeOnAir(10) - 0.991232d) < 1e-9

        when:
        f.setPreambleLength(0x1234)

        then:
        r.last(0x20) == 0x12
        r.last(0x21) == 0x34

        when:
        f.setFrequency(915_000_000L)

        then:
        r.last(0x06) == 0xE4

        when:
        f.setFrequency(100_000_000L)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setTxPower(20, null)

        then:
        r.last(0x5A) == 0x87
        r.last(0x0B) == 0x3B
        r.last(0x09) == 0x8F

        when:
        f.setTxPower(0, null)

        then:
        r.last(0x09) == 0x80

        when:
        f.setTxPower(10, false)

        then:
        r.last(0x09) == 0x0B

        when:
        f.setInvertIq(true, false)

        then:
        r.last(0x33) == 0x67
        r.last(0x3B) == 0x19

        when:
        f.setInvertIq(false, false)

        then:
        r.last(0x33) == 0x27
        r.last(0x3B) == 0x1D
        f.version() == 0x22
    }

    def "link quality, CAD and continuous receive"() {
        given:
        def r = new Radio()
        def f = full(r)
        r.regs[0x1B] = 60
        r.regs[0x1A] = 100
        r.regs[0x19] = 20

        expect:
        f.rssi() == -79.0f
        f.lastPacketSnr() == 5.0f
        f.lastPacketRssi() == -39.0f

        when:
        r.regs[0x19] = 0xF0

        then:
        f.lastPacketSnr() == -4.0f
        f.lastPacketRssi() == -43.0f
        !f.channelActive()
        r.wrote(0x40, 0x80)

        when:
        r.cadDetect = true

        then:
        f.channelActive()

        when:
        f.receiveContinuous()

        then:
        r.last(0x01) == 0x85
        f.readPacket() == null

        when:
        r.rxPacket = 'abc'.bytes
        r.deliver()

        then:
        f.readPacket() == 'abc'.bytes

        when:
        r.deliver()
        int flags = f.pollInterrupt()

        then:
        (flags & SX1272Minimal.SOURCE_RX_DONE) != 0
        r.regs[0x12] == 0
        f.readPacket() == 'abc'.bytes
        f.readPacket() == null
    }

    def "interrupt and reset"() {
        given:
        def pin = new FakeInputPin()
        def r = new Radio()
        r.pin = pin
        def f = full(r)

        when:
        r.rxPacket = 'xyz'.bytes
        pin.level = true

        then:
        f.receive(500, true) == 'xyz'.bytes

        when:
        r.rxPacket = null
        pin.level = false

        then:
        f.receive(50, true) == null

        when:
        full(new Radio()).receive(10, true)

        then:
        thrown(IllegalStateException)

        when:
        List<Integer> seen = []
        f.onInterrupt({ int s -> seen << s } as java.util.function.IntConsumer)
        r.regs[0x12] = 0x08
        pin.fire()

        then:
        pin.handlers.size() == 1
        seen == [0x08]

        when:
        f.offInterrupt()

        then:
        pin.handlers.isEmpty()

        when:
        def out = new FakeOutputPin()
        def f2 = new SX1272Full(new Radio(), 868_000_000L, true, out)

        then:
        out.calls == [true, false]

        when:
        f2.reset()

        then:
        out.calls == [true, false, true, false]

        when:
        full(new Radio()).reset()

        then:
        thrown(IllegalStateException)
    }
}
