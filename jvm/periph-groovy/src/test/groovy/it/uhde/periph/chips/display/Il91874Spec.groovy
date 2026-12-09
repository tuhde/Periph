package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class Il91874Spec extends Specification {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length]
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i]
        out
    }

    private static boolean cmdIs(MockDisplayConnection m, int index, int cmd, int... data) {
        m.commands()[index] == cmd && Arrays.equals(m.commandData(index), b(data))
    }

    def "init sequence at the default size"() {
        given:
        def m = new MockDisplayConnection()

        when:
        new Il91874Minimal(m)

        then:
        m.events()[0] == 'reset'
        m.events()[1] == 'waitBusy:false:30000'
        m.commands().size() == 3
        cmdIs(m, 0, 0x00, 0x1F)
        cmdIs(m, 1, 0x61, 0x01, 0x40, 0x01, 0x2C)
        cmdIs(m, 2, 0x50, 0x97)
    }

    def "init sends TRES for a smaller panel"() {
        given:
        def m = new MockDisplayConnection()

        when:
        new Il91874Minimal(m, 200, 100, 0L)

        then:
        cmdIs(m, 1, 0x61, 0x00, 0xC8, 0x00, 0x64)
    }

    def "invalid sizes and a BUSY_N timeout are rejected"() {
        when:
        new Il91874Minimal(new MockDisplayConnection(), 321, 300, 0L)

        then:
        thrown(IllegalArgumentException)

        when:
        new Il91874Minimal(new MockDisplayConnection(), 320, 301, 0L)

        then:
        thrown(IllegalArgumentException)

        when:
        def bad = new MockDisplayConnection()
        bad.setReady(false)
        new Il91874Minimal(bad)

        then:
        thrown(IOException)
    }

    def "framebuffer mapping"() {
        given:
        def d = new Il91874Full(new MockDisplayConnection(), 16, 2, 0L)

        expect:
        d.getPixel(0, 0) == Il91874Minimal.WHITE

        when:
        d.setPixel(0, 0, Il91874Minimal.BLACK)
        d.setPixel(9, 1, Il91874Minimal.RED)
        d.setPixel(-1, 0)
        d.setPixel(16, 0)
        d.setPixel(0, 2)

        then:
        d.getPixel(0, 0) == Il91874Minimal.BLACK
        d.getPixel(9, 1) == Il91874Minimal.BLACK // RED is drawn as BLACK in KW mode

        when:
        d.setPixel(0, 0, Il91874Minimal.WHITE)
        d.setMode(Il91874Minimal.MODE_KWR)
        d.setPixel(9, 1, Il91874Minimal.RED)

        then:
        d.getPixel(0, 0) == Il91874Minimal.WHITE
        d.getPixel(9, 1) == Il91874Minimal.RED
    }

    def "KW show runs DTM1 (OLD) DTM2 (NEW) PON DRF POF with BUSY_N waits"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Minimal(m, 16, 2, 1000L)
        d.setPixel(0, 0, Il91874Minimal.BLACK)
        int n = m.events().size()

        when:
        d.show()
        def tail = m.events().subList(n, m.events().size())

        then:
        tail[0] == 'command:10:'
        tail[1] == 'data:80000000'
        tail[2] == 'command:13:'
        tail[3] == 'data:7fffffff'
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

    def "KWR show sends the B/W plane then the red plane"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Full(m, 16, 2, 0L)
        d.setMode(Il91874Minimal.MODE_KWR)
        d.setPixel(0, 0, Il91874Minimal.RED)
        int n = m.events().size()

        when:
        d.show()

        then:
        m.events()[n + 1] == 'data:7fffffff'
        m.events()[n + 3] == 'data:80000000'
    }

    def "sleep then show wakes the controller"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Minimal(m, 16, 2, 0L)

        when:
        d.sleep()

        then:
        m.commands().indexOf(0x07) >= 0
        Arrays.equals(m.commandData(m.commands().indexOf(0x07)), b(0xA5))
        !m.commands().contains(0x02)

        when:
        d.show()

        then:
        m.events().count { it == 'reset' } == 2
    }

    def "settings encodings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Full(m, 16, 2, 0L)
        int base = m.commands().size()

        when:
        d.setMode(Il91874Minimal.MODE_KWR)
        d.setMode(Il91874Minimal.MODE_KW)
        d.setFlip(true, false)
        d.setPower(10.0d, 10.0d, 3.0d, 16.0d)
        d.setPower(2.4d, 15.0d, 5.0d, 13.0d)
        d.setPower(11.0d, 11.0d, -3.0d, 16.0d)
        d.setVcomDc(-1.0d)
        d.setOsc(0, 60)
        d.setOsc(2, 63)
        d.setSoftStart(0x17, 0x17, 0x17)
        d.setPowerOffDelays(5, 10, 40)
        d.setInterval(7)
        d.setTemperatureSensor(true, -3)
        int afterSettings = m.commands().size()
        d.writeLut(2, new byte[42])

        then:
        cmdIs(m, base, 0x00, 0x0F)
        cmdIs(m, base + 1, 0x50, 0xD7)
        cmdIs(m, base + 2, 0x00, 0x1F)
        cmdIs(m, base + 3, 0x50, 0x97)
        cmdIs(m, base + 4, 0x00, 0x1B)
        cmdIs(m, base + 5, 0x01, 0x03, 0x00, 0x26, 0x26, 0x03)
        cmdIs(m, base + 6, 0x01, 0x03, 0x03, 0x00, 0x2B, 0x0D)
        cmdIs(m, base + 7, 0x01, 0x03, 0x00, 0x2B, 0x2B, 0x43) // negative VSHR sets the sign bit
        cmdIs(m, base + 8, 0x82, 0x12)
        cmdIs(m, base + 9, 0x30, 0x3C)
        cmdIs(m, base + 10, 0x30, 0xBF)
        cmdIs(m, base + 11, 0x06, 0x17, 0x17, 0x17)
        cmdIs(m, base + 12, 0x03, 0x07)
        cmdIs(m, base + 13, 0x50, 0x97)
        afterSettings == base + 14 // TSE is stored, not sent before PON
        m.commands()[base + 14] == 0x22
        m.commandData(base + 14).length == 42
        cmdIs(m, base + 15, 0x00, 0x3B)

        when:
        d.writeLut(5, new byte[1])

        then:
        thrown(IllegalArgumentException)

        when:
        d.writeLut(0, new byte[42])

        then:
        thrown(IllegalArgumentException)
    }

    def "TSE is sent right after PON"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Full(m, 16, 2, 0L)
        d.setTemperatureSensor(true, -3)
        int n = m.events().size()

        when:
        d.show()
        def tail = m.events().subList(n, m.events().size())
        int pon = tail.indexOf('command:04:')

        then:
        tail[pon + 2] == 'command:41:8b'
    }

    def "drawing primitives"() {
        given:
        def d = new Il91874Full(new MockDisplayConnection(), 16, 2, 0L)
        d.setMode(Il91874Minimal.MODE_KWR)

        when:
        d.drawLine(0, 0, 1, 1)
        d.drawRect(4, 0, 4, 2, Il91874Minimal.RED, true)

        then:
        d.getPixel(1, 1) == Il91874Minimal.BLACK
        d.getPixel(4, 0) == Il91874Minimal.RED
        d.getPixel(7, 1) == Il91874Minimal.RED

        when:
        d.clear()
        d.drawRect(0, 0, 4, 2)

        then:
        d.getPixel(3, 1) == Il91874Minimal.BLACK
        d.getPixel(4, 0) == Il91874Minimal.WHITE

        when:
        d.clear()
        d.blit(8, 0, b(0xA0), 4, 1)

        then:
        d.getPixel(8, 0) == Il91874Minimal.BLACK
        d.getPixel(9, 0) == Il91874Minimal.WHITE
        d.getPixel(10, 0) == Il91874Minimal.BLACK

        when:
        d.clear(Il91874Minimal.RED)

        then:
        d.getPixel(5, 1) == Il91874Minimal.RED
    }

    def "partial window"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Full(m, 32, 4, 0L)
        int n = m.events().size()

        when:
        d.showRegion(9, 1, 6, 2)
        def tail = m.events().subList(n, m.events().size())

        then:
        tail[0] == 'command:04:' // PON first
        tail[2] == 'command:14:0008000100080002'
        tail[3] == 'data:00' // OLD = NOT NEW of white
        tail[5] == 'command:15:0008000100080002'
        tail[6] == 'data:ff'
        tail[8] == 'command:16:0008000100080002'
        tail[10] == 'command:02:' // POF after the BUSY wait

        when:
        d.showRegion(0, 0, 8, 1, true)

        then:
        m.events().contains('command:16:8000000000080001')

        when:
        d.showRegion(0, 0, 0, 1)

        then:
        thrown(IllegalArgumentException)

        when:
        d.showRegion(40, 0, 4, 4)

        then:
        thrown(IllegalArgumentException)
    }

    def "wait_busy delegates"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Il91874Full(m, 16, 2, 0L)

        expect:
        d.waitBusy(10L)
        m.events()[m.events().size() - 1] == 'waitBusy:false:10'
    }

    def "reads"() {
        given:
        def m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        def d = new Il91874Full(m, 16, 2, 0L)

        when:
        m.queueRead(b(0x05))

        then:
        d.readStatus() == 5

        when:
        m.queueRead(b(0xE7, 0x00))

        then:
        d.readTemperature() == -25
        m.commands()[-3..-1] == [0x04, 0x40, 0x02] // powers on around the read

        when:
        m.queueRead(b(0x2A))

        then:
        d.readRevision() == 0x2A

        when:
        m.queueRead(b(0x0A))

        then:
        Math.abs(d.readVcom() - (-0.60d)) < 1e-9d

        when:
        m.queueRead(b(0x00))

        then:
        d.readLowPower()

        when:
        m.queueRead(b(0xFF, 0x11, 0x22))

        then:
        Arrays.equals(d.readOtp(2), b(0x11, 0x22))

        when:
        new Il91874Full(new MockDisplayConnection(), 16, 2, 0L).readStatus()

        then:
        thrown(UnsupportedOperationException)
    }
}
