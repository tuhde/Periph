package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class Ili9341Spec extends Specification {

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
        def d = new Ili9341Minimal(m)

        then:
        m.events().take(30) == ['backlight:false', 'reset', 'delay:120', 'command:01:', 'delay:120', 'command:11:', 'delay:120', 'command:3a:55', 'command:36:48', 'command:20:', 'command:cf:00c130', 'command:ed:64031281', 'command:e8:850078', 'command:cb:392c003402', 'command:f7:20', 'command:ea:0000', 'command:c0:23', 'command:c1:10', 'command:c5:3e28', 'command:c7:86', 'command:b1:0018', 'command:b6:088227', 'command:f2:00', 'command:26:01', 'command:e0:0f312b0c0e084ef1370710030e0900', 'command:e1:000e1403110731c148080f0c31360f', 'command:13:', 'command:2a:000000ef', 'command:2b:0000013f', 'beginWrite:2c']
        m.events().findAll { it.startsWith('data:') }.sum { (it.length() - 5).intdiv(2) } == 240 * 320 * 2
        m.events().takeRight(3) == ['endWrite', 'command:29:', 'backlight:true']
        d.width() == 240
        d.height() == 320

        when:
        new Ili9341Minimal(new MockDisplayConnection(), 4, true, false, true)

        then:
        thrown(IllegalArgumentException)
    }

    def "MADCTL with mirrorX=#mirrorX bgr=#bgr"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ili9341Full(m, 0, mirrorX, false, bgr)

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
        def d = new Ili9341Full(m)

        expect:
        drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) } == ['command:2a:00010003', 'command:2b:00020003', 'beginWrite:2c',
                                                        'data:123412341234123412341234', 'endWrite']
        drawn(m) { d.setScrollArea(10, 30) } == ['command:33:000a0118001e']
        drawn(m) { d.sleep() } == ['backlight:false', 'command:28:', 'command:10:', 'delay:120']
        drawn(m) { d.wake() } == ['command:11:', 'delay:120', 'command:29:', 'backlight:true']

        when:
        m.queueRead((byte) 0x00, (byte) 0x93, (byte) 0x41)

        then:
        d.readId() == [0x00, 0x93, 0x41] as int[]
    }

    def "vendor settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ili9341Full(m)
        def table = (0..14).collect { it as byte } as byte[]

        expect:
        drawn(m) {
            d.setBrightness(200)
            d.setContentAdaptive(2)
            d.setFrameRate(24, 0)
            d.setFrameRate(31, 3)
            d.setInversionControl(true, false, false)
            d.setInversionControl(false, true, true)
            d.setPowerControl(35, 2)
            d.setVcom(62, 40)
            d.setVcomOffset(-58)
            d.setVcomOffset(63)
            d.setGammaTable(table, table)
        } == ['command:51:c8', 'command:53:24', 'command:55:02', 'command:b1:0018', 'command:b1:031f', 'command:b4:04', 'command:b4:03', 'command:c0:23', 'command:c1:12', 'command:c5:3e28', 'command:c7:86', 'command:c7:ff', 'command:e0:000102030405060708090a0b0c0d0e', 'command:e1:000102030405060708090a0b0c0d0e']
    }

    def "out of range argument is rejected: #label"() {
        given:
        def d = new Ili9341Full(new MockDisplayConnection())

        when:
        action(d)

        then:
        thrown(IllegalArgumentException)

        where:
        label         | action
        'brightness'  | { Ili9341Full it -> it.setBrightness(256) }
        'mode'        | { Ili9341Full it -> it.setContentAdaptive(4) }
        'rtna'        | { Ili9341Full it -> it.setFrameRate(15, 0) }
        'diva'        | { Ili9341Full it -> it.setFrameRate(24, 4) }
        'vrh'         | { Ili9341Full it -> it.setPowerControl(2, 0) }
        'bt'          | { Ili9341Full it -> it.setPowerControl(35, 4) }
        'vmh'         | { Ili9341Full it -> it.setVcom(128, 0) }
        'vml'         | { Ili9341Full it -> it.setVcom(0, 101) }
        'offset'      | { Ili9341Full it -> it.setVcomOffset(-64) }
        'gamma table' | { Ili9341Full it -> it.setGammaTable(new byte[14], new byte[15]) }
    }
}
