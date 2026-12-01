package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class BU9796Spec extends Specification {

    def setupSpec() {
        BU9796Minimal.waitPercent = 0
    }

    private static List<List<Integer>> writes(MockConnection c) {
        return c.writes().collect { w -> w.collect { (it as int) & 0xFF } }
    }

    private static List<Integer> last(MockConnection c) {
        return writes(c).last()
    }

    private static List<Integer> zeros(List<Integer> head, int n) {
        return head + [0] * n
    }

    def "constructor runs the start sequence"() {
        given:
        def conn = new MockConnection()

        when:
        new BU9796Minimal(conn)

        then:
        writes(conn) == [zeros([0xF2, 0xE2, 0xC0, 0xFC, 0x00], 15), [0xF5]]
        BU9796Minimal.DEFAULT_ADDRESS == 0x3E
        BU9796Minimal.SEGMENTS == 15
        BU9796Minimal.COMMONS == 8
    }

    def "segments, raw data and clear go through the shadow RAM"() {
        given:
        def conn = new MockConnection()
        def lcd = new BU9796Minimal(conn)

        when:
        lcd.setSegment(3, 5)
        then:
        last(conn) == [0x03, 0x20]

        when:
        lcd.setSegment(3, 0, true)
        then:
        last(conn) == [0x03, 0x21]

        when:
        lcd.setSegment(3, 5, false)
        lcd.setSegment(14, 7, true)
        lcd.update()
        then:
        writes(conn)[-3] == [0x03, 0x01]
        writes(conn)[-2] == [0x0E, 0x80]
        last(conn) == [0x00, 0, 0, 0, 0x01] + [0] * 10 + [0x80]

        when:
        lcd.writeRaw(13, [0xAA, 0x55] as byte[])
        lcd.update()
        then:
        writes(conn)[-2] == [0x0D, 0xAA, 0x55]
        last(conn)[14..15] == [0xAA, 0x55]

        when:
        lcd.clear()
        lcd.update()
        then:
        writes(conn)[-2] == zeros([0x00], 15)
        last(conn) == zeros([0x00], 15)
    }

    def "range checks raise IllegalArgumentException"() {
        given:
        def lcd = new BU9796Full(new MockConnection())

        when:
        call(lcd)

        then:
        thrown(IllegalArgumentException)

        where:
        call << [
            { BU9796Full l -> l.setSegment(15, 0, true) },
            { BU9796Full l -> l.setSegment(0, 8, true) },
            { BU9796Full l -> l.writeRaw(14, [1, 2] as byte[]) },
            { BU9796Full l -> l.writeRaw(15, new byte[0]) },
            { BU9796Full l -> l.setContrast(32) },
            { BU9796Full l -> l.setFrameRate(100) },
            { BU9796Full l -> l.readRegister(3) },
            { BU9796Full l -> l.getPixel(15, 0) },
        ]
    }

    def "display, inversion, contrast, duty and all-pixel commands"() {
        given:
        def conn = new MockConnection()
        def lcd = new BU9796Full(conn)

        when:
        lcd.displayOff()
        lcd.displayOn()
        lcd.setInversion(true)
        lcd.displayOff()
        lcd.setInversion(false)
        lcd.setContrast(0)
        lcd.setContrast(31)
        lcd.setDuty(false)
        lcd.setDuty(true)
        lcd.allPixels(BU9796Full.AllPixels.ON)
        lcd.allPixels(BU9796Full.AllPixels.OFF)
        lcd.allPixels(BU9796Full.AllPixels.NORMAL)

        then:
        writes(conn).drop(2) == [[0xF4], [0xF5], [0xF1], [0xF0], [0xF4], [0xC0], [0xDF],
                                 [0xFD], [0xFC], [0xFA], [0xF9], [0xF8]]
    }

    def "frame rates set DISCTL and the FRSEL bit"() {
        given:
        def conn = new MockConnection()
        def lcd = new BU9796Full(conn)

        when:
        lcd.setFrameRate(hz)

        then:
        last(conn) == wire

        where:
        hz  | wire
        80  | [0xE2, 0xFC]
        71  | [0xE6, 0xFC]
        64  | [0xEA, 0xFC]
        50  | [0xEE, 0xFC]
        233 | [0xE2, 0xFE]
        197 | [0xE6, 0xFE]
        160 | [0xEA, 0xFE]
        122 | [0xEE, 0xFE]
    }

    def "register read, pixel read and software reset"() {
        given:
        def conn = new MockConnection()
        def lcd = new BU9796Full(conn)

        when:
        conn.queueRead([0x4A] as byte[])
        def reg1 = lcd.readRegister(1)
        def sel1 = last(conn)
        conn.queueRead([0xA4] as byte[])
        def reg2 = lcd.readRegister(2)
        def sel2 = last(conn)
        then:
        reg1 == 0x4A && sel1 == [0x8F]
        reg2 == 0xA4 && sel2 == [0x90]

        when:
        lcd.setSegment(7, 2, true)
        def n = conn.writes().size()
        then:
        lcd.getPixel(7, 2)
        !lcd.getPixel(7, 3)
        conn.writes().size() == n

        when:
        lcd.setInversion(true)
        lcd.setFrameRate(122)
        lcd.setDuty(false)
        lcd.softwareReset()
        lcd.displayOn()
        lcd.setDuty(false)
        then:
        writes(conn)[-3..-1] == [[0xF2], [0xF5], [0xFD]]
        lcd.getPixel(7, 2)
    }
}
