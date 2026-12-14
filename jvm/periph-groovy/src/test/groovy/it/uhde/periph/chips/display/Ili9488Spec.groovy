package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class Ili9488Spec extends Specification {

    /** Events recorded while running the action. */
    private static List<String> drawn(MockDisplayConnection m, Closure action) {
        m.events().clear()
        action()
        new ArrayList<String>(m.events())
    }

    def "init sequence"() {
        given:
        def m = new MockDisplayConnection()

        when:
        def d = new Ili9488Minimal(m)

        then:
        m.events().take(25) == ['backlight:false', 'reset', 'delay:120', 'command:01:', 'delay:120', 'command:11:', 'delay:120', 'command:3a:66', 'command:36:48', 'command:20:', 'command:e0:00030908160a3f784c090a08161a0f', 'command:e1:001619030f05324546040e0d35370f', 'command:c0:1715', 'command:c1:41', 'command:c5:001280', 'command:b0:00', 'command:b1:a0', 'command:b4:02', 'command:b6:02023b', 'command:b7:c6', 'command:f7:a9512c82', 'command:13:', 'command:2a:0000013f', 'command:2b:000001df', 'beginWrite:2c']
        m.events().findAll { it.startsWith('data:') }.sum { (it.length() - 5).intdiv(2) } == 320 * 480 * 3
        m.events().takeRight(3) == ['endWrite', 'command:29:', 'backlight:true']
        d.width() == 320
        d.height() == 480

        when:
        new Ili9488Minimal(new MockDisplayConnection(), 4, true, false, true)

        then:
        thrown(IllegalArgumentException)
    }

    def "MADCTL with mirrorX=#mirrorX bgr=#bgr"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ili9488Full(m, 0, mirrorX, false, bgr)

        when:
        def got = drawn(m) { (0..3).each { int r -> d.setRotation(r) } }

        then:
        got == want.collect { 'command:36:' + it }

        where:
        mirrorX | bgr   || want
        true    | true  || ['48', '28', '88', 'e8']
        false   | false || ['00', '60', 'c0', 'a0']
        true    | false || ['40', '20', '80', 'e0']
    }

    def "drawing and generic operations"() {
        given:
        def m = new MockDisplayConnection(WireMode.HALF_DUPLEX_PIN)
        def d = new Ili9488Full(m)

        expect:
        drawn(m) { d.fillRect(1, 2, 2, 1, 0xF800) } == ['command:2a:00010002', 'command:2b:00020002', 'beginWrite:2c',
                                                        'data:fc0000fc0000', 'endWrite']
        drawn(m) { d.setScrollArea(10, 30) } == ['command:33:000a01b8001e']
        drawn(m) { d.sleep() } == ['backlight:false', 'command:28:', 'command:10:', 'delay:120']
        drawn(m) { d.wake() } == ['command:11:', 'delay:120', 'command:29:', 'backlight:true']

        when:
        m.queueRead((byte) 0x01, (byte) 0x02, (byte) 0x03)

        then:
        d.readId() == [0x01, 0x02, 0x03] as int[]
    }

    def "pixels are cut in source units"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ili9488Full(m)
        byte[] raw = [(byte) 0xF8, 0x00, 0x07, (byte) 0xE0, 0x00, 0x1F, 0x00, 0x1F, (byte) 0xF8, 0x00, 0x07, (byte) 0xE0] as byte[]
        short[] words = [(short) 0xF800, 0x07E0, 0x001F, 0x001F, (short) 0xF800, 0x07E0] as short[]
        def clipped = ['command:2a:00000001', 'command:2b:00000001', 'beginWrite:2c', 'data:00fc000000fc', 'data:fc000000fc00', 'endWrite']

        expect:
        drawn(m) { d.blit(-1, 0, 3, 2, raw) } == clipped
        drawn(m) { d.blit(-1, 0, 3, 2, words) } == clipped

        when:
        d.beginPixels(0, 0, 3, 1)

        then:
        drawn(m) { d.writePixels(java.util.Arrays.copyOf(raw, 6)) } == ['data:fc000000fc000000fc']
        drawn(m) { d.writePixels(java.util.Arrays.copyOf(words, 3)) } == ['data:fc000000fc000000fc']
    }

    def "vendor settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ili9488Full(m)
        def table = (0..14).collect { it as byte } as byte[]

        expect:
        drawn(m) {
            d.setBrightness(200)
            d.setContentAdaptive(2)
            d.setFrameRate()
            d.setFrameRate(15, 3, 31)
            d.setDotInversion(2)
            d.setPowerControl(31, 1, 7)
            d.setVcom(128)
            d.setGammaTable(table, table)
        } == ['command:51:c8', 'command:53:24', 'command:55:02', 'command:b1:a011', 'command:b1:f31f', 'command:b4:02', 'command:c0:1f01', 'command:c1:47', 'command:c5:008080', 'command:e0:000102030405060708090a0b0c0d0e', 'command:e1:000102030405060708090a0b0c0d0e']
    }

    def "out of range argument is rejected: #label"() {
        given:
        def d = new Ili9488Full(new MockDisplayConnection())

        when:
        action(d)

        then:
        thrown(IllegalArgumentException)

        where:
        label | action
        'setGammaCurve(1)' | { Ili9488Full it -> it.setGammaCurve(1) }
        'setBrightness(256)' | { Ili9488Full it -> it.setBrightness(256) }
        'setContentAdaptive(4)' | { Ili9488Full it -> it.setContentAdaptive(4) }
        'setFrameRate(16, 0, 17)' | { Ili9488Full it -> it.setFrameRate(16, 0, 17) }
        'setFrameRate(10, 4, 17)' | { Ili9488Full it -> it.setFrameRate(10, 4, 17) }
        'setFrameRate(10, 0, 15)' | { Ili9488Full it -> it.setFrameRate(10, 0, 15) }
        'setFrameRate(10, 0, 32)' | { Ili9488Full it -> it.setFrameRate(10, 0, 32) }
        'setDotInversion(3)' | { Ili9488Full it -> it.setDotInversion(3) }
        'setPowerControl(0, 1, 0)' | { Ili9488Full it -> it.setPowerControl(0, 1, 0) }
        'setPowerControl(1, 32, 0)' | { Ili9488Full it -> it.setPowerControl(1, 32, 0) }
        'setPowerControl(1, 1, 2)' | { Ili9488Full it -> it.setPowerControl(1, 1, 2) }
        'setPowerControl(1, 1, 8)' | { Ili9488Full it -> it.setPowerControl(1, 1, 8) }
        'setVcom(129)' | { Ili9488Full it -> it.setVcom(129) }
        'gamma table' | { Ili9488Full it -> it.setGammaTable(new byte[14], new byte[15]) }
    }
}
