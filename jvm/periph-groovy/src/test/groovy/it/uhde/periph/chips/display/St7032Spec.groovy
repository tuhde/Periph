package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnectionMock
import spock.lang.Specification

class St7032Spec extends Specification {

    private static final String TAIL = ' d200 I38 u30 I0C u30 I01 d2 I06 u30'

    /** R reset, I<hh> instruction, D<hh> data, d<ms> and u<us> delays; clears the log. */
    private static String trace(CharLcdConnectionMock m) {
        def out = m.events().collect { String e ->
            if (e == 'reset') return 'R'
            if (e.startsWith('I ') || e.startsWith('D ')) return e.replace(' ', '')
            if (e.startsWith('ms ')) return 'd' + e.substring(3)
            if (e.startsWith('us ')) return 'u' + e.substring(3)
            '?'
        }.join(' ')
        m.events().clear()
        out
    }

    private static St7032Full full(CharLcdConnectionMock m) {
        def lcd = new St7032Full(m)
        m.events().clear()
        lcd
    }

    def "init sequence, presets and argument checks"() {
        given:
        def m = new CharLcdConnectionMock(8, false)

        when:
        def lcd = new St7032Minimal(m)

        then:
        trace(m) == 'R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30' + TAIL
        lcd.columns() == 16
        lcd.rows() == 2

        when:
        new St7032Full(m, 2, 16, St7032Full.SUPPLY_5V, -1)

        then:
        trace(m) == 'R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30' + TAIL

        when:
        def one = new St7032Full(m, 1, 8, St7032Full.SUPPLY_3V3, -1)

        then:
        trace(m) == 'R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30 d200 I30 u30 I0C u30 I01 d2 I06 u30'
        one.columns() == 8
        one.rows() == 1

        when:
        new St7032Full(m, 2, 16, St7032Full.SUPPLY_3V3, 0x2A)

        then:
        trace(m) == 'R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30' + TAIL

        when:
        new St7032Full(new CharLcdConnectionMock(8, false), 3, 16, 0, -1)

        then:
        thrown(IllegalArgumentException)

        when:
        new St7032Full(new CharLcdConnectionMock(8, false), 2, 20, 0, -1)

        then:
        thrown(IllegalArgumentException)

        when:
        def failing = new CharLcdConnectionMock(8, false)
        failing.failWrites()
        new St7032Minimal(failing)

        then:
        thrown(IOException)
    }

    def "text and cursor"() {
        given:
        def m = new CharLcdConnectionMock(8, false)
        def lcd = new St7032Minimal(m)
        trace(m)

        expect:
        lcd.clear(); trace(m) == 'I01 d2'
        lcd.home(); trace(m) == 'I02 d2'
        lcd.setCursor(3, 1); trace(m) == 'IC3 u30'
        lcd.setCursor(16, 0); lcd.setCursor(0, 2); lcd.setCursor(-1, 0); trace(m) == ''
        lcd.write('aäz~'); trace(m) == 'D61 u30 D3F u30 D7A u30 D3F u30'
        lcd.writeChar(0x05); trace(m) == 'D05 u30'
        lcd.printAt(2, 1, 'x'); trace(m) == 'IC2 u30 D78 u30'
    }

    def "control and extension table instructions"() {
        given:
        def m = new CharLcdConnectionMock(8, false)
        def lcd = full(m)

        expect:
        lcd.display(false); trace(m) == 'I08 u30'
        lcd.display(true); trace(m) == 'I0C u30'
        lcd.cursor(true, true); trace(m) == 'I0E u30 I0F u30'
        lcd.cursor(false, false); trace(m) == 'I0D u30 I0C u30'
        lcd.setEntryMode(false, true); trace(m) == 'I05 u30'
        lcd.shiftCursor(true); lcd.shiftCursor(false); trace(m) == 'I14 u30 I10 u30'
        lcd.shiftDisplay(true); lcd.shiftDisplay(false); trace(m) == 'I1C u30 I18 u30'
        lcd.returnHome(); trace(m) == 'I02 d2'
        lcd.setDdramAddress(0x45); trace(m) == 'IC5 u30'
        lcd.sendCommand(0x1F); lcd.sendCommand(0x02); lcd.sendData(0x41); trace(m) == 'I1F u30 I02 d2 D41 u30'
        lcd.setContrast(0x2D); trace(m) == 'I39 u30 I56 u30 I7D u30 I38 u30'
        lcd.setBooster(false); trace(m) == 'I39 u30 I52 u30 I38 u30'
        lcd.setBooster(true); trace(m) == 'I39 u30 I56 u30 I38 u30'
        lcd.setFollower(true, 3); trace(m) == 'I39 u30 I6B u30 I38 u30'
        lcd.setFollower(false, 7); trace(m) == 'I39 u30 I67 u30 I38 u30'
        lcd.setBias(true); trace(m) == 'I39 u30 I1C u30 I38 u30'
        lcd.setOscFrequency(7); trace(m) == 'I39 u30 I1F u30 I38 u30'
        lcd.setBias(false); trace(m) == 'I39 u30 I17 u30 I38 u30'
        lcd.icon(true); trace(m) == 'I39 u30 I5E u30 I38 u30'
    }

    def "custom characters, icon RAM and double height"() {
        given:
        def m = new CharLcdConnectionMock(8, false)
        def lcd = full(m)
        lcd.setCursor(5, 1)
        trace(m)

        expect:
        lcd.createChar(2, [0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10] as int[])
        trace(m) == 'I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30'
        lcd.writeIcon(3, 0x15); trace(m) == 'I39 u30 I43 u30 D15 u30 I38 u30 IC5 u30'
        lcd.setDoubleHeight(true); trace(m) == 'I34 u30 I80 u30'
        lcd.setCursor(0, 1); trace(m) == ''
        lcd.setContrast(0x28); trace(m).startsWith('I35 u30')
        lcd.setDoubleHeight(false); trace(m) == 'I38 u30 I80 u30'
    }
}
