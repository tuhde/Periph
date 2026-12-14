package it.uhde.periph.chips.display

import it.uhde.periph.connection.MockDisplayConnection
import spock.lang.Specification

class PCD8544Spec extends Specification {

    private static String commands(MockDisplayConnection c, int from) {
        c.events().drop(from).findAll { it.startsWith('command:') }.collect { it.substring(8, 10) }.join('')
    }

    private static String data(MockDisplayConnection c, int from) {
        c.events().drop(from).findAll { it.startsWith('data:') }.collect { it.substring(5) }.join('')
    }

    private static String sent(MockDisplayConnection c, Closure action) {
        int n = c.events().size()
        action()
        commands(c, n)
    }

    def "initialisation and show"() {
        given:
        def c = new MockDisplayConnection()

        when:
        def lcd = new PCD8544Minimal(c)

        then:
        c.events()[0] == 'reset'
        commands(c, 0) == '210413bc2040800c'
        data(c, 0) == '00' * 504

        when:
        lcd.setPixel(83, 47)
        int n = c.events().size()
        lcd.show()

        then:
        commands(c, n) == '4080'
        data(c, n) == '00' * 503 + '80'
    }

    def "arguments are checked"() {
        given:
        def bad = new MockDisplayConnection()

        when:
        new PCD8544Minimal(bad, 91)

        then:
        thrown(IllegalArgumentException)
        bad.events().isEmpty()

        when:
        new PCD8544Full(new MockDisplayConnection()).setBias(8)

        then:
        thrown(IllegalArgumentException)
    }

    def "settings and display modes"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new PCD8544Full(c)

        expect:
        sent(c) { lcd.setContrast(90) } == '21da20'
        sent(c) { lcd.setBias(4) } == '211420'
        sent(c) { lcd.setTempCoefficient(2) } == '210620'
        sent(c) { lcd.setInvert(true) } == '0d'
        sent(c) { lcd.setAllOn(true) } == '09'
        sent(c) { lcd.setDisplay(false) } == '08'
        sent(c) { lcd.setInvert(false) } == ''
        sent(c) { lcd.setDisplay(true) } == '09'
        sent(c) { lcd.setAllOn(false) } == '0c'
    }

    def "sleep, wake, refresh and partial update"() {
        given:
        def c = new MockDisplayConnection()
        def lcd = new PCD8544Full(c)
        lcd.fill()

        expect:
        sent(c) { lcd.sleep() } == '08408024'
        sent(c) { lcd.wake() } == '2040800c'
        sent(c) { lcd.refresh() } == '210413bc2040800c'
        sent(c) { lcd.showPage(2) } == '4280'
        sent(c) { lcd.showPage(6) } == ''
        lcd.getPixel(83, 47)
    }
}
