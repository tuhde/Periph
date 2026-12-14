package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockConnection
import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class ST7565Spec extends Specification {

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length]
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i]
        b
    }

    /** Command bytes (as hex pairs) among the events from index {@code from}. */
    private static String commands(MockDisplayConnection c, int from) {
        c.events().drop(from).findAll { it.startsWith('command:') }.collect { it.substring(8, 10) }.join('')
    }

    private static String sent(MockDisplayConnection c, Closure action) {
        int n = c.events().size()
        action()
        commands(c, n)
    }

    def "initialisation over SPI"() {
        given:
        def c = new MockDisplayConnection()

        when:
        def lcd = new ST7565Minimal(c)
        def all = commands(c, 0)

        then:
        lcd.width() == 128
        lcd.height() == 64
        c.events()[0] == 'reset'
        all.startsWith('aea2a0c840a6a4f8002781162c2e2fb01000')
        all.endsWith('b81000af')
        c.events().count { it == 'data:' + '00' * 132 } == 9
    }

    def "options and validation"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new ST7565Full(c, 128, 64, 4, 7, 3.0d, 0, 6, true, false)

        expect:
        commands(c, 0).startsWith('aea3a1c040a6a4f803208100')
        sent(c) { lcd.show() }.startsWith('b01000')

        when:
        new ST7565Minimal(new MockDisplayConnection(), width, height, offset, bias, ratio as double, contrast, booster, false, true)

        then:
        thrown(IllegalArgumentException)

        where:
        width | height | offset | bias | ratio | contrast | booster
        133   | 64     | 4      | 9    | 6.5   | 22       | 4
        128   | 60     | 4      | 9    | 6.5   | 22       | 4
        128   | 64     | 5      | 9    | 6.5   | 22       | 4
        128   | 64     | 4      | 8    | 6.5   | 22       | 4
        128   | 64     | 4      | 9    | 4.2   | 22       | 4
        128   | 64     | 4      | 9    | 6.5   | 64       | 4
        128   | 64     | 4      | 9    | 6.5   | 22       | 3
    }

    def "I2C initialisation"() {
        given:
        def c = new MockConnection()

        when:
        new ST7567Minimal(c)

        then:
        c.writes()[0] == bytes(0x00, 0xE2)
        c.writes()[1] == bytes(0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32)
        c.writes()[3] == bytes(0x00, 0xB0, 0x10, 0x00)
        c.writes().size() == 3 + 9 * 6 + 1
        c.writes()[c.writes().size() - 1] == bytes(0x00, 0xAF)
    }

    def "drive and mode commands reach the controller"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new ST7565Full(c)

        expect:
        sent(c) { lcd.setContrast(63) } == '813f'
        sent(c) { lcd.setRegulationRatio(5.5d) } == '25'
        sent(c) { lcd.setBias(7) } == 'a3'
        sent(c) { lcd.setBooster(6) } == 'f803'
        sent(c) { lcd.setPower(true, false, true) } == '2d'
        sent(c) { lcd.setDisplay(false) } == 'ae'
        sent(c) { lcd.sleep() } == 'aea5'
        sent(c) { lcd.wake() } == 'a4af'
        sent(c) { lcd.setInvert(true) } == 'a7'
        sent(c) { lcd.setAllOn(true) } == 'a5'
        sent(c) { lcd.setAllOn(false) } == 'a4'
        sent(c) { lcd.setStartLine(40) } == '68'
        sent(c) { lcd.setFlip(true, true) }.startsWith('a1c0b01000')
        sent(c) { lcd.setFlip(false, false) }.startsWith('a0c8b01004')
        sent(c) { lcd.sendCommand(0xE3, 0xE3) } == 'e3e3'
        sent(c) { lcd.showPage(2) } == 'b21004'
        sent(c) { lcd.showPage(8) } == ''
        sent(c) { lcd.writeIcons(new byte[128]) } == 'b81004'
        sent(c) { lcd.refresh() }.startsWith('e2a3a0c868a7a4f80325813f2d')

        when:
        lcd.setContrast(64)

        then:
        thrown(IllegalArgumentException)
    }

    def "drawing and ST7567A methods"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new ST7567SpiFull(c)

        when:
        lcd.drawLine(0, 0, 9, 9, true)
        lcd.blit(4, 16, bytes(0xFF, 0x01), 1)

        then:
        commands(c, 0).startsWith('aea2a0c840a6a4f800248120')
        lcd.getPixel(5, 5) && lcd.getPixel(4, 23) && !lcd.getPixel(5, 17)
        sent(c) { lcd.setNLine(13) } == '850c'
        sent(c) { lcd.setHighPower(true) } == 'ff6bfe'
        sent(c) { lcd.refresh() }.contains('850cff6bfe2f')
        sent(c) { lcd.setHighPower(false) } == 'ff64fe'
        sent(c) { lcd.setNLine(0) } == '84'

        when:
        lcd.setBooster(6)

        then:
        thrown(IllegalArgumentException)
    }
}
