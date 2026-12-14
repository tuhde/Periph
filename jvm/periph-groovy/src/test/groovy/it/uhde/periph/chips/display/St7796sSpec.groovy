package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import it.uhde.periph.connection.WireMode
import spock.lang.Specification

class St7796sSpec extends Specification {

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
        def d = new St7796sMinimal(m)

        then:
        m.events().take(26) == ['backlight:false', 'reset', 'delay:120', 'command:01:', 'delay:120', 'command:11:', 'delay:120', 'command:3a:55', 'command:36:48', 'command:20:', 'command:f0:c3', 'command:f0:96', 'command:b4:01', 'command:b6:80023b', 'command:e8:408a00002919a533', 'command:c1:06', 'command:c2:a7', 'command:c5:18', 'command:e0:f0090b0604152f54423c1714181b', 'command:e1:e0090b0604032b43423b1614171b', 'command:f0:3c', 'command:f0:69', 'command:13:', 'command:2a:0000013f', 'command:2b:000001df', 'beginWrite:2c']
        m.events().findAll { it.startsWith('data:') }.sum { (it.length() - 5).intdiv(2) } == 320 * 480 * 2
        m.events().takeRight(3) == ['endWrite', 'command:29:', 'backlight:true']
        d.width() == 320
        d.height() == 480

        when:
        new St7796sMinimal(new MockDisplayConnection(), 4, true, false, true)

        then:
        thrown(IllegalArgumentException)
    }

    def "MADCTL with mirrorX=#mirrorX bgr=#bgr"() {
        given:
        def m = new MockDisplayConnection()
        def d = new St7796sFull(m, 0, mirrorX, false, bgr)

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
        def d = new St7796sFull(m)

        expect:
        drawn(m) { d.fillRect(1, 2, 3, 2, 0x1234) } == ['command:2a:00010003', 'command:2b:00020003', 'beginWrite:2c',
                                                        'data:123412341234123412341234', 'endWrite']
        drawn(m) { d.setScrollArea(10, 30) } == ['command:33:000a01b8001e']
        drawn(m) { d.sleep() } == ['backlight:false', 'command:28:', 'command:10:', 'delay:120']
        drawn(m) { d.wake() } == ['command:11:', 'delay:120', 'command:29:', 'backlight:true']

        when:
        m.queueRead((byte) 0x01, (byte) 0x02, (byte) 0x03)

        then:
        d.readId() == [0x01, 0x02, 0x03] as int[]
    }

    def "vendor settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new St7796sFull(m)
        def table = (0..13).collect { it as byte } as byte[]

        expect:
        drawn(m) {
            d.setBrightness(200)
            d.setContentAdaptive(2)
            d.setFrameRate()
            d.setFrameRate(15, 31, 3)
            d.setDotInversion(2)
            d.setPowerControl(39)
            d.setGateVoltages(2, 5)
            d.setVcom(63)
            d.setVcomOffset(-32)
            d.setVcomOffset(31)
            d.setGammaTable(table, table)
        } == ['command:51:c8', 'command:53:24', 'command:55:02', 'command:f0:c3', 'command:f0:96', 'command:b1:a010', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:b1:f31f', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:b4:02', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:c1:27', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:c0:8025', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:c5:3f', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:c6:a0', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:c6:9f', 'command:f0:3c', 'command:f0:69', 'command:f0:c3', 'command:f0:96', 'command:e0:000102030405060708090a0b0c0d', 'command:e1:000102030405060708090a0b0c0d', 'command:f0:3c', 'command:f0:69']
    }

    def "out of range argument is rejected: #label"() {
        given:
        def d = new St7796sFull(new MockDisplayConnection())

        when:
        action(d)

        then:
        thrown(IllegalArgumentException)

        where:
        label | action
        'setGammaCurve(1)' | { St7796sFull it -> it.setGammaCurve(1) }
        'setBrightness(256)' | { St7796sFull it -> it.setBrightness(256) }
        'setContentAdaptive(4)' | { St7796sFull it -> it.setContentAdaptive(4) }
        'setFrameRate(16, 0, 0)' | { St7796sFull it -> it.setFrameRate(16, 0, 0) }
        'setFrameRate(10, 32, 0)' | { St7796sFull it -> it.setFrameRate(10, 32, 0) }
        'setFrameRate(10, 16, 4)' | { St7796sFull it -> it.setFrameRate(10, 16, 4) }
        'setDotInversion(3)' | { St7796sFull it -> it.setDotInversion(3) }
        'setPowerControl(40)' | { St7796sFull it -> it.setPowerControl(40) }
        'setGateVoltages(8, 0)' | { St7796sFull it -> it.setGateVoltages(8, 0) }
        'setGateVoltages(0, 8)' | { St7796sFull it -> it.setGateVoltages(0, 8) }
        'setVcom(64)' | { St7796sFull it -> it.setVcom(64) }
        'setVcomOffset(32)' | { St7796sFull it -> it.setVcomOffset(32) }
        'setVcomOffset(-33)' | { St7796sFull it -> it.setVcomOffset(-33) }
        'gamma table' | { St7796sFull it -> it.setGammaTable(new byte[13], new byte[14]) }
    }
}
