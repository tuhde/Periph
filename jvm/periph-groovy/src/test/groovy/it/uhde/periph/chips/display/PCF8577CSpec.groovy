package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class PCF8577CSpec extends Specification {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length]
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i]
        out
    }

    private static byte[] last(MockConnection c) {
        def w = c.writes()
        w[w.size() - 1]
    }

    def "init blanks the display in one transaction"() {
        when:
        def c = new MockConnection()
        new PCF8577CMinimal(c)

        then:
        c.writes().size() == 1
        c.writes()[0] == b(0x00, 0, 0, 0, 0)
        PCF8577CMinimal.I2C_ADDRESS == 0x3A
    }

    def "writeSegments sends the mask little-endian"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CMinimal(c)

        when:
        lcd.writeSegments(mask)

        then:
        last(c) == expected

        where:
        mask        | expected
        (0x80000001 as int) | b(0x00, 0x01, 0x00, 0x00, 0x80)
        0x04030201  | b(0x00, 0x01, 0x02, 0x03, 0x04)
        (0xFFFFFFFF as int) | b(0x00, 0xFF, 0xFF, 0xFF, 0xFF)
        0           | b(0x00, 0x00, 0x00, 0x00, 0x00)
    }

    def "setSegment keeps the other segments from the shadow"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CMinimal(c)

        when:
        lcd.setSegment(1, true)
        lcd.setSegment(32, true)
        lcd.setSegment(9, true)

        then:
        last(c) == b(0x00, 0x01, 0x01, 0, 0x80)

        when:
        lcd.setSegment(1, false)

        then:
        last(c) == b(0x00, 0x00, 0x01, 0, 0x80)

        when:
        lcd.clear()

        then:
        last(c) == b(0x00, 0, 0, 0, 0)
    }

    def "out-of-range arguments are rejected without bus access"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CMinimal(c)
        def n = c.writes().size()

        when:
        call(lcd)

        then:
        thrown(IllegalArgumentException)
        c.writes().size() == n

        where:
        call << [
                { PCF8577CMinimal l -> l.setSegment(0, true) },
                { PCF8577CMinimal l -> l.setSegment(33, true) },
                { PCF8577CMinimal l -> l.writeRaw(new byte[0]) },
                { PCF8577CMinimal l -> l.writeRaw(new byte[5]) }
        ]
    }

    def "writeRaw updates the shadow of bank A"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CMinimal(c)

        when:
        lcd.writeRaw(b(0xAA))

        then:
        last(c) == b(0x00, 0xAA)

        when:
        lcd.setSegment(1, true)

        then:
        last(c) == b(0x00, 0xAB, 0, 0, 0)

        when:
        lcd.writeRaw(b(1, 2, 3, 4))

        then:
        last(c) == b(0x00, 1, 2, 3, 4)
    }

    def "Full banks, show and cascade"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CFull(c)

        when:
        lcd.writeBank(1, 0x0000FF00)

        then:
        last(c) == b(0x01, 0x00, 0xFF, 0x00, 0x00)

        when:
        lcd.writeBank(0, 0x01020304)

        then:
        last(c) == b(0x00, 4, 3, 2, 1)

        when:
        def n = c.writes().size()
        lcd.showBank(1)

        then:
        last(c) == b(0x40)
        c.writes().size() == n + 1

        when:
        lcd.writeBank(0, 0x11)

        then:
        last(c) == b(0x40, 0x11, 0, 0, 0)

        when:
        lcd.writeBank(1, 0x22)
        lcd.setSegment(1, true)

        then:
        last(c) == b(0x41, 0x23, 0, 0, 0)

        when:
        lcd.showBank(0)
        n = c.writes().size()
        lcd.setSubaddress(5)

        then:
        c.writes().size() == n

        when:
        lcd.writeSegments(1)

        then:
        last(c) == b(0x28, 0x01, 0, 0, 0)

        when:
        lcd.showBank(1)

        then:
        last(c) == b(0x68)

        when:
        lcd.setSubaddress(0)
        lcd.showBank(0)
        lcd.outputExpander(0xA5A5A5A5 as int)

        then:
        last(c) == b(0x00, 0xA5, 0xA5, 0xA5, 0xA5)
    }

    def "Full duplex mode"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CFull(c)

        when:
        lcd.setMode(true)

        then:
        last(c) == b(0x80)

        when:
        lcd.writeDuplex(0x04030201, 0x08070605)

        then:
        last(c) == b(0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08)

        when:
        lcd.setSegmentDuplex(1, 2, false)

        then:
        last(c) == b(0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08)

        when:
        lcd.setSegmentDuplex(32, 1, true)

        then:
        last(c) == b(0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x84, 0x08)

        when:
        lcd.writeSegments(0x0F)

        then:
        last(c) == b(0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08)

        when:
        lcd.writeBank(1, 0)

        then:
        last(c) == b(0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0)

        when:
        lcd.setMode(false)

        then:
        last(c) == b(0x00)
    }

    def "Full raw writes keep MODE and BANK"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8577CFull(c)

        when:
        lcd.writeRawAt(0x13, b(1, 2, 3))

        then:
        last(c) == b(0x13, 1, 2, 3)

        when:
        lcd.showBank(1)
        lcd.writeRawAt(0x3F, b(0xFF))

        then:
        last(c) == b(0x7F, 0xFF)

        when:
        lcd.writeRawAt(0x08, new byte[0])

        then:
        last(c) == b(0x48)

        when:
        lcd.writeRawAt(64, b(0))

        then:
        thrown(IllegalArgumentException)
    }
}
