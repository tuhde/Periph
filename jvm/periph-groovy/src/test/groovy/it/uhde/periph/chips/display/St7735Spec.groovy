package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class St7735Spec extends Specification {

    /** Events recorded while running the action. */
    private static List<String> drawn(MockDisplayConnection m, Closure action) {
        m.events().clear()
        action()
        new ArrayList<String>(m.events())
    }

    private static int dataBytes(List<String> events) {
        (int) events.findAll { it.startsWith('data:') }.collect { (it.length() - 5).intdiv(2) }.sum(0)
    }

    private static boolean rejects(Closure action) {
        try {
            action()
            false
        } catch (IllegalArgumentException ignored) {
            true
        }
    }

    def "init sequence"() {
        given:
        def m = new MockDisplayConnection()

        when:
        def d = new St7735Minimal(m)

        then:
        m.events().take(26) == ['backlight:false', 'reset', 'delay:120', 'command:01:', 'delay:120', 'command:11:', 'delay:120', 'command:3a:55', 'command:36:08', 'command:20:', 'command:b1:012c2d', 'command:b2:012c2d', 'command:b3:012c2d012c2d', 'command:b4:07', 'command:c0:a20284', 'command:c1:c5', 'command:c2:0a00', 'command:c3:8a2a', 'command:c4:8aee', 'command:c5:0e', 'command:e0:021c07123732292d29252b3900010310', 'command:e1:031d07062e2c292d2e2e373f00000210', 'command:13:', 'command:2a:00020081', 'command:2b:000100a0', 'beginWrite:2c']
        dataBytes(m.events()) == 128 * 160 * 2
        m.events().takeRight(3) == ['endWrite', 'command:29:', 'backlight:true']
        d.width() == 128
        d.height() == 160
    }

    private static List<Integer> offsets(St7735Full d, MockDisplayConnection m, int rotation) {
        d.setRotation(rotation)
        def ev = drawn(m) { d.drawPixel(0, 0, 0) }
        [d.width(), d.height(), Integer.parseInt(ev[0].substring(11, 15), 16), Integer.parseInt(ev[1].substring(11, 15), 16)]
    }

    def "offsets for all rotations of #panel"() {
        given:
        def m = new MockDisplayConnection()
        def d = new St7735Full(m, panel)

        expect:
        (0..3).collect { int r -> offsets(d, m, r) } == want

        where:
        panel                               | want
        St7735Minimal.Panel.GREEN_128X160   | [[128, 160, 2, 1], [160, 128, 1, 2], [128, 160, 2, 1], [160, 128, 1, 2]]
        St7735Minimal.Panel.GREEN_128X128   | [[128, 128, 2, 1], [128, 128, 1, 2], [128, 128, 2, 3], [128, 128, 3, 2]]
        St7735Minimal.Panel.MINI_80X160_IPS | [[80, 160, 26, 1], [160, 80, 1, 26], [80, 160, 26, 1], [160, 80, 1, 26]]
    }

    def "presets, custom sizes and overrides"() {
        given:
        def m = new MockDisplayConnection()
        def green = St7735Minimal.Panel.GREEN_128X160

        expect:
        offsets(new St7735Full(m, green, 0, 100, 100, -1, -1, null, null), m, 0) == [100, 100, 16, 31]
        offsets(new St7735Full(m, green, 0, 0, 0, 0, 0, null, null), m, 2) == [128, 160, 4, 2]
        drawn(m) { new St7735Minimal(m, St7735Minimal.Panel.MINI_80X160_IPS) }[8..9] == ['command:36:08', 'command:21:']
        drawn(m) { new St7735Minimal(m, St7735Minimal.Panel.BLACK_128X160) }[8..9] == ['command:36:00', 'command:20:']
        drawn(m) { new St7735Minimal(m, green, 0, 0, 0, -1, -1, true, false) }[8..9] == ['command:36:00', 'command:21:']
    }

    def "invalid geometry is rejected"() {
        given:
        def m = new MockDisplayConnection()
        def green = St7735Minimal.Panel.GREEN_128X160

        expect:
        rejects { new St7735Minimal(m, green, 0, 133, 160, -1, -1, null, null) }
        rejects { new St7735Minimal(m, green, 0, 128, 163, -1, -1, null, null) }
        rejects { new St7735Minimal(m, green, 0, -1, 10, -1, -1, null, null) }
        rejects { new St7735Minimal(m, green, 0, 0, 0, 5, -1, null, null) }
        rejects { new St7735Minimal(m, green, 4) }
    }

    def "drawing"() {
        given:
        def m = new MockDisplayConnection()
        def d = new St7735Full(m, St7735Minimal.Panel.MINI_80X160_IPS)
        byte[] bitmap = new byte[24]
        (0..<24).each { int i -> bitmap[i] = (byte) i }

        expect:
        drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) } == ['command:2a:001b001d', 'command:2b:00030004', 'beginWrite:2c',
                                                        'data:123412341234123412341234', 'endWrite']
        drawn(m) {
            d.fillRect(80, 0, 5, 5, 0)
            d.fillRect(0, 0, 0, 5, 0)
            d.drawPixel(-1, 0, 1)
        } == []
        drawn(m) { d.blit(10, 20, 4, 3, bitmap) }[3] == 'data:000102030405060708090a0b0c0d0e0f1011121314151617'
        drawn(m) { d.blit(78, -1, 4, 3, bitmap) } == ['command:2a:00680069', 'command:2b:00010002', 'beginWrite:2c',
                                                       'data:08090a0b', 'data:10111213', 'endWrite']
        drawn(m) { d.blit(0, 0, 2, 2, [0x0102, 0x0304, 0x0506, 0x0708] as short[]) }[3] == 'data:0102030405060708'
        rejects { d.blit(0, 0, 4, 3, new byte[22]) }
        drawn(m) { d.drawLine(9, 5, 0, 5, 1) }.size() == 5
        drawn(m) { d.drawLine(0, 0, 3, 3, 1) }.size() == 20
        dataBytes(drawn(m) { d.drawRect(0, 0, 4, 3, 1, false) }) == 20
        dataBytes(drawn(m) { d.drawRect(0, 0, 4, 3, 1, true) }) == 24
        drawn(m) {
            d.beginPixels(1, 1, 2, 2)
            d.writePixels([0, 1, 0, 2] as byte[])
            d.writePixels([3, 4] as short[])
            d.endPixels()
        } == ['command:2a:001b001c', 'command:2b:00020003', 'beginWrite:2c', 'data:00010002', 'data:00030004', 'endWrite']
        rejects { d.beginPixels(0, 0, 81, 1) }
        rejects { d.beginPixels(-1, 0, 2, 2) }
    }

    def "scroll, partial, modes and sleep"() {
        given:
        def m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        def d = new St7735Full(m)

        expect:
        drawn(m) {
            d.setScrollArea(10, 30)
            d.scroll(5)
            d.scroll(-1)
            d.scrollOff()
            d.setPartialArea(0, 99)
            d.partialOff()
        } == ['command:33:000b0078001f', 'command:37:0010', 'command:37:0082', 'command:13:', 'command:37:0000',
              'command:30:00010064', 'command:12:', 'command:13:']
        rejects { d.setScrollArea(100, 60) }
        rejects { d.setPartialArea(0, 160) }
        drawn(m) {
            d.setColorOrder(false)
            d.setRotation(3)
            d.setInversion(true)
            d.setIdle(true)
            d.setTearing(true, true)
            d.setTearing(false, false)
            d.setGammaCurve(4)
            d.sendCommand(0xAB, [1, 2] as byte[])
        } == ['command:36:00', 'command:36:a0', 'command:21:', 'command:39:', 'command:35:01', 'command:34:',
              'command:26:08', 'command:ab:0102']
        rejects { d.scroll(1) }
        rejects { d.setRotation(4) }
        rejects { d.setGammaCurve(5) }
        drawn(m) {
            d.sleep()
            d.wake()
        } == ['backlight:false', 'command:28:', 'command:10:', 'delay:120', 'command:11:', 'delay:120', 'command:29:', 'backlight:true']
    }

    def "read id"() {
        given:
        def m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        def d = new St7735Full(m)
        m.queueRead([0x7C, 0x89, 0xF0] as byte[])

        expect:
        d.readId() == [0x7C, 0x89, 0xF0] as int[]

        when:
        new St7735Full(new MockDisplayConnection()).readId()

        then:
        thrown(UnsupportedOperationException)
    }

    def "vendor settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new St7735Full(m)
        def table = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15] as byte[]

        expect:
        drawn(m) {
            d.setFrameRate(1, 44, 45)
            d.setInversionControl(true, true, true)
            d.setInversionControl(false, true, false)
            d.setPowerControl(5, 2, 2)
            d.setGateVoltage(3, 1, 1)
            d.setVcom(14)
            d.setGammaTable(table, table)
        } == ['command:b1:012c2d', 'command:b4:07', 'command:b4:02', 'command:c0:a20284', 'command:c1:c5', 'command:c5:0e', 'command:e0:000102030405060708090a0b0c0d0e0f', 'command:e1:000102030405060708090a0b0c0d0e0f']
        rejects { d.setFrameRate(16, 1, 1) }
        rejects { d.setFrameRate(1, 0, 1) }
        rejects { d.setFrameRate(1, 1, 64) }
        rejects { d.setPowerControl(8, 0, 0) }
        rejects { d.setPowerControl(0, 32, 0) }
        rejects { d.setGateVoltage(0, 0, 3) }
        rejects { d.setGateVoltage(0, 4, 0) }
        rejects { d.setVcom(64) }
        rejects { d.setGammaTable(new byte[14], table) }
    }
}
