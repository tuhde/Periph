package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class Ssd1351Spec extends Specification {

    /** Commands as "CC:params-hex" (Write RAM payloads as "5c:n=len"); delays as "d<ms>". */
    private static List<String> cmds(MockDisplayConnection m, int from) {
        List<String> out = []
        m.events().drop(from).each { String e ->
            if (e.startsWith('command:5c:')) out << ('5c:n=' + (int) ((e.length() - 11) / 2))
            else if (e.startsWith('command:')) out << e.substring(8)
            else if (e.startsWith('delay:')) out << ('d' + e.substring(6))
        }
        out
    }

    private static int ram(MockDisplayConnection m, int from) {
        int n = 0
        m.events().drop(from).each { String e ->
            if (e.startsWith('data:')) n += (int) ((e.length() - 5) / 2)
            else if (e.startsWith('command:5c:')) n += (int) ((e.length() - 11) / 2)
        }
        n
    }

    def "init sequence"() {
        given:
        def m = new MockDisplayConnection()

        when:
        def d = new Ssd1351Minimal(m)
        def c = cmds(m, 1)

        then:
        m.events()[0] == 'reset'
        c.subList(0, 14) == ['d100', 'fd:12', 'fd:b1', 'ae:', 'ca:7f', 'a1:00', 'a2:00', 'a0:44', 'b9:',
                             'c1:8a518a', 'c7:0f', 'a6:', '15:007f', '75:007f']
        ram(m, 0) == 32768
        c.takeRight(2) == ['af:', 'd200']
        d.width() == 128
        d.height() == 128
    }

    def "size options and validation"() {
        when:
        def m = new MockDisplayConnection()
        new Ssd1351Minimal(m, 128, 96, 0x74)

        then:
        cmds(m, 0).contains('ca:5f')
        cmds(m, 0).contains('a0:74')

        when:
        new Ssd1351Minimal(new MockDisplayConnection(), w, h, 0x44)

        then:
        thrown(IllegalArgumentException)

        where:
        w   | h
        0   | 128
        129 | 128
        128 | 15
        128 | 129
    }

    def "framebuffer drawing"() {
        given:
        def d = new Ssd1351Full(new MockDisplayConnection())

        when:
        d.setPixel(0, 0, Ssd1351Minimal.RED)
        d.setPixel(127, 127, Ssd1351Minimal.BLUE)
        d.setPixel(1, 2, 0x1234)
        d.setPixel(-1, 0, 1)
        d.setPixel(128, 0, 1)
        d.setPixel(0, 128, 1)

        then:
        d.getPixel(0, 0) == Ssd1351Minimal.RED
        d.getPixel(127, 127) == Ssd1351Minimal.BLUE
        d.getPixel(1, 2) == 0x1234
        d.getPixel(200, 200) == 0
        Ssd1351Minimal.rgb(255, 0, 0) == 0xF800
        Ssd1351Minimal.rgb(0, 255, 0) == 0x07E0
        Ssd1351Minimal.rgb(0, 0, 255) == 0x001F

        when:
        d.fill(Ssd1351Minimal.GREEN)

        then:
        d.getPixel(50, 50) == Ssd1351Minimal.GREEN

        when:
        d.clear(0)
        d.drawLine(0, 0, 4, 4, Ssd1351Minimal.WHITE)
        d.drawRect(10, 10, 3, 3, Ssd1351Minimal.RED, true)
        d.drawRect(20, 2, 4, 3, Ssd1351Minimal.WHITE, false)
        d.blit(40, 40, [0, 1, 0, 2, 0, 3, 0, 4] as byte[], 2, 2)

        then:
        d.getPixel(2, 2) == Ssd1351Minimal.WHITE
        d.getPixel(4, 0) == 0
        d.getPixel(11, 11) == Ssd1351Minimal.RED
        d.getPixel(13, 13) == 0
        d.getPixel(21, 3) == 0
        d.getPixel(23, 4) == Ssd1351Minimal.WHITE
        d.getPixel(40, 40) == 1
        d.getPixel(41, 41) == 4
    }

    def "show and showRegion"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ssd1351Full(m)
        d.clear(Ssd1351Minimal.RED)
        int n = m.events().size()

        when:
        d.show()

        then:
        cmds(m, n) == ['15:007f', '75:007f', '5c:n=32768']
        m.events()[n + 2].startsWith('command:5c:f800f800')

        when:
        d.setPixel(10, 20, 0x1234)
        n = m.events().size()
        d.showRegion(10, 20, 4, 2)

        then:
        cmds(m, n).subList(0, 2) == ['15:0a0d', '75:1415']
        ram(m, n) == 16
        m.events()[n + 2].startsWith('command:5c:1234')

        when:
        n = m.events().size()
        d.showRegion(120, 120, 20, 20)

        then:
        cmds(m, n).subList(0, 2) == ['15:787f', '75:787f']
        ram(m, n) == 128

        when:
        n = m.events().size()
        d.showRegion(200, 0, 5, 5)

        then:
        m.events().size() == n
    }

    def "settings"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ssd1351Full(m)
        int n = m.events().size()

        when:
        d.setContrast(1, 2, 3)
        d.setMasterContrast(16)
        d.setMasterContrast(0)
        (0..3).each { d.setDisplayMode(it) }
        d.setRemap(0x74)
        d.setFlip(false, false)
        d.setFlip(true, true)
        d.setColorOrder(false)
        d.setColorOrder(true)
        d.setStartLine(0xFF)
        d.setDisplayOffset(32)
        d.setMultiplex(96)
        d.setMultiplex(4)
        d.setClock(1, 13)
        d.setPhaseLength(2, 8)
        d.setSecondPrecharge(8)
        d.setPrechargeVoltage(0xFF)
        d.setVcomh(5)
        d.setGrayTable(null)
        d.setVsl(true)
        d.setVsl(false)
        d.setVddRegulator(false)
        d.setGpio(2, 3)
        d.setCommandLock(true)
        d.setCommandLock(false)

        then:
        cmds(m, n) == ['c1:010203', 'c7:0f', 'c7:00', 'a4:', 'a5:', 'a6:', 'a7:',
                       'a0:74', 'a0:64', 'a0:76', 'a0:72', 'a0:76',
                       'a1:7f', 'a2:20', 'ca:5f', 'ca:0f', 'b3:d1', 'b1:82', 'b6:08', 'bb:1f', 'be:05', 'b9:',
                       'b4:a2b555', 'b4:a0b555', 'ab:00', 'b5:0e', 'fd:16', 'fd:12']
    }

    def "gray table validation"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ssd1351Full(m)
        int[] table = (0..62).collect { 2 * it } as int[]
        int n = m.events().size()

        when:
        d.setGrayTable(table)

        then:
        cmds(m, n)[0].startsWith('b8:0002040608')

        when:
        n = m.events().size()
        int[] bad = table.clone()
        bad[5] = bad[4] + 1
        d.setGrayTable(bad)

        then:
        thrown(IllegalArgumentException)
        m.events().size() == n

        when:
        int[] big = table.clone()
        big[62] = 200
        d.setGrayTable(big)

        then:
        thrown(IllegalArgumentException)

        when:
        d.setGrayTable(new int[62])

        then:
        thrown(IllegalArgumentException)
    }

    def "scroll and power"() {
        given:
        def m = new MockDisplayConnection()
        def d = new Ssd1351Full(m)
        int n = m.events().size()

        when:
        d.scrollHorizontal(true, 1, 0, 128, 1)
        d.scrollHorizontal(false, 2, 8, 16, 3)
        d.scrollStart()

        then:
        cmds(m, n) == ['96:0100800001', '96:8208100003', '9f:']

        when:
        n = m.events().size()
        d.scrollStop()
        def c = cmds(m, n)

        then:
        c[0] == '9e:'
        c[1] == '15:007f'
        c[3] == '5c:n=32768'

        when:
        n = m.events().size()
        d.sleep()
        d.wake()

        then:
        cmds(m, n) == ['ae:', 'af:', 'd200']

        when:
        n = m.events().size()
        d.sleep(true)
        d.wake()

        then:
        cmds(m, n) == ['ae:', 'ab:00', 'ab:01', 'd1', 'af:', 'd200']

        when:
        n = m.events().size()
        d.displayOff()
        d.displayOn()
        d.sendCommand(0xAA, 0x12, 0x34)

        then:
        cmds(m, n) == ['ae:', 'af:', 'aa:1234']
    }
}
