package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class Gc9a01Spec extends Specification {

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
        def d = new Gc9a01Minimal(m)

        then:
        m.events().take(57) == ['backlight:false', 'reset', 'delay:120', 'command:01:', 'delay:150', 'command:11:', 'delay:120', 'command:3a:55', 'command:36:48', 'command:21:', 'command:ef:', 'command:eb:14', 'command:fe:', 'command:ef:', 'command:eb:14', 'command:84:40', 'command:85:ff', 'command:86:ff', 'command:87:ff', 'command:88:0a', 'command:89:21', 'command:8a:00', 'command:8b:80', 'command:8c:01', 'command:8d:01', 'command:8e:ff', 'command:8f:ff', 'command:b6:0000', 'command:90:08080808', 'command:bd:06', 'command:bc:00', 'command:ff:600104', 'command:c3:13', 'command:c4:13', 'command:c9:22', 'command:be:11', 'command:e1:100e', 'command:df:210c02', 'command:f0:45090808262a', 'command:f1:43707236376f', 'command:f2:45090808262a', 'command:f3:43707236376f', 'command:ed:1b0b', 'command:ae:77', 'command:cd:63', 'command:e8:34', 'command:62:180d71ed7070180f71ef7070', 'command:63:181171f17070181371f37070', 'command:64:2829f101f10007', 'command:66:3c00cd67454510000000', 'command:67:003c0000000154103298', 'command:74:10858000004e00', 'command:98:3e07', 'command:13:', 'command:2a:000000ef', 'command:2b:000000ef', 'beginWrite:2c']
        m.events().findAll { it.startsWith('data:') }.sum { (it.length() - 5).intdiv(2) } == 240 * 240 * 2
        m.events().takeRight(3) == ['endWrite', 'command:29:', 'backlight:true']
        d.width() == 240
        d.height() == 240

        when:
        new Gc9a01Minimal(new MockDisplayConnection(), 4, true, false, true)

        then:
        thrown(IllegalArgumentException)
    }

    def "MADCTL with mirrorX=#mirrorX bgr=#bgr"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Gc9a01Full(m, 0, mirrorX, false, bgr)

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
        def d = new Gc9a01Full(m)

        expect:
        drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) } == ['command:2a:00010003', 'command:2b:00020003', 'beginWrite:2c',
                                                        'data:123412341234123412341234', 'endWrite']
        drawn(m) { d.setScrollArea(10, 30) } == ['command:33:000a00c8001e']
        drawn(m) { d.sleep() } == ['backlight:false', 'command:28:', 'command:10:', 'delay:120']
        drawn(m) { d.wake() } == ['command:11:', 'delay:120', 'command:29:', 'backlight:true']

        when:
        m.queueRead((byte) 0x00, (byte) 0x9A, (byte) 0x01)

        then:
        d.readId() == [0x00, 0x9A, 0x01] as int[]
    }

    def "vendor settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Gc9a01Full(m)
        def positive = (0..11).collect { it as byte } as byte[]
        def negative = (20..31).collect { it as byte } as byte[]

        expect:
        drawn(m) {
            d.setBrightness(200)
            [0, 1, 2, 4, 8].each { int dots -> d.setDotInversion(dots) }
            d.setPowerControl(19, 18, 34)
            d.setGammaTable(positive, negative)
        } == ['command:51:c8', 'command:53:24', 'command:e8:04', 'command:e8:14', 'command:e8:24', 'command:e8:34', 'command:e8:44', 'command:c3:13', 'command:c4:12', 'command:c9:22', 'command:f2:000102030405', 'command:f3:060708090a0b', 'command:f0:141516171819', 'command:f1:1a1b1c1d1e1f']
    }

    def "out of range argument is rejected: #label"() {
        given:
        def d = new Gc9a01Full(new MockDisplayConnection())

        when:
        action(d)

        then:
        thrown(IllegalArgumentException)

        where:
        label         | action
        'gamma curve' | { Gc9a01Full it -> it.setGammaCurve(1) }
        'brightness'  | { Gc9a01Full it -> it.setBrightness(256) }
        'dots'        | { Gc9a01Full it -> it.setDotInversion(3) }
        'vreg1a'      | { Gc9a01Full it -> it.setPowerControl(128, 0, 0) }
        'vreg1b'      | { Gc9a01Full it -> it.setPowerControl(0, -1, 0) }
        'vrh'         | { Gc9a01Full it -> it.setPowerControl(0, 0, 64) }
        'gamma table' | { Gc9a01Full it -> it.setGammaTable(new byte[11], new byte[12]) }
    }
}
