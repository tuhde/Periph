package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class PCF8566Spec extends Specification {

    private static byte[] b(int... v) {
        byte[] out = new byte[v.length]
        for (int i = 0; i < v.length; i++) out[i] = (byte) v[i]
        out
    }

    private static byte[] zeros(int first, int n) {
        byte[] out = new byte[1 + n]
        out[0] = (byte) first
        out
    }

    private static byte[] last(MockConnection c) {
        def w = c.writes()
        w[w.size() - 1]
    }

    def "init sends mode set and clears the RAM in one transaction"() {
        when:
        def c = new MockConnection()
        new PCF8566Minimal(c)

        then:
        c.writes().size() == 1
        c.writes()[0] == ([0xC8, 0x00] + [0] * 12) as byte[]
    }

    def "minimal clear, raw writes and digits"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8566Minimal(c)

        when:
        lcd.clear()
        then:
        last(c) == zeros(0x00, 12)

        when:
        lcd.writeRaw(5, b(0xAB, 0xCD))
        then:
        last(c) == b(0x05, 0xAB, 0xCD)

        when:
        lcd.writeRaw(23, b(0x01))
        then:
        last(c) == b(0x17, 0x01)

        when:
        int n = c.writes().size()
        lcd.writeRaw(3, new byte[0])
        then:
        c.writes().size() == n

        when:
        lcd.setDigit7seg(3, PCF8566Minimal.SEVEN_SEG[7])
        then:
        last(c) == b(0x06, 0xE0)

        when:
        lcd.setDigit7seg(11, PCF8566Minimal.SEVEN_SEG[8] | PCF8566Minimal.SEG_DP)
        then:
        last(c) == b(0x16, 0xFF)
    }

    def "minimal rejects out-of-range arguments"() {
        given:
        def lcd = new PCF8566Minimal(new MockConnection())

        when:
        lcd.writeRaw(24, b(1))
        then:
        thrown(IllegalArgumentException)

        when:
        lcd.setDigit7seg(12, 0)
        then:
        thrown(IllegalArgumentException)
    }

    def "set_mode #backplanes backplanes, bias #bias"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8566Full(c)

        when:
        lcd.setMode(backplanes, bias)
        then:
        last(c) == b(mode)
        lcd.columnsPerByte() == cpb

        when:
        lcd.clear()
        then:
        last(c) == zeros(0x00, clearBytes)

        where:
        backplanes | bias                 | mode | cpb | clearBytes
        1          | PCF8566Full.BIAS_1_2 | 0x4D | 8   | 3
        2          | PCF8566Full.BIAS_1_3 | 0x4A | 4   | 6
        3          | PCF8566Full.BIAS_1_3 | 0x4B | 3   | 8
        4          | PCF8566Full.BIAS_1_3 | 0x48 | 2   | 12
    }

    def "enable, disable and power saving keep the other mode bits"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8566Full(c)

        when:
        lcd.disable()
        then:
        last(c) == b(0x40)

        when:
        lcd.enable()
        then:
        last(c) == b(0x48)

        when:
        lcd.setPowerSaving(true)
        then:
        last(c) == b(0x58)

        when:
        lcd.setMode(2, PCF8566Full.BIAS_1_2)
        then:
        last(c) == b(0x5E)

        when:
        lcd.disable()
        then:
        last(c) == b(0x56)

        when:
        lcd.enable()
        lcd.setPowerSaving(false)
        then:
        last(c) == b(0x4E)
    }

    def "blink, bank and device select"() {
        given:
        def c = new MockConnection()
        def lcd = new PCF8566Full(c)

        when:
        lcd.setBlink(PCF8566Full.BLINK_1_HZ)
        then:
        last(c) == b(0x72)

        when:
        lcd.setBlink(PCF8566Full.BLINK_0_5_HZ, true)
        then:
        last(c) == b(0x77)

        when:
        lcd.setBank(1, 0)
        then:
        last(c) == b(0x7A)

        when:
        lcd.setBank(0, 1)
        then:
        last(c) == b(0x79)

        when:
        lcd.deviceSelect(5)
        then:
        last(c) == b(0x65)
    }

    def "full rejects out-of-range arguments"() {
        given:
        def lcd = new PCF8566Full(new MockConnection())

        when:
        call(lcd)
        then:
        thrown(IllegalArgumentException)

        where:
        call << [
            { PCF8566Full l -> l.setMode(5) },
            { PCF8566Full l -> l.setMode(4, 2) },
            { PCF8566Full l -> l.setBlink(4) },
            { PCF8566Full l -> l.setBank(2, 0) },
            { PCF8566Full l -> l.deviceSelect(8) },
        ]
    }
}
