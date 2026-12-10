package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class SSD1327Spec extends Specification {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length]
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i]
        b
    }

    private static byte[] last(MockConnection c) {
        c.writes()[c.writes().size() - 1]
    }

    private static List<Integer> payload(List<byte[]> writes) {
        List<Integer> out = []
        writes.each { byte[] w -> for (int i = 1; i < w.length; i++) out << (w[i] & 0xFF) }
        out
    }

    private static final byte[] SETUP = bytes(0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00,
            0xAB, 0x01, 0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4)
    private static final byte[] WINDOW = bytes(0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F)

    def "init sequence"() {
        given:
        def c = new MockConnection()

        when:
        def lcd = new SSD1327Minimal(c)
        def data = c.writes().subList(2, c.writes().size() - 1)

        then:
        lcd.width() == 128
        lcd.height() == 128
        c.writes()[0] == SETUP
        c.writes()[1] == WINDOW
        data.every { byte[] w -> w[0] == 0x40 && (1..<w.length).every { w[it] == 0 } }
        payload(data).size() == 8192
        data[0].length == 32
        last(c) == bytes(0x00, 0xAF)
    }

    def "options and validation"() {
        given:
        def c = new MockConnection()

        when:
        new SSD1327Minimal(c, 128, 96, 0x51)

        then:
        c.writes()[0][5] == 0x5F
        c.writes()[0][11] == 0x51
        payload(c.writes().subList(2, c.writes().size() - 1)).size() == 6144

        when:
        new SSD1327Minimal(new MockConnection(), w, h, 0)

        then:
        thrown(IllegalArgumentException)

        where:
        w   | h
        127 | 128
        130 | 128
        128 | 8
        128 | 129
    }

    def "pixels and show"() {
        given:
        def c = new MockConnection()
        def lcd = new SSD1327Full(c)
        int n0 = c.writes().size()

        when:
        lcd.setPixel(0, 0, 5)
        lcd.setPixel(1, 0, 9)
        lcd.setPixel(127, 127, 15)
        lcd.setPixel(128, 0, 15)
        lcd.setPixel(-1, 5, 15)

        then:
        c.writes().size() == n0

        when:
        lcd.show()
        def p = payload(c.writes().subList(n0 + 1, c.writes().size()))

        then:
        c.writes()[n0] == WINDOW
        p.size() == 8192
        p[0] == 0x95
        p[8191] == 0xF0

        when:
        lcd.setPixel(1, 0, 3)

        then:
        lcd.getPixel(1, 0) == 3
        lcd.getPixel(0, 0) == 5

        when:
        lcd.clear(15)

        then:
        lcd.getPixel(127, 127) == 15

        when:
        lcd.clear()

        then:
        lcd.getPixel(10, 10) == 0
    }

    def "drawing"() {
        given:
        def f = new SSD1327Full(new MockConnection())

        when:
        f.setPixel(10, 4, 7)

        then:
        f.getPixel(10, 4) == 7
        f.getPixel(-1, 0) == 0

        when:
        f.fill(15)

        then:
        f.getPixel(127, 127) == 15

        when:
        f.clear()
        f.drawLine(0, 0, 3, 3, 9)

        then:
        (0..3).every { f.getPixel(it, it) == 9 }

        when:
        f.clear()
        f.drawRect(2, 2, 4, 3, 8, false)
        f.drawRect(10, 10, 3, 3, 6, true)

        then:
        f.getPixel(2, 2) == 8
        f.getPixel(5, 4) == 8
        f.getPixel(3, 3) == 0
        f.getPixel(11, 11) == 6

        when:
        f.clear()
        f.blit(0, 0, bytes(0b10100000), 3, 1, 12)
        f.blitGray(4, 0, bytes(0x21, 0x03), 3, 1)

        then:
        f.getPixel(0, 0) == 12
        f.getPixel(1, 0) == 0
        f.getPixel(2, 0) == 12
        f.getPixel(4, 0) == 1
        f.getPixel(5, 0) == 2
        f.getPixel(6, 0) == 3

        when:
        f.blit(0, 0, new byte[0], 8, 1, 1)

        then:
        thrown(IllegalArgumentException)
    }

    def "show region"() {
        given:
        def c = new MockConnection()
        def f = new SSD1327Full(c)
        f.setPixel(5, 2, 15)
        int n0 = c.writes().size()

        when:
        f.showRegion(5, 2, 2, 1)

        then:
        c.writes()[n0] == bytes(0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02)
        c.writes()[n0 + 1] == bytes(0x40, 0xF0, 0x00)
    }

    def "commands"() {
        given:
        def c = new MockConnection()
        def f = new SSD1327Full(c)

        expect:
        call(f, c, { it.setContrast(0x40) }) == bytes(0x00, 0x81, 0x40)
        call(f, c, { it.setDisplay(false) }) == bytes(0x00, 0xAE)
        call(f, c, { it.setDisplay(true) }) == bytes(0x00, 0xAF)
        call(f, c, { it.setInvert(true) }) == bytes(0x00, 0xA7)
        call(f, c, { it.setInvert(false) }) == bytes(0x00, 0xA4)
        call(f, c, { it.setAllOn(1) }) == bytes(0x00, 0xA5)
        call(f, c, { it.setAllOn(2) }) == bytes(0x00, 0xA6)
        call(f, c, { it.setAllOn(0) }) == bytes(0x00, 0xA4)
        call(f, c, { it.setFlip(true, false) }) == bytes(0x00, 0xA0, 0x03)
        call(f, c, { it.setFlip(false, true) }) == bytes(0x00, 0xA0, 0x10)
        call(f, c, { it.setFlip(true, true) }) == bytes(0x00, 0xA0, 0x13)
        call(f, c, { it.setRemap(0x51) }) == bytes(0x00, 0xA0, 0x51)
        call(f, c, { it.setFlip(false, false) }) == bytes(0x00, 0xA0, 0x40)
        call(f, c, { it.setStartLine(20) }) == bytes(0x00, 0xA1, 20)
        call(f, c, { it.setDisplayOffset(16) }) == bytes(0x00, 0xA2, 16)
        call(f, c, { it.setMultiplex(96) }) == bytes(0x00, 0xA8, 95)
        call(f, c, { it.setClock(2, 9) }) == bytes(0x00, 0xB3, 0x91)
        call(f, c, { it.setPhaseLength(3, 5) }) == bytes(0x00, 0xB1, 0x53)
        call(f, c, { it.setSecondPrecharge(true, 6) }) == bytes(0x00, 0xB6, 6)
        c.writes()[c.writes().size() - 2] == bytes(0x00, 0xD5, 0x62)
        call(f, c, { it.setExternalVsl(true) }) == bytes(0x00, 0xD5, 0x63)
        call(f, c, { it.setPrechargeVoltage(7) }) == bytes(0x00, 0xBC, 7)
        call(f, c, { it.setVcomh(4) }) == bytes(0x00, 0xBE, 4)
        call(f, c, { it.setGrayTable([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15] as int[]) }) ==
                bytes(0x00, 0xB8, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)
        call(f, c, { it.setGrayTable(null) }) == bytes(0x00, 0xB9)
        call(f, c, { it.setVddRegulator(false) }) == bytes(0x00, 0xAB, 0x00)
        call(f, c, { it.setVddRegulator(true) }) == bytes(0x00, 0xAB, 0x01)
        call(f, c, { it.setGpio(3) }) == bytes(0x00, 0xB5, 3)
        call(f, c, { it.setCommandLock(true) }) == bytes(0x00, 0xFD, 0x16)
        call(f, c, { it.setCommandLock(false) }) == bytes(0x00, 0xFD, 0x12)
        call(f, c, { it.setScrollHorizontal(true, 0, 127, 2) }) == bytes(0x00, 0x26, 0, 0, 2, 127, 0, 63, 0)
        call(f, c, { it.setScrollHorizontal(false, 8, 40, 4, 2, 30) }) == bytes(0x00, 0x27, 0, 8, 4, 40, 2, 30, 0)
        call(f, c, { it.scrollStart() }) == bytes(0x00, 0x2F)
        call(f, c, { it.sendCommand(0x84, 0x85) }) == bytes(0x00, 0x84, 0x85)
    }

    private static byte[] call(SSD1327Full f, MockConnection c, Closure<?> action) {
        action.call(f)
        last(c)
    }

    def "validation"() {
        given:
        def f = new SSD1327Full(new MockConnection())

        when:
        action.call(f)

        then:
        thrown(IllegalArgumentException)

        where:
        action << [
            { SSD1327Full it -> it.setAllOn(3) },
            { SSD1327Full it -> it.setMultiplex(8) },
            { SSD1327Full it -> it.setClock(17, 0) },
            { SSD1327Full it -> it.setPhaseLength(0, 1) },
            { SSD1327Full it -> it.setSecondPrecharge(true, 16) },
            { SSD1327Full it -> it.setPrechargeVoltage(9) },
            { SSD1327Full it -> it.setVcomh(8) },
            { SSD1327Full it -> it.setGpio(4) },
            { SSD1327Full it -> it.setScrollHorizontal(true, 0, 1, 8) },
            { SSD1327Full it -> it.setGrayTable([1, 2, 3] as int[]) },
            { SSD1327Full it -> it.setGrayTable(new int[15]) },
            { SSD1327Full it -> it.setGrayTable([50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64] as int[]) },
        ]
    }

    def "scroll stop and sleep"() {
        given:
        def c = new MockConnection()
        def f = new SSD1327Full(c)
        int n0 = c.writes().size()

        when:
        f.scrollStop()

        then:
        c.writes()[n0] == bytes(0x00, 0x2E)
        c.writes()[n0 + 1] == WINDOW
        payload(c.writes().subList(n0 + 2, c.writes().size())).size() == 8192

        when:
        f.sleep()

        then:
        c.writes()[c.writes().size() - 2] == bytes(0x00, 0xAE)
        last(c) == bytes(0x00, 0xAB, 0x00)

        when:
        f.wake()

        then:
        c.writes()[c.writes().size() - 2] == bytes(0x00, 0xAB, 0x01)
        last(c) == bytes(0x00, 0xAF)

        when:
        f.sleep(false)
        f.wake()

        then:
        c.writes()[c.writes().size() - 2] == bytes(0x00, 0xAE)
        last(c) == bytes(0x00, 0xAF)
    }

    def "spi"() {
        given:
        def dc = new MockDisplayConnection()

        when:
        def lcd = new SSD1327SpiMinimal(dc)
        def cmds = dc.commands()
        int total = 0
        dc.events().each { String e -> if (e.startsWith('data:')) total += (e.length() - 5).intdiv(2) }

        then:
        dc.events()[0] == 'reset'
        (0..<cmds.size()).every { dc.commandData(it).length == 0 }
        (0..<25).every { SETUP[it + 1] == (byte) cmds[it] }
        cmds.subList(25, 31) == [0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F]
        cmds[cmds.size() - 1] == 0xAF
        total == 8192

        when:
        lcd.setPixel(0, 0, 4)
        int n = dc.events().size()
        lcd.show()
        def shown = dc.events().subList(n, dc.events().size())

        then:
        shown[6].startsWith('data:04')
        shown[6].length() - 5 == 128 * 2

        when:
        def dc2 = new MockDisplayConnection()
        def sf = new SSD1327SpiFull(dc2)
        int m = dc2.commands().size()
        sf.setScrollHorizontal(true, 0, 127, 0)

        then:
        dc2.commands().subList(m, dc2.commands().size()) == [0x26, 0, 0, 0, 127, 0, 63, 0]
    }
}
