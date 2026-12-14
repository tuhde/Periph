package it.uhde.periph.chips.display

import it.uhde.periph.connection.CharLcdConnectionMock
import spock.lang.Specification

class Hd44780Spec extends Specification {

    private static String writes(CharLcdConnectionMock m) {
        def out = m.events().findAll { it.startsWith('I ') || it.startsWith('D ') }
                .collect { it.replace(' ', '') }.join(' ')
        m.events().clear()
        out
    }

    private static Hd44780Full full(CharLcdConnectionMock m, int columns = 16, int rows = 2, String rom = 'A00',
                                    boolean tall = false) {
        def lcd = new Hd44780Full(m, columns, rows, rom, tall)
        m.events().clear()
        lcd
    }

    def "init sequence, geometry checks and bus errors"() {
        given:
        def m = new CharLcdConnectionMock()

        when:
        new Hd44780Minimal(m)

        then:
        m.events() == ['reset', 'backlight true', 'I 28', 'us 100', 'I 08', 'us 100', 'I 01', 'ms 10',
                       'I 06', 'us 100', 'I 0C', 'us 100']

        when:
        def wide = new CharLcdConnectionMock(8, false)
        new Hd44780Full(wide, 16, 1, 'A00', true)

        then:
        wide.events()[2] == 'I 34'

        when:
        new Hd44780Minimal(new CharLcdConnectionMock(), 16, 3)

        then:
        thrown(IllegalArgumentException)

        when:
        def failing = new CharLcdConnectionMock()
        failing.failWrites()
        new Hd44780Minimal(failing)

        then:
        thrown(IOException)
    }

    def "cursor positions and character sets"() {
        given:
        def m = new CharLcdConnectionMock()
        def lcd = full(m, 20, 4)

        expect:
        (0..3).collect { row -> lcd.setCursor(2, row); writes(m) } == ['I82', 'IC2', 'I96', 'ID6']

        when:
        lcd.setCursor(20, 0)

        then:
        writes(m) == ''

        when:
        lcd.write('A\\~¥→°Ω█é\n')
        lcd.writeChar(0xF4)

        then:
        writes(m) == 'D41 D3F D3F D5C D7E DDF DF4 DFF D3F D0A DF4'

        when:
        full(m, 16, 2, 'A02').write('\\~⌂↑Ωμé€')

        then:
        writes(m) == 'D5C D7E D7F D18 D9A DB5 DE9 D3F'
    }

    def "display control, entry mode, shifts and raw access"() {
        given:
        def m = new CharLcdConnectionMock()
        def lcd = full(m)

        when:
        lcd.clear()
        lcd.home()
        lcd.display(false)
        lcd.cursor(true, true)
        lcd.display(true)
        lcd.cursor(false)
        lcd.setEntryMode(true, true)
        lcd.shiftCursor(true)
        lcd.shiftCursor(false)
        lcd.shiftDisplay(true)
        lcd.shiftDisplay(false)
        lcd.sendCommand(0x80)
        lcd.sendData(0x41)

        then:
        writes(m) == 'I01 I02 I08 I0B I0F I0C I07 I14 I10 I1C I18 I80 D41'

        when:
        lcd.backlight(false)

        then:
        m.events() == ['backlight false']
    }

    def "create_char restores the address and follows the entry direction"() {
        given:
        def m = new CharLcdConnectionMock()
        def lcd = full(m)
        int[] ramp = [1, 2, 3, 4, 5, 6, 7, 8] as int[]
        lcd.printAt(3, 1, 'ab')
        writes(m)

        when:
        lcd.createChar(2, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF] as int[])

        then:
        writes(m) == 'I50 D00 D0A D1F D1F D0E D04 D00 D1F IC5'

        when:
        lcd.setDdramAddress(0x05)
        lcd.setEntryMode(false, false)
        lcd.writeChar(32)
        writes(m)
        lcd.createChar(1, ramp)

        then:
        writes(m) == 'I4F D08 D07 D06 D05 D04 D03 D02 D01 I84'

        when:
        lcd.createChar(8, ramp)

        then:
        thrown(IllegalArgumentException)

        when:
        def tall = full(m, 16, 1, 'A00', true)
        tall.createChar(3, (1..10) as int[])

        then:
        writes(m) == 'I70 D01 D02 D03 D04 D05 D06 D07 D08 D09 D0A I80'
    }
}
