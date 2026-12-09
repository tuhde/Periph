package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class IL3820Spec extends Specification {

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

    private IL3820Full driver(int w, int h) { new IL3820Full(mock, w, h, 30000L) }

    static final String OTP = '1A:1900 22:FF 20:'

    private static String sync(String frame) { '4E:00 4F:0000 24:' + frame }

    def "init sequence at the default size"() {
        when:
        new IL3820Minimal(mock)

        then:
        trace(0) == '01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 4E:00 4F:0000'
        mock.events().take(3) == ['delay:10', 'reset', 'waitBusy:true:30000']
        (0..<mock.commands().size()).every { mock.commandHeld(it) }
    }

    def "a partial byte width uses the ceiling stride"() {
        when:
        driver(128, 296)

        then:
        trace(0).contains('44:000F 45:00002701')
    }

    def "invalid sizes are rejected"() {
        when:
        driver(w, h)

        then:
        thrown(IllegalArgumentException)

        where:
        w   | h
        0   | 320
        241 | 320
        240 | 15
        240 | 321
    }

    def "a BUSY timeout during initialisation fails"() {
        given:
        mock.setReady(false)

        when:
        driver(16, 16)

        then:
        thrown(IOException)
    }

    def "show writes the RAM, updates and syncs the history buffer"() {
        given:
        def d = driver(16, 16)
        d.setPixel(0, 0, IL3820Full.BLACK)
        d.setPixel(9, 1, IL3820Full.BLACK)
        d.setPixel(16, 0, IL3820Full.BLACK)
        String frame = '7FFFFFBF' + 'FF' * 28

        expect:
        d.getPixel(0, 0) == IL3820Full.BLACK
        d.getPixel(9, 1) == IL3820Full.BLACK
        since { d.show() } == sync(frame) + ' ' + OTP + ' ' + sync(frame)
        since { d.refresh() } == OTP + ' ' + sync(frame)
    }

    def "show region uses a byte aligned window"() {
        given:
        def d = driver(32, 16)
        d.setPixel(8, 1, IL3820Full.BLACK)
        String frame = 'FF' * 5 + '7F' + 'FF' * 58

        expect:
        since { d.showRegion(9, 1, 3, 2) } ==
            '44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 ' + OTP + ' ' + sync(frame)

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
        d.setPixel(0, 0, IL3820Full.BLACK)

        then:
        since { d.show() }.contains('24:FE' + 'FF' * 31)
        d.getPixel(0, 0) == IL3820Full.BLACK
    }

    def "sleep and wake"() {
        given:
        def d = driver(16, 16)

        expect:
        since { d.sleep() } == '10:01'

        when:
        d.show()
        d.sleep()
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
        ({ it.setGateVoltage(22, -20) })                  | '03:EA'
        ({ it.setGateVoltage(15, -15) })                  | '03:00'
        ({ it.setGateVoltage(21, -18) })                  | '03:C6'
        ({ it.setGateVoltage(30, -30) })                  | '03:EA'
        ({ it.setSourceVoltage(15) })                     | '04:0A'
        ({ it.setSourceVoltage(10) })                     | '04:00'
        ({ it.setSourceVoltage(17) })                     | '04:0E'
        ({ it.setSourceVoltage(20) })                     | '04:0E'
        ({ it.setVcom(0x55) })                            | '2C:55'
        ({ it.setBorder(0xC0) })                          | '3C:C0'
        ({ it.setSoftStart(0xCF, 0xCE, 0x8D) })           | '0C:CFCE8D'
        ({ it.setNonOverlap(10) })                        | '0B:05'
        ({ it.setNonOverlap(4) })                         | '0B:02'
        ({ it.setNonOverlap(40) })                        | '0B:0E'
        ({ it.setFrameTiming(22, 8) })                    | '3A:16 3B:08'
        ({ it.setInitialUpdate(2, true, 1) })             | '21:92'
        ({ it.setInitialUpdate(1, false, 0) })            | '21:01'
        ({ it.sendCommand(0xFF, new byte[0]) })           | 'FF:'
    }

    def "temperature and waveform selection"() {
        given:
        def d = driver(16, 16)
        String white = sync('FF' * 32)

        expect:
        since { d.setTemperature(-25) } == ''
        since { d.refresh() } == '1A:E700 22:FF 20: ' + white

        when:
        d.setTemperature(0.5)

        then:
        since { d.refresh() } == '1A:0080 22:FF 20: ' + white

        when:
        d.setTemperature(25)
        d.useExternalSensor(true)

        then:
        since { d.refresh() } == '1D: 22:FF 20: ' + white

        when:
        d.useExternalSensor(false)
        d.setInitialDisplay(false)

        then:
        since { d.refresh() } == '1A:1900 22:F7 20: ' + white

        when:
        d.setInitialDisplay(true)

        then:
        since { d.writeLut(new byte[30]) } == '32:' + '00' * 30
        since { d.refresh() } == '22:C0 20: 22:0C 20: 22:03 20: ' + white

        when:
        d.setInitialDisplay(false)

        then:
        since { d.refresh() }.contains('22:04')

        when:
        d.setInitialDisplay(true)
        d.setInitialUpdate(1, false, 0)
        String wake = since { d.wake() }

        then:
        wake.contains('32:' + '00' * 30)
        wake.contains('21:01')

        when:
        d.useOtpWaveform()

        then:
        since { d.refresh() } == OTP + ' ' + white

        when:
        d.writeLut(new byte[70])

        then:
        thrown(IllegalArgumentException)
    }

    def "drawing and a BUSY timeout"() {
        given:
        def d = driver(16, 16)

        when:
        d.drawRect(1, 1, 4, 4, IL3820Full.BLACK, false)
        d.drawLine(8, 0, 15, 7, IL3820Full.BLACK)
        d.blit(0, 6, [(byte) 0xA0] as byte[], 4, 1, IL3820Full.BLACK)

        then:
        d.getPixel(1, 1) == IL3820Full.BLACK
        d.getPixel(2, 2) == IL3820Full.WHITE
        d.getPixel(11, 3) == IL3820Full.BLACK
        d.getPixel(2, 6) == IL3820Full.BLACK

        when:
        mock.setReady(false)
        d.waitBusy(5)

        then:
        thrown(IOException)
    }
}
