package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class SSD1315Spec extends Specification {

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

    private static byte[] setupOf(boolean ext, int... iref) {
        List<Integer> l = [0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, ext ? 0x10 : 0x14, 0x20, 0x02, 0xA0,
                           0xC0, 0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20]
        iref.each { l << it }
        l << 0xA4 << 0xA6
        bytes(l as int[])
    }

    private static final byte[] SETUP = setupOf(false)

    def "init sequence"() {
        when:
        def c = new MockConnection()
        def lcd = new SSD1315Minimal(c)
        def i19 = new MockConnection()
        new SSD1315Minimal(i19, 128, 64, false, SSD1315Minimal.IREF_19_UA)
        def i30 = new MockConnection()
        new SSD1315Minimal(i30, 128, 64, false, SSD1315Minimal.IREF_30_UA)
        def ext = new MockConnection()
        new SSD1315Minimal(ext, 128, 64, true, SSD1315Minimal.IREF_EXTERNAL)

        then:
        lcd.width() == 128
        lcd.height() == 64
        c.writes()[0] == SETUP
        c.writes().size() == 1 + 8 * 6 + 1
        last(c) == bytes(0x00, 0xAF)
        i19.writes()[0] == setupOf(false, 0xAD, 0x10)
        i30.writes()[0] == setupOf(false, 0xAD, 0x30)
        ext.writes()[0] == setupOf(true)

        when:
        new SSD1315Minimal(new MockConnection(), 128, 64, false, 5)

        then:
        thrown(IllegalArgumentException)

        when:
        new SSD1315Minimal(new MockConnection(), 129, 64, false, -1)

        then:
        thrown(IllegalArgumentException)
    }

    def "overrides"() {
        given:
        def c = new MockConnection()
        def f = new SSD1315Full(c)

        expect:
        cmd(c, [0x81, 0x55]) { f.setContrast(0x55) }
        cmd(c, [0x81, 0x01]) { f.setContrast(0) }
        cmd(c, [0xD9, 0x52]) { f.setPrecharge(4, 10) }
        cmd(c, [0xD9, 0x32]) { f.setPrecharge(3, 5) }
        cmd(c, [0xD9, 0xFF]) { f.setPrecharge(30, 30) }
        cmd(c, [0xDB, 0x30]) { f.setVcomh(0xFF) }
        cmd(c, [0x8D, 0x14]) { f.setChargePump(true) }
        cmd(c, [0x8D, 0x94]) { f.setChargePump(true, SSD1315Full.PUMP_8V5) }
        cmd(c, [0x8D, 0x95]) { f.setChargePump(true, SSD1315Full.PUMP_9V0) }
        cmd(c, [0x8D, 0x10]) { f.setChargePump(false) }
        cmd(c, [0x26, 0x00, 0, 7, 7, 0x00, 0x7F]) { f.setScrollHorizontal(true, 0, 7, 7) }
        cmd(c, [0x27, 0x00, 1, 4, 3, 8, 120]) { f.setScrollHorizontal(false, 1, 3, 4, 8, 120) }
        cmd(c, [0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F]) { f.setScrollVertical(true, 0, 7, 6, 5) }
        cmd(c, [0x2A, 0x00, 2, 0, 4, 1, 4, 100]) { f.setScrollVertical(false, 2, 4, 0, 1, 0, 4, 100) }

        when:
        f.setChargePump(true, 6.0d)

        then:
        thrown(IllegalArgumentException)
    }

    def "new commands"() {
        given:
        def c = new MockConnection()
        def f = new SSD1315Full(c)

        expect:
        cmd(c, [0xAD, 0x10]) { f.setInternalIref(true, 19) }
        cmd(c, [0xAD, 0x30]) { f.setInternalIref(true, 30) }
        cmd(c, [0xAD, 0x00]) { f.setInternalIref(false, 19) }
        cmd(c, [0x2D, 0x00, 2, 0x01, 5, 8, 120]) { f.scrollContent(false, 2, 5, 8, 120) }
        cmd(c, [0x2C, 0x00, 0, 0x01, 7, 0, 127]) { f.scrollContent(true, 0, 7, 0, 127) }
        cmd(c, [0x23, 0x23]) { f.setFade(SSD1315Full.FADE_FADE, 3) }
        cmd(c, [0x23, 0x3F]) { f.setFade(SSD1315Full.FADE_BLINK, 15) }
        cmd(c, [0x23, 0x00]) { f.setFade(SSD1315Full.FADE_OFF, 0) }
        cmd(c, [0xD6, 0x01]) { f.setZoom(true) }
        cmd(c, [0xD6, 0x00]) { f.setZoom(false) }
        cmd(c, [0xDA, 0x02]) { f.setComConfig(false, false) }

        when:
        f.setZoom(true)

        then:
        thrown(IllegalStateException)

        when:
        f.setFade(3, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        def f32 = new SSD1315Full(new MockConnection(), 128, 32, false, -1)
        f32.setZoom(true)

        then:
        thrown(IllegalStateException)

        expect:
        cmd(c, [0xDA, 0x12]) { f.setComConfig(true, false) }
        cmd(c, [0xD6, 0x01]) { f.setZoom(true) }
        cmd(c, [0xAF]) { f.setDisplay(true) }
    }

    def "spi"() {
        given:
        def dc = new MockDisplayConnection()
        def lcd = new SSD1315SpiMinimal(dc)
        def cmds = dc.commands()

        expect:
        dc.events()[0] == 'reset'
        (0..<(SETUP.length - 1)).every { int i -> cmds[i] == (SETUP[i + 1] & 0xFF) }
        cmds[cmds.size() - 1] == 0xAF

        when:
        lcd.setPixel(5, 0, true)
        lcd.show()
        def dc2 = new MockDisplayConnection()
        def c = new SSD1315SpiFull(dc2, 128, 64, false, SSD1315Minimal.IREF_EXTERNAL)
        int m = dc2.commands().size()
        c.setZoom(true)

        then:
        dc2.commands().subList(m, dc2.commands().size()) == [0xD6, 0x01]
    }
}
