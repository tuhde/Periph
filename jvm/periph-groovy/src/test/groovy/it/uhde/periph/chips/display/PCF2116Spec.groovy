package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class PCF2116Spec extends Specification {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length]
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i]
        out
    }

    private static byte[] i(int instruction) {
        b(0x00, instruction)
    }

    private static byte[] last(MockConnection c) {
        def w = c.writes()
        w[w.size() - 1]
    }

    private static byte[] prev(MockConnection c, int back) {
        def w = c.writes()
        w[w.size() - 1 - back]
    }

    private static final int[] HEART = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00] as int[]

    def "init sends function set, display control, clear and entry mode"() {
        when:
        def c = new MockConnection()
        new PCF2116Minimal(c)

        then:
        c.writes().size() == 4
        c.writes()[0] == i(0x28)
        c.writes()[1] == i(0x0C)
        c.writes()[2] == i(0x01)
        c.writes()[3] == i(0x06)
        PCF2116Minimal.COLUMNS == 24
        PCF2116Minimal.ROWS == 2
    }

    def "minimal text and cursor operations"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Minimal(c)

        when:
        lcd.clear()
        then:
        last(c) == i(0x01)

        when:
        lcd.home()
        then:
        last(c) == i(0x02)

        when:
        lcd.setCursor(5, 0)
        then:
        last(c) == i(0x85)

        when:
        lcd.setCursor(5, 1)
        then:
        last(c) == i(0xC5)

        when:
        int n = c.writes().size()
        lcd.setCursor(24, 0)
        lcd.setCursor(0, 2)
        lcd.setCursor(-1, 0)
        then:
        c.writes().size() == n

        when:
        lcd.write('Hi')
        then:
        last(c) == b(0x40, 0x48, 0x69)

        when:
        lcd.write('aé~\u007f')
        then:
        last(c) == b(0x40, 0x61, 0x3F, 0x7E, 0x3F)

        when:
        n = c.writes().size()
        lcd.write('')
        then:
        c.writes().size() == n

        when:
        lcd.writeChar(0x1FF)
        then:
        last(c) == b(0x40, 0xFF)

        when:
        lcd.printAt(2, 1, 'X')
        then:
        prev(c, 1) == i(0xC2)
        last(c) == b(0x40, 0x58)
    }

    def "layouts select the function set and the line geometry"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)

        expect:
        c.writes()[0] == i(0x28)
        lcd.lines() == 2
        lcd.columns() == 24

        when:
        lcd.configure(layout, false)

        then:
        last(c) == i(func)
        lcd.lines() == lines
        lcd.columns() == cols

        where:
        layout                     | func | lines | cols
        PCF2116Full.LAYOUT_1X24    | 0x20 | 1     | 24
        PCF2116Full.LAYOUT_2X12    | 0x20 | 2     | 12
        PCF2116Full.LAYOUT_2X24    | 0x28 | 2     | 24
        PCF2116Full.LAYOUT_4X12    | 0x2C | 4     | 12
    }

    def "generator bit, invalid layout and layout at construction"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)

        when:
        lcd.configure(PCF2116Full.LAYOUT_2X24, true)
        then:
        last(c) == i(0x2A)

        when:
        int n = c.writes().size()
        lcd.configure(7, false)
        then:
        thrown(IllegalArgumentException)
        c.writes().size() == n

        when:
        def c4 = new MockConnection()
        new PCF2116Full(c4, PCF2116Full.LAYOUT_4X12, true)
        then:
        c4.writes()[0] == i(0x2E)
    }

    def "cursor addressing follows the line start addresses"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)
        lcd.configure(PCF2116Full.LAYOUT_4X12, false)

        when:
        lcd.setCursor(3, row)
        then:
        last(c) == i(0x80 | (base + 3))

        where:
        row | base
        0   | 0x00
        1   | 0x20
        2   | 0x40
        3   | 0x60
    }

    def "out-of-range cursor and one-line layout"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)
        lcd.configure(PCF2116Full.LAYOUT_4X12, false)

        when:
        int n = c.writes().size()
        lcd.setCursor(12, 0)
        lcd.setCursor(0, 4)
        then:
        c.writes().size() == n

        when:
        lcd.configure(PCF2116Full.LAYOUT_1X24, false)
        lcd.setCursor(23, 0)
        then:
        last(c) == i(0x80 | 23)
    }

    def "display control keeps its state across calls"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)

        when:
        lcd.display(false)
        then:
        last(c) == i(0x08)

        when:
        lcd.display(true)
        then:
        last(c) == i(0x0C)

        when:
        lcd.cursor(true, true)
        then:
        last(c) == i(0x0F)

        when:
        lcd.cursor(true, false)
        then:
        last(c) == i(0x0E)

        when:
        lcd.display(false)
        then:
        last(c) == i(0x0A)

        when:
        lcd.cursor(false)
        lcd.display(true)
        then:
        last(c) == i(0x0C)
    }

    def "entry mode and shifts"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)

        when:
        lcd.setEntryMode(true, false)
        then:
        last(c) == i(0x06)

        when:
        lcd.setEntryMode(false, true)
        then:
        last(c) == i(0x05)

        when:
        lcd.shiftDisplay(true)
        then:
        last(c) == i(0x1C)

        when:
        lcd.shiftDisplay(false)
        then:
        last(c) == i(0x18)

        when:
        lcd.shiftCursor(true)
        then:
        last(c) == i(0x14)

        when:
        lcd.shiftCursor(false)
        then:
        last(c) == i(0x10)
    }

    def "createChar addresses CGRAM and restores DDRAM"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)

        when:
        lcd.createChar(2, HEART)
        then:
        prev(c, 2) == i(0x40 | 16)
        prev(c, 1) == b(0x40, 0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00)
        last(c) == i(0x80)

        when:
        lcd.createChar(9, [0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF] as int[])
        byte[] high = prev(c, 1)
        then:
        prev(c, 2) == i(0x40)
        high.length == 81
        high[0] == (byte) 0x40
        (0..7).every { high[1 + 16 + it] == (byte) HEART[it] && high[high.length - 8 + it] == (byte) 0x1F }

        when:
        int n = c.writes().size()
        lcd.createChar(16, HEART)
        then:
        thrown(IllegalArgumentException)
        c.writes().size() == n

        when:
        lcd.createChar(0, new int[7])
        then:
        thrown(IllegalArgumentException)
    }

    def "writeChars sends raw codes"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)

        when:
        lcd.writeChars(b(1, 2, 3))
        then:
        last(c) == b(0x40, 1, 2, 3)
    }

    def "resetByInstruction and readBusy"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2116Full(c)
        int start = c.writes().size()

        when:
        lcd.resetByInstruction()
        def w = c.writes()
        then:
        w.size() == start + 7
        w[start] == i(0x30)
        w[start + 1] == i(0x30)
        w[start + 2] == i(0x30)
        w[start + 3] == i(0x28)
        w[start + 4] == i(0x0C)
        w[start + 5] == i(0x01)
        w[start + 6] == i(0x06)

        when:
        c.queueRead(b(0x85))
        def s = lcd.readBusy()
        then:
        s.busy
        s.address == 5
        last(c) == b(0x20)

        when:
        c.queueRead(b(0x13))
        s = lcd.readBusy()
        then:
        !s.busy
        s.address == 0x13
    }
}
