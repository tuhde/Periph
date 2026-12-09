package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class SSD1675ASpec extends Specification {

    MockDisplayConnection mock = new MockDisplayConnection()

    // commands from index `from` as "cc:bytes cc:bytes"
    private String trace(int from) {
        (from..<mock.commands().size()).collect { i ->
            String.format('%02X:', mock.commands()[i]) +
                mock.commandData(i).collect { String.format('%02X', it & 0xFF) }.join('')
        }.join(' ')
    }

    private String since(Closure action) {
        int n = mock.commands().size()
        action()
        trace(n)
    }

    private SSD1675AFull driver(int w, int h) { new SSD1675AFull(mock, w, h, 30000L) }

    static final String OTP = '1A:1900 22:90 20: 22:C7 20:'

    def "init sequence at the default size"() {
        when:
        new SSD1675AMinimal(mock)

        then:
        trace(0) == '12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 4E:00 4F:0000'
        mock.events().take(3) == ['delay:10', 'reset', 'waitBusy:true:30000']
        (0..<mock.commands().size()).every { mock.commandHeld(it) }
    }

    def "a partial byte width uses the ceiling stride"() {
        when:
        driver(122, 250)

        then:
        trace(0).contains('44:000F 45:0000F900')
    }

    def "invalid sizes are rejected"() {
        when:
        driver(w, h)

        then:
        thrown(IllegalArgumentException)

        where:
        w   | h
        0   | 296
        161 | 296
        160 | 15
        160 | 297
    }

    def "a BUSY timeout during initialisation fails"() {
        given:
        mock.setReady(false)

        when:
        driver(16, 16)

        then:
        thrown(IOException)
    }

    def "show writes both planes and updates"() {
        given:
        def d = driver(16, 16)
        d.setPixel(0, 0, SSD1675AFull.BLACK)
        d.setPixel(9, 1, SSD1675AFull.RED)
        d.setPixel(16, 0, SSD1675AFull.BLACK)

        expect:
        d.getPixel(0, 0) == SSD1675AFull.BLACK
        d.getPixel(9, 1) == SSD1675AFull.RED
        since { d.show() } == '4E:00 4F:0000 24:7FFFFFBF' + 'FF' * 28 + ' 4E:00 4F:0000 26:00000040' + '00' * 28 + ' ' + OTP
        since { d.refresh() } == OTP
    }

    def "show region uses a byte aligned window"() {
        given:
        def d = driver(32, 16)
        d.setPixel(8, 1, SSD1675AFull.BLACK)

        expect:
        since { d.showRegion(9, 1, 3, 2) } ==
            '44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000F00 ' + OTP

        when:
        d.showRegion(32, 0, 8, 1)

        then:
        thrown(IllegalArgumentException)
    }

    def "flip mirrors addresses and bits"() {
        given:
        def d = driver(16, 16)

        expect:
        since { d.setFlip(true, true) } == '11:00 44:0100 45:0F000000 4E:01 4F:0F00'

        when:
        d.setPixel(0, 0, SSD1675AFull.BLACK)

        then:
        since { d.show() }.contains('24:FE' + 'FF' * 31)
        d.getPixel(0, 0) == SSD1675AFull.BLACK
    }

    def "sleep and wake"() {
        given:
        def d = driver(16, 16)

        expect:
        since { d.sleep(true) } == '10:01'
        since { d.sleep(false) } == '10:03'

        when:
        d.show()
        d.wake()

        then:
        mock.events().count('reset') == 3
    }

    def "settings encode their registers"() {
        given:
        def d = driver(16, 16)

        expect:
        since { action(d) } == expected

        where:
        action                                          | expected
        ({ it.setGateScan(true, false, true) })           | '01:0F0005 0F:0000'
        ({ it.setGateScan(false, false, false, 5) })      | '01:0F0000 0F:0500'
        ({ it.setGateVoltage(21) })                       | '03:19'
        ({ it.setGateVoltage(10) })                       | '03:03'
        ({ it.setGateVoltage(30) })                       | '03:19'
        ({ it.setSourceVoltage(15, 5, -15) })             | '04:41A832'
        ({ it.setSourceVoltage(18, 2.4, -18) })           | '04:508E3E'
        ({ it.setSourceVoltage(9, 8.8, -9) })             | '04:23CE1A'
        ({ it.setSourceVoltage(8.95, 8.85, -9) })         | '04:23CE1A'
        ({ it.setVcom(-0.2) })                            | '2C:08'
        ({ it.setVcom(-1) })                              | '2C:28'
        ({ it.setVcom(-3) })                              | '2C:78'
        ({ it.setBorder(0xC0) })                          | '3C:C0'
        ({ it.setSoftStart(1, 2, 3, 4) })                 | '0C:01020304'
        ({ it.setFrameTiming(48, 10) })                   | '3A:30 3B:0A'
        ({ it.sendCommand(0x7F, new byte[0]) })           | '7F:'
    }

    def "temperature and waveform selection"() {
        given:
        def d = driver(16, 16)
        byte[] lut = new byte[76]
        int[] tail = [0x17, 0x41, 0xAC, 0x32, 0x1B, 0x07]
        tail.eachWithIndex { v, i -> lut[70 + i] = (byte) v }

        expect:
        since { d.setTemperature(-25) } == ''
        since { d.refresh() } == '1A:E700 22:90 20: 22:C7 20:'

        when:
        d.setTemperature(0.5)

        then:
        since { d.refresh() } == '1A:0080 22:90 20: 22:C7 20:'

        when:
        d.setTemperature(25)
        d.useExternalSensor(true)

        then:
        since { d.refresh() } == '22:B0 20: 22:C7 20:'

        when:
        d.useExternalSensor(false)

        then:
        since { d.writeLut(Arrays.copyOf(lut, 70)) } == '32:' + '00' * 70
        since { d.refresh() } == '22:C7 20:'
        since { d.writeLut(lut) } == '32:' + '00' * 70 + ' 03:17 04:41AC32 3A:1B 3B:07'
        since { d.wake() }.contains('32:' + '00' * 70)

        when:
        d.useOtpWaveform()

        then:
        since { d.refresh() } == OTP

        when:
        d.writeLut(new byte[100])

        then:
        thrown(IllegalArgumentException)
    }

    def "drawing and a BUSY timeout"() {
        given:
        def d = driver(16, 16)

        when:
        d.drawRect(1, 1, 4, 4, SSD1675AFull.BLACK, false)
        d.drawLine(8, 0, 15, 7, SSD1675AFull.RED)
        d.blit(0, 6, [(byte) 0xA0] as byte[], 4, 1, SSD1675AFull.BLACK)

        then:
        d.getPixel(1, 1) == SSD1675AFull.BLACK
        d.getPixel(2, 2) == SSD1675AFull.WHITE
        d.getPixel(11, 3) == SSD1675AFull.RED
        d.getPixel(2, 6) == SSD1675AFull.BLACK

        when:
        mock.setReady(false)
        d.waitBusy(5)

        then:
        thrown(IOException)
    }
}
