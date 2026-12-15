package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class PCF2119Spec extends Specification {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length]
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i]
        out
    }

    private static byte[] i(int instruction) {
        b(0x00, instruction)
    }

    private static List<byte[]> ins(int... x) {
        x.collect { i(it) }
    }

    private static List<byte[]> ext(int... x) {
        ins(0x35) + ins(x) + ins(0x34)
    }

    private static byte[] data(int first, int n, int fill) {
        byte[] d = new byte[n + 1]
        Arrays.fill(d, (byte) fill)
        d[0] = (byte) first
        d
    }

    private static byte[] last(MockConnection c) {
        def w = c.writes()
        w[w.size() - 1]
    }

    private static final int[] HEART = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00] as int[]

    def "init sends the extended-table setup, CGRAM zeroing, clear, entry mode and display on"() {
        when:
        def c = new MockConnection()
        def lcd = new PCF2119Minimal(c)
        def want = ins(0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40)
        want << data(0x40, 96, 0)
        want << data(0x40, 32, 0)
        want.addAll(ins(0x01, 0x06, 0x0C))

        then:
        c.writes().size() == want.size()
        (0..<want.size()).every { c.writes()[it] == want[it] }
        PCF2119Minimal.ROWS == 2
        lcd.columns() == 16
        lcd.rows() == 2
    }

    def "minimal text and cursor operations"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2119Minimal(c)

        when:
        lcd.clear()
        then:
        last(c) == i(0x01)

        when:
        lcd.home()
        then:
        last(c) == i(0x02)

        when:
        lcd.setCursor(5, 1)
        then:
        last(c) == i(0xC5)

        when:
        int n = c.writes().size()
        lcd.setCursor(16, 0)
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
        lcd.writeChar(0x1FF)
        then:
        last(c) == b(0x40, 0xFF)

        when:
        lcd.printAt(2, 1, 'X')
        def w = c.writes()
        then:
        w[w.size() - 2] == i(0xC2)
        last(c) == b(0x40, 0x58)
    }

    def "vlcd code in the extended table"() {
        when:
        def c = new MockConnection()
        new PCF2119Minimal(c, 2119, 'A', volts as double)

        then:
        c.writes()[9] == i(0x80 | code)

        where:
        volts | code
        5.0   | 40
        2.2   | 5
        6.5   | 58
    }

    def "invalid constructor arguments are rejected"() {
        when:
        def bus = new MockConnection()
        new PCF2119Minimal(bus, variant, cs, v as double)

        then:
        thrown(IllegalArgumentException)

        where:
        variant | cs  | v
        2119    | 'A' | 2.0
        2119    | 'A' | 7.0
        2119    | 'W' | 0.0
        2113    | 'R' | 0.0
        2116    | 'A' | 0.0
    }

    def "set E offsets ASCII and set R replaces Clear display"() {
        when:
        def c3 = new MockConnection()
        def l3 = new PCF2119Minimal(c3, 2113, 'e', 0d)
        l3.write('A~ ')

        then:
        l3.columns() == 12
        last(c3) == b(0x40, 0xC1, 0xFE, 0xA0)

        when:
        def c4 = new MockConnection()
        def l4 = new PCF2119Minimal(c4, 2119, 'R', 0d)

        then:
        !c4.writes().any { it == i(0x01) }
        c4.writes().any { it == data(0x40, 80, 0xA0) }

        when:
        c4.writes().clear()
        l4.clear()
        def want = ins(0x06, 0x80)
        want << data(0x40, 80, 0xA0)
        want.addAll(ins(0x02, 0x06))

        then:
        c4.writes().size() == want.size()
        (0..<want.size()).every { c4.writes()[it] == want[it] }
    }

    def "layouts select the function set and the line geometry"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2119Full(c)

        when:
        lcd.configure(layout)

        then:
        last(c) == i(func)
        lcd.rows() == rows
        lcd.columns() == cols

        where:
        layout                           | func | rows | cols
        PCF2119Full.LAYOUT_1_LINE        | 0x30 | 1    | 32
        PCF2119Full.LAYOUT_1_LINE_MUX9   | 0x36 | 1    | 16
        PCF2119Full.LAYOUT_2_LINES       | 0x34 | 2    | 16
    }

    def "invalid layout sends nothing and display control bytes"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2119Full(c)

        when:
        int n = c.writes().size()
        lcd.configure(7)
        then:
        thrown(IllegalArgumentException)
        c.writes().size() == n

        when:
        lcd.display(false)
        then:
        last(c) == i(0x08)

        when:
        lcd.display(true)
        lcd.cursor(true, true)
        then:
        last(c) == i(0x0F)

        when:
        lcd.cursor(false, false)
        then:
        last(c) == i(0x0C)

        when:
        lcd.setEntryMode(false, true)
        then:
        last(c) == i(0x05)

        when:
        lcd.setEntryMode(true, false)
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

    def "extended table instructions"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2119Full(c)
        c.writes().clear()

        when:
        lcd.setVlcd(5.0d)
        then:
        c.writes() == ext(0x80 | 40)

        when:
        c.writes().clear()
        lcd.setVlcd(0d)
        then:
        c.writes() == ext(0x80)

        when:
        c.writes().clear()
        lcd.setIconVlcd(4.0d)
        then:
        c.writes() == ext(0xC0 | 27)

        when:
        c.writes().clear()
        lcd.setVoltageMultiplier(3)
        then:
        c.writes() == ext(0x41)

        when:
        c.writes().clear()
        lcd.setTemperatureCoefficient(1)
        then:
        c.writes() == ext(0x12)

        when:
        c.writes().clear()
        lcd.setOrientation(true, true)
        then:
        c.writes() == ext(0x07)

        when:
        lcd.setOrientation(false, false)
        c.writes().clear()
        lcd.setScreen(true)
        then:
        c.writes() == ext(0x03)

        when:
        lcd.setVlcd(7.0d)
        then:
        thrown(IllegalArgumentException)

        when:
        lcd.setVoltageMultiplier(5)
        then:
        thrown(IllegalArgumentException)

        when:
        lcd.setTemperatureCoefficient(4)
        then:
        thrown(IllegalArgumentException)
    }

    def "custom characters and icons"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2119Full(c)
        lcd.setCursor(3, 1)
        c.writes().clear()

        when:
        lcd.createChar(2, HEART)
        then:
        c.writes() == ins(0x80, 0x40 | 16) + [b(0x40, 0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00)] + ins(0xC3)

        when:
        lcd.createChar(16, HEART)
        then:
        thrown(IllegalArgumentException)

        when:
        lcd.setCursor(0, 0)
        c.writes().clear()
        lcd.setIcon(7, true, false)
        then:
        c.writes() == ins(0x80, 0x41) + [b(0x40, 0x04)] + ins(0x80)

        when:
        c.writes().clear()
        lcd.setIcon(9, true, false)
        then:
        c.writes()[2] == b(0x40, 0x05)

        when:
        lcd.setIcon(160, true, false)
        then:
        thrown(IllegalArgumentException)

        when:
        c.writes().clear()
        lcd.setIconMode(false, true, false)
        then:
        c.writes().subList(0, 3) == ext(0x0A)
        c.writes()[5].length == 33

        when:
        c.writes().clear()
        lcd.setIconMode(false, false, false)
        lcd.clearIcons()
        def w = c.writes()
        then:
        w[w.size() - 2] == data(0x40, 32, 0)

        when:
        c.writes().clear()
        lcd.writeChars(b(1, 2, 3))
        then:
        last(c) == b(0x40, 1, 2, 3)
    }

    def "reset by instruction and busy flag"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF2119Full(c, 2119, 'A', 5.0d)
        lcd.setVoltageMultiplier(3)
        lcd.configure(PCF2119Full.LAYOUT_1_LINE)
        c.writes().clear()

        when:
        lcd.resetByInstruction()
        then:
        c.writes().subList(0, 12) == ins(0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41, 0x80 | 40, 0xC0, 0x30)

        when:
        c.setRegister(0x00, 0x85)
        def s = lcd.readBusy()
        then:
        s.busy
        s.address == 5

        when:
        c.setRegister(0x00, 0x13)
        s = lcd.readBusy()
        then:
        !s.busy
        s.address == 0x13
    }
}
