package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class SSD1312Spec extends Specification {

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

    private static byte[] setupOf(boolean ext, boolean iref) {
        List<Integer> l = [0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, ext ? 0x10 : 0x12, 0x20, 0x02, 0xA0,
                           0xC0, 0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20]
        if (iref) l << 0xAD << 0x50
        l << 0xA4 << 0xA6
        bytes(l as int[])
    }

    private static final byte[] SETUP = setupOf(false, false)

    def "init sequence"() {
        when:
        def c = new MockConnection()
        def lcd = new SSD1312Minimal(c)
        def i = new MockConnection()
        new SSD1312Minimal(i, 128, 64, false, true)
        def e = new MockConnection()
        new SSD1312Minimal(e, 128, 64, true, false)

        then:
        lcd.height() == 64
        c.writes()[0] == SETUP
        c.writes().size() == 1 + 8 * 6 + 1
        last(c) == bytes(0x00, 0xAF)
        i.writes()[0] == setupOf(false, true)
        e.writes()[0] == setupOf(true, false)
    }

    def "overrides"() {
        given:
        def c = new MockConnection()
        def f = new SSD1312Full(c)

        expect:
        cmd(c, [0x81, 0x01]) { f.setContrast(0) }
        cmd(c, [0xD9, 0x52]) { f.setPrecharge(4, 10) }
        cmd(c, [0xDB, 0x30]) { f.setVcomh(0xFF) }
        cmd(c, [0x8D, 0x12]) { f.setChargePump(true) }
        cmd(c, [0x8D, 0x52]) { f.setChargePump(true, 8.0d) }
        cmd(c, [0x8D, 0x72]) { f.setChargePump(true, 9.0d) }
        cmd(c, [0x8D, 0x92]) { f.setChargePump(true, 10.0d) }
        cmd(c, [0x8D, 0x10]) { f.setChargePump(false) }
        cmd(c, [0xDA, 0x10]) { f.setComConfig(true, false) }
        cmd(c, [0xDA, 0x00]) { f.setComConfig(false, false) }
        cmd(c, [0xDA, 0x30]) { f.setComConfig(true, true) }

        when:
        f.setChargePump(true, 8.5d)

        then:
        thrown(IllegalArgumentException)
    }

    def "addressing and scroll"() {
        given:
        def c = new MockConnection()
        def f = new SSD1312Full(c)

        expect:
        cmd(c, [0x20, 0x01]) { f.setAddressingMode(SSD1312Full.ADDR_COM_PAGE) }

        when:
        int n = c.writes().size()
        f.show()

        then:
        c.writes()[n] == bytes(0x00, 0x21, 0, 127, 0x22, 0, 7)

        expect:
        cmd(c, [0x20, 0x09]) { f.setAddressingMode(SSD1312Full.ADDR_SEG_PAGE) }

        when:
        int m = c.writes().size()
        f.show()

        then:
        thrown(UnsupportedOperationException)
        c.writes().size() == m

        when:
        f.showPage(0)

        then:
        thrown(UnsupportedOperationException)

        expect:
        cmd(c, [0x20, 0x02]) { f.setAddressingMode(SSD1312Full.ADDR_PAGE_MODE) }

        when:
        f.setAddressingMode(SSD1306Minimal.ADDR_HORIZONTAL)

        then:
        thrown(IllegalArgumentException)

        when:
        f.setScrollHorizontal(true, 0, 7, 0)

        then:
        thrown(UnsupportedOperationException)

        when:
        f.setScrollVertical(true, 0, 7, 0, 1)

        then:
        thrown(UnsupportedOperationException)

        when:
        f.setScrollArea(0, 8)

        then:
        thrown(UnsupportedOperationException)

        when:
        f.scrollStart()

        then:
        thrown(UnsupportedOperationException)

        when:
        f.scrollStop()

        then:
        thrown(UnsupportedOperationException)
    }

    def "new commands"() {
        given:
        def c = new MockConnection()
        def f = new SSD1312Full(c)

        expect:
        cmd(c, [0xAD, 0x50]) { f.setInternalIref(true) }
        cmd(c, [0xAD, 0x40]) { f.setInternalIref(false) }
        cmd(c, [0xFD, 0x16]) { f.setCommandLock(true) }
        cmd(c, [0xFD, 0x12]) { f.setCommandLock(false) }
    }

    def "spi"() {
        given:
        def dc = new MockDisplayConnection()
        def lcd = new SSD1312SpiMinimal(dc)
        def cmds = dc.commands()

        expect:
        dc.events()[0] == 'reset'
        (0..<(SETUP.length - 1)).every { int i -> cmds[i] == (SETUP[i + 1] & 0xFF) }
        cmds[cmds.size() - 1] == 0xAF

        when:
        lcd.setPixel(5, 0, true)
        lcd.show()
        def dc2 = new MockDisplayConnection()
        def c = new SSD1312SpiFull(dc2, 128, 64, false, false)
        int m = dc2.commands().size()
        c.setCommandLock(true)

        then:
        dc2.commands().subList(m, dc2.commands().size()) == [0xFD, 0x16]
    }
}
