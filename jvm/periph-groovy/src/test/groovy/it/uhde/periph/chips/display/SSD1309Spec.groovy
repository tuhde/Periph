package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class SSD1309Spec extends Specification {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length]
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i]
        b
    }

    private static byte[] last(MockConnection c) {
        c.writes()[c.writes().size() - 1]
    }

    /** Run call and check the single command stream it writes. */
    private static boolean cmd(MockConnection c, List<Integer> want, Closure call) {
        int n = c.writes().size()
        call.call()
        c.writes().size() == n + 1 && last(c) == bytes(([0x00] + want) as int[])
    }

    private static final byte[] SETUP = bytes(0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0,
            0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6)

    def "init sequence"() {
        when:
        def c = new MockConnection()
        def lcd = new SSD1309Minimal(c)

        then:
        lcd.width() == 128
        c.writes()[0] == SETUP
        c.writes().size() == 1 + 8 * 6 + 1
        last(c) == bytes(0x00, 0xAF)

        when:
        new SSD1309Minimal(new MockConnection(), 128, 64, false)

        then:
        thrown(IllegalArgumentException)

        when:
        new SSD1309Full(new MockConnection(), 128, 64, false)

        then:
        thrown(IllegalArgumentException)
    }

    def "overrides"() {
        given:
        def c = new MockConnection()
        def f = new SSD1309Full(c)

        expect:
        cmd(c, [0x81, 0x00]) { f.setContrast(0) }
        cmd(c, [0xD9, 0x52]) { f.setPrecharge(2, 5) }
        cmd(c, [0xDB, 0x3C]) { f.setVcomh(0xFF) }
        cmd(c, [0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F]) { f.setScrollHorizontal(true, 0, 7, 7) }
        cmd(c, [0x27, 0x00, 1, 4, 3, 0x00, 8, 120]) { f.setScrollHorizontal(false, 1, 3, 4, 8, 120) }
        cmd(c, [0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F]) { f.setScrollVertical(true, 0, 7, 6, 5) }
        cmd(c, [0x2A, 0x00, 2, 0, 4, 1, 4, 100]) { f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100) }

        when:
        int n = c.writes().size()
        f.setChargePump(false)

        then:
        c.writes().size() == n

        when:
        f.setChargePump(true)

        then:
        thrown(UnsupportedOperationException)
        c.writes().size() == n
    }

    def "new commands"() {
        given:
        def c = new MockConnection()
        def f = new SSD1309Full(c)

        expect:
        cmd(c, [0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120]) { f.scrollContent(false, 2, 5, 8, 120) }
        cmd(c, [0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127]) { f.scrollContent(true, 0, 7, 0, 127) }
        cmd(c, [0xDC, 0x03]) { f.setGpio(3) }
        cmd(c, [0xFD, 0x16]) { f.setCommandLock(true) }
        cmd(c, [0xFD, 0x12]) { f.setCommandLock(false) }
        cmd(c, [0xAF]) { f.setDisplay(true) }
    }

    def "spi"() {
        given:
        def dc = new MockDisplayConnection()
        def lcd = new SSD1309SpiMinimal(dc)
        def cmds = dc.commands()

        expect:
        dc.events()[0] == 'reset'
        (0..<(SETUP.length - 1)).every { int i -> cmds[i] == (SETUP[i + 1] & 0xFF) }
        cmds[cmds.size() - 1] == 0xAF

        when:
        lcd.setPixel(5, 0, true)
        lcd.show()
        def dc2 = new MockDisplayConnection()
        def c = new SSD1309SpiFull(dc2, 128, 64, true)
        int m = dc2.commands().size()
        c.setGpio(2)

        then:
        dc2.commands().subList(m, dc2.commands().size()) == [0xDC, 0x02]
    }
}
