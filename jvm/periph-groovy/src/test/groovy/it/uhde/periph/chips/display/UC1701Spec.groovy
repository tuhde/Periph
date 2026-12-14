package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class UC1701Spec extends Specification {

    /** Command bytes (as hex pairs) among the events from index {@code from}. */
    private static String commands(MockDisplayConnection c, int from) {
        c.events().drop(from).findAll { it.startsWith('command:') }.collect { it.substring(8, 10) }.join('')
    }

    private static String sent(MockDisplayConnection c, Closure action) {
        int n = c.events().size()
        action()
        commands(c, n)
    }

    private static boolean rejected(Closure action) {
        try {
            action()
        } catch (IllegalArgumentException ignored) {
            return true
        }
        false
    }

    def "UC1701 initialisation"() {
        given:
        def c = new MockDisplayConnection()

        when:
        def lcd = new UC1701Minimal(c)
        def all = commands(c, 0)

        then:
        lcd.width() == 102
        lcd.height() == 64
        c.events()[0] == 'reset'
        all.startsWith('aea2a1c040a6a4278110fa902c2e2fb01000')
        all.endsWith('b81000af')

        when:
        lcd.setPixel(101, 63)

        then:
        sent(c) { lcd.show() }.startsWith('b01000')
    }

    def "settings out of range are rejected before any transfer"() {
        given:
        def c = new MockDisplayConnection()

        expect:
        rejected { new UC1701Minimal(c, 102, 64, column, 9, ratio, contrast, true, false) }
        c.events().isEmpty()

        where:
        column | ratio | contrast
        30     | 8     | 16
        31     | 7     | 16
        30     | 7     | 38
        30     | 6     | 49
        30     | 5     | 63
    }

    def "UC1701 full commands"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new UC1701Full(c)

        expect:
        sent(c) { lcd.setContrast(37) } == '8125'
        rejected { lcd.setContrast(38) }
        sent(c) { lcd.setResistorRatio(6) } == '26'
        sent(c) { lcd.setContrast(48) } == '8130'
        rejected { lcd.setResistorRatio(7) }
        rejected { lcd.setResistorRatio(8) }
        sent(c) { lcd.setTempCompensation(-0.05d) } == 'fa10'
        rejected { lcd.setTempCompensation(-0.1d) }
        sent(c) { lcd.sleep() } == 'aea5'
        sent(c) { lcd.wake() } == 'a4af'
        sent(c) { lcd.refresh() }.startsWith('e2a2a1c040a6a4268130fa102f')
    }

    def "NT7534"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new NT7534Full(c)

        expect:
        lcd.width() == 128
        commands(c, 0).startsWith('aea2a0c840a6a42481202c2e2f')
        sent(c) { lcd.setNLine(13) } == '850c'
        sent(c) { lcd.setResistorRatio(5) } == '25'
        sent(c) { lcd.refresh() }.startsWith('e2a2a0c840a6a4258120850c2f')
        sent(c) { lcd.setNLine(0) } == '84'
        rejected { lcd.setNLine(33) }
    }
}
