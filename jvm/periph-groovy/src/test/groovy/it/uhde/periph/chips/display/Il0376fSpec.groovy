package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class Il0376fSpec extends Specification {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length]
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i]
        out
    }

    /** LUT i filled with i + 1. */
    private static byte[] wf() {
        byte[] w = new byte[120]
        for (int i = 0; i < 120; i++) w[i] = (byte) (i.intdiv(15) + 1)
        w
    }

    private static boolean cmdIs(MockDisplayConnection m, int index, int cmd, int... data) {
        m.commands()[index] == cmd && Arrays.equals(m.commandData(index), b(data))
    }

    def "init sequence at the default size"() {
        given:
        def m = new MockDisplayConnection()

        when:
        new Il0376fMinimal(m, wf())

        then:
        m.events()[0] == 'reset'
        m.events()[1] == 'waitBusy:false:30000'
        m.commands().size() == 13
        cmdIs(m, 0, 0x00, 0xDF)
        cmdIs(m, 1, 0x01, 0x0F, 0x00, 0x08, 0x08)
        cmdIs(m, 2, 0x61, 0xC8, 0x01, 0x2C)
        cmdIs(m, 3, 0x50, 0x17)
        cmdIs(m, 4, 0x41, 0x80)
        (0..7).every { m.commands()[5 + it] == 0x20 + it && m.commandData(5 + it).every { x -> x == it + 1 } && m.commandData(5 + it).length == 15 }
    }

    def "init sends TRES for a smaller panel"() {
        given:
        def m = new MockDisplayConnection()

        when:
        new Il0376fMinimal(m, wf(), 200, 200, 0L)

        then:
        cmdIs(m, 2, 0x61, 0xC8, 0x00, 0xC8)
        m.events()[1] == 'waitBusy:false:0'
    }

    def "invalid arguments and a BUSY_N timeout fail"() {
        when:
        new Il0376fMinimal(new MockDisplayConnection(), wf(), width, height, 0L)

        then:
        thrown(IllegalArgumentException)

        where:
        width | height
        201   | 300
        202   | 300
        200   | 301
    }

    def "a waveform that is not 120 bytes is rejected"() {
        when:
        new Il0376fMinimal(new MockDisplayConnection(), new byte[119])

        then:
        thrown(IllegalArgumentException)
    }

    def "BUSY_N timeout during init throws"() {
        given:
        def bad = new MockDisplayConnection()
        bad.setReady(false)

        when:
        new Il0376fMinimal(bad, wf())

        then:
        thrown(IOException)
    }

    def "framebuffer mapping"() {
        given:
        def d = new Il0376fFull(new MockDisplayConnection(), wf(), 16, 2, 0L)

        expect:
        d.getPixel(0, 0) == Il0376fMinimal.WHITE

        when:
        d.setPixel(0, 0, Il0376fMinimal.BLACK)
        d.setPixel(1, 0, Il0376fMinimal.GRAY1)
        d.setPixel(2, 0, Il0376fMinimal.GRAY2)
        d.setPixel(9, 1, Il0376fMinimal.RED)
        d.setPixel(-1, 0)
        d.setPixel(16, 0)
        d.setPixel(0, 2)

        then:
        d.getPixel(0, 0) == Il0376fMinimal.BLACK
        d.getPixel(1, 0) == Il0376fMinimal.GRAY1
        d.getPixel(2, 0) == Il0376fMinimal.GRAY2
        d.getPixel(9, 1) == Il0376fMinimal.BLACK // RED is drawn as BLACK in KW mode

        when:
        d.setPixel(0, 0, Il0376fMinimal.WHITE)
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.setPixel(9, 1, Il0376fMinimal.RED)

        then:
        d.getPixel(0, 0) == Il0376fMinimal.WHITE
        d.getPixel(9, 1) == Il0376fMinimal.RED
    }

    def "show runs DTM1 DTM2 PON DRF POF with BUSY_N waits"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fMinimal(m, wf(), 16, 2, 1000L)
        d.setPixel(0, 0, Il0376fMinimal.BLACK)
        int n = m.events().size()

        when:
        d.show()
        def tail = m.events().subList(n, m.events().size())

        then:
        tail[0] == 'command:10:'
        tail[1] == 'data:3fffffffffffffff'
        tail[2] == 'command:13:'
        tail[3] == 'data:00000000' // no red plane: zeros
        tail[4] == 'command:04:'
        tail[5] == 'waitBusy:false:1000'
        tail[6] == 'command:12:'
        tail[8] == 'command:02:'
        tail.size() == 10

        when:
        m.setReady(false)
        d.show()

        then:
        thrown(IOException)
    }

    def "show with a red plane sends white under red then the red bits"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fFull(m, wf(), 16, 2, 0L)
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.setPixel(0, 0, Il0376fMinimal.RED)
        int n = m.events().size()

        when:
        d.show()

        then:
        m.events()[n + 1] == 'data:ffffffffffffffff'
        m.events()[n + 3] == 'data:80000000'
    }

    def "DDX 0 inverts the black/white stream"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fFull(m, wf(), 16, 2, 0L)
        d.setInterval(7, false, 0)
        d.setPixel(0, 0, Il0376fMinimal.BLACK)
        int n = m.events().size()

        when:
        d.show()

        then:
        m.events()[n + 1] == 'data:c000000000000000'
    }

    def "sleep sends no deep sleep and show wakes with the LUTs rewritten"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fMinimal(m, wf(), 16, 2, 0L)

        when:
        d.sleep()

        then:
        !m.commands().contains(0x02)

        when:
        d.show()

        then:
        m.events().count { it == 'reset' } == 2
        m.commands().count { it == 0x20 } == 2
    }

    def "settings are encoded as the datasheet specifies"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fFull(m, wf(), 16, 2, 0L)
        int base = m.commands().size()

        when:
        d.setMode(Il0376fMinimal.MODE_KWR)
        d.setMode(Il0376fMinimal.MODE_KW)
        d.setFlip(true, false)
        d.setFlip(false, true)
        d.setPower(3, 20.0d, 4.0d, -4.0d)
        d.setPower(0, 17.0d, 8.0d, -2.4d)
        d.setPower(2, 18.0d, 2.4d, -8.0d)
        d.setVcomDc(-1.0d)
        d.setVcomDc(-9.0d)
        d.setFrameRate(50)
        d.setFrameRate(137)
        d.setFrameRate(3)
        d.setSoftStart(0x17, 0x17, 0x17)
        d.setInterval(7, false, 1)
        d.setInterval(2, true, 1)
        d.setTemperatureSensor(false)
        d.sendCommand(0xAB, b(1))

        then:
        cmdIs(m, base, 0x00, 0xCF)
        cmdIs(m, base + 1, 0x00, 0xDF)
        cmdIs(m, base + 2, 0x00, 0xDB)
        cmdIs(m, base + 3, 0x00, 0xD7)
        cmdIs(m, base + 4, 0x01, 0x0F, 0x00, 0x08, 0x08)
        cmdIs(m, base + 5, 0x01, 0x03, 0x03, 0x1C, 0x00)
        cmdIs(m, base + 6, 0x01, 0x0B, 0x02, 0x00, 0x1C)
        cmdIs(m, base + 7, 0x82, 0x0A)
        cmdIs(m, base + 8, 0x82, 0x3F)
        cmdIs(m, base + 9, 0x30, 0x2A)
        cmdIs(m, base + 10, 0x30, 0x39)
        cmdIs(m, base + 11, 0x30, 0x0E)
        cmdIs(m, base + 12, 0x06, 0x17, 0x17, 0x17)
        cmdIs(m, base + 13, 0x50, 0x17)
        cmdIs(m, base + 14, 0x50, 0x32)
        cmdIs(m, base + 15, 0x41, 0x00)
        cmdIs(m, base + 16, 0xAB, 0x01)
        m.commands().size() == base + 17
    }

    def "setWaveform rewrites the LUTs and wake keeps the settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fFull(m, wf(), 16, 2, 0L)
        byte[] next = new byte[120]
        for (int i = 0; i < 120; i++) next[i] = (byte) (0x40 + i.intdiv(15))
        int base = m.commands().size()

        when:
        d.setWaveform(next)

        then:
        m.commands()[base] == 0x20
        m.commandData(base)[0] == 0x40
        m.commands()[base + 7] == 0x27
        m.commandData(base + 7)[14] == 0x47

        when:
        d.setWaveform(new byte[10])

        then:
        thrown(IllegalArgumentException)

        when:
        d.setInterval(2, true, 1)
        d.setTemperatureSensor(false)
        int n = m.commands().size()
        d.wake()

        then:
        cmdIs(m, n, 0x00, 0xDF)
        cmdIs(m, n + 3, 0x50, 0x32)
        cmdIs(m, n + 4, 0x41, 0x00)
        m.commandData(n + 5)[0] == 0x40
        m.events().count { it == 'reset' } == 2
    }

    def "drawing primitives"() {
        given:
        def d = new Il0376fFull(new MockDisplayConnection(), wf(), 16, 2, 0L)
        d.setMode(Il0376fMinimal.MODE_KWR)

        when:
        d.drawLine(0, 0, 1, 1)
        d.drawRect(4, 0, 4, 2, Il0376fMinimal.RED, true)

        then:
        d.getPixel(0, 0) == Il0376fMinimal.BLACK
        d.getPixel(1, 1) == Il0376fMinimal.BLACK
        d.getPixel(4, 0) == Il0376fMinimal.RED
        d.getPixel(7, 1) == Il0376fMinimal.RED

        when:
        d.clear()
        d.drawRect(0, 0, 4, 2)

        then:
        d.getPixel(3, 1) == Il0376fMinimal.BLACK
        d.getPixel(4, 0) == Il0376fMinimal.WHITE

        when:
        d.clear()
        d.blit(8, 0, b(0xA0), 4, 1)

        then:
        d.getPixel(8, 0) == Il0376fMinimal.BLACK
        d.getPixel(9, 0) == Il0376fMinimal.WHITE
        d.getPixel(10, 0) == Il0376fMinimal.BLACK
        d.getPixel(11, 0) == Il0376fMinimal.WHITE

        when:
        d.clear(Il0376fMinimal.GRAY2)

        then:
        d.getPixel(5, 1) == Il0376fMinimal.GRAY2

        when:
        d.clear(Il0376fMinimal.RED)

        then:
        d.getPixel(5, 1) == Il0376fMinimal.RED
    }

    def "waitBusy delegates to the connection"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il0376fFull(m, wf(), 16, 2, 0L)

        expect:
        d.waitBusy(10L)
        m.events()[m.events().size() - 1] == 'waitBusy:false:10'
    }

    def "read commands"() {
        given:
        def m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        def d = new Il0376fFull(m, wf(), 16, 2, 0L)

        when:
        m.queueRead(b(0x05))
        def status = d.readStatus()
        m.queueRead(b(0xE7, 0x00))
        def external = d.readTemperature()
        def cmds = m.commands()
        def around = cmds.subList(cmds.size() - 3, cmds.size())
        m.queueRead(b(0x19, 0x00))
        def warm = d.readTemperature()
        d.setTemperatureSensor(false)
        m.queueRead(b(0x1B, 0x00))
        def internal = d.readTemperature()
        m.queueRead(b(0x2A))
        def rev = d.readRevision()
        m.queueRead(b(0x14))
        def vcom = d.readVcom()
        m.queueRead(b(0x00))
        def low = d.readLowPower()
        m.queueRead(b(0x01))
        def ok = d.readLowPower()

        then:
        status == 5
        external == -25
        around == [0x04, 0x40, 0x02] // powers on around the read
        warm == 25
        internal == 0x0B
        rev == 0x2A
        Math.abs(vcom + 2.0d) < 1e-9d
        low
        !ok
    }

    def "reads need a half-duplex connection"() {
        when:
        new Il0376fFull(new MockDisplayConnection(), wf(), 16, 2, 0L).readStatus()

        then:
        thrown(UnsupportedOperationException)
    }
}
