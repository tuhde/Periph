package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class SSD1680Spec extends Specification {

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

    private SSD1680Full driver(int w, int h) { new SSD1680Full(mock, w, h, 30000L) }

    def "init sequence at the default size"() {
        when:
        new SSD1680Minimal(mock)

        then:
        trace(0) == '12: 01:270100 11:03 44:0015 45:00002701 3C:05 18:80 0C:8B9C960F 4E:00 4F:0000'
        mock.events().take(3) == ['delay:10', 'reset', 'waitBusy:true:30000']
        (0..<mock.commands().size()).every { mock.commandHeld(it) }
    }

    def "invalid sizes are rejected"() {
        when:
        driver(w, h)

        then:
        thrown(IllegalArgumentException)

        where:
        w   | h
        122 | 296
        184 | 296
        176 | 297
    }

    def "a BUSY timeout during initialisation fails"() {
        given:
        mock.setReady(false)

        when:
        driver(16, 2)

        then:
        thrown(IOException)
    }

    def "show writes both planes and updates"() {
        given:
        def d = driver(16, 2)
        d.setPixel(0, 0, SSD1680Full.BLACK)
        d.setPixel(9, 1, SSD1680Full.RED)
        d.setPixel(16, 0, SSD1680Full.BLACK)

        expect:
        d.getPixel(0, 0) == SSD1680Full.BLACK
        d.getPixel(9, 1) == SSD1680Full.RED
        since { d.show() } == '4E:00 4F:0000 24:7FFFFFBF 4E:00 4F:0000 26:00000040 22:F7 20:'

        when:
        d.setUpdateMode(SSD1680Full.MODE_BW)

        then:
        since { d.refresh() } == '22:FF 20:'
    }

    def "show region uses a byte aligned window"() {
        given:
        def d = driver(32, 4)
        d.setPixel(8, 1, SSD1680Full.BLACK)

        expect:
        since { d.showRegion(9, 1, 3, 2) } ==
            '44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000300 22:F7 20:'

        when:
        d.showRegion(32, 0, 8, 1)

        then:
        thrown(IllegalArgumentException)
    }

    def "flip mirrors addresses and bits"() {
        given:
        def d = driver(16, 2)

        expect:
        since { d.setFlip(true, true) } == '11:00 44:0100 45:01000000 4E:01 4F:0100'

        when:
        d.setPixel(0, 0, SSD1680Full.BLACK)

        then:
        since { d.show() }.contains('24:FEFFFFFF')
        d.getPixel(0, 0) == SSD1680Full.BLACK
    }

    def "sleep and wake"() {
        given:
        def d = driver(16, 2)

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
        def d = driver(16, 2)

        expect:
        since { action(d) } == expected

        where:
        action                                          | expected
        ({ it.setGateScan(true, false, true) })           | '01:010005'
        ({ it.setGateVoltage(20) })                       | '03:17'
        ({ it.setGateVoltage(10) })                       | '03:03'
        ({ it.setSourceVoltage(15, 5, -15) })             | '04:41A832'
        ({ it.setSourceVoltage(17, 2.4, -17) })           | '04:4B8E3A'
        ({ it.setSourceVoltage(9, 8.8, -5) })             | '04:23CE0A'
        ({ it.setSourceVoltage(8.95, 8.85, -5) })         | '04:23CE0A'
        ({ it.setVcom(-0.2) })                            | '2C:08'
        ({ it.setVcom(-3) })                              | '2C:78'
        ({ it.setBorder(0xC0) })                          | '3C:C0'
        ({ it.setSoftStart(1, 2, 3, 4) })                 | '0C:01020304'
        ({ it.setTemperatureSensor(false) })              | '18:48'
        ({ it.writeTemperature(25) })                     | '1A:1900'
        ({ it.writeTemperature(-25) })                    | '1A:E700'
        ({ it.writeTemperature(0.5) })                    | '1A:0080'
        ({ it.setSourceOutputMode(true) })                | '21:0080'
        ({ it.sendCommand(0x7F, new byte[0]) })           | '7F:'
    }

    def "a user waveform selects the display only update"() {
        given:
        def d = driver(16, 2)
        byte[] lut = new byte[159]
        int[] tail = [0x22, 0x17, 0x41, 0xA8, 0x32, 0x36]
        tail.eachWithIndex { v, i -> lut[153 + i] = (byte) v }

        expect:
        since { d.writeLut(Arrays.copyOf(lut, 153)) } == '32:' + '00' * 153
        since { d.refresh() } == '22:C7 20:'
        since { d.writeLut(lut) }.endsWith(' 3F:22 03:17 04:41A832 2C:36')

        when:
        d.setUpdateMode(SSD1680Full.MODE_BW)

        then:
        since { d.refresh() } == '22:CF 20:'

        when:
        d.wake()

        then:
        since { d.refresh() } == '22:FF 20:'

        when:
        d.writeLut(new byte[100])

        then:
        thrown(IllegalArgumentException)
    }

    def "drawing and a BUSY timeout"() {
        given:
        def d = driver(16, 8)

        when:
        d.drawRect(1, 1, 4, 4, SSD1680Full.BLACK, false)
        d.drawLine(8, 0, 15, 7, SSD1680Full.RED)
        d.blit(0, 6, [(byte) 0xA0] as byte[], 4, 1, SSD1680Full.BLACK)

        then:
        d.getPixel(1, 1) == SSD1680Full.BLACK
        d.getPixel(2, 2) == SSD1680Full.WHITE
        d.getPixel(11, 3) == SSD1680Full.RED
        d.getPixel(2, 6) == SSD1680Full.BLACK

        when:
        mock.setReady(false)
        d.waitBusy(5)

        then:
        thrown(IOException)
    }
}
