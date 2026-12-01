package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class PCF8573Spec extends Specification {

    private static List<List<Integer>> writes(MockConnection c) {
        return c.writes().collect { w -> w.collect { (it as int) & 0xFF } }
    }

    def "constructor does no bus access"() {
        given:
        def conn = new MockConnection()

        when:
        new PCF8573Minimal(conn)
        new PCF8573Full(conn)

        then:
        conn.writes().isEmpty()
        PCF8573Minimal.DEFAULT_ADDRESS == 0x68
    }

    def "reads the time counter and masks unused bits"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0xD4, 0xB0, 0xE3, 0xE9)

        expect:
        new PCF8573Minimal(conn).getTime() == new PCF8573Minimal.Time(month: 9, day: 23, hour: 14, minute: 30)
        writes(conn) == [[0x00]]
    }

    def "setTime writes one BCD burst then resets the prescaler"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Minimal(conn)

        when:
        rtc.setTime(12, 31, 23, 59)

        then:
        writes(conn) == [[0x00, 0x23, 0x59, 0x31, 0x12], [0x20]]
    }

    def "setTime rejects #month-#day #hour:#minute"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Minimal(conn)

        when:
        rtc.setTime(month, day, hour, minute)

        then:
        thrown(IllegalArgumentException)
        conn.writes().isEmpty()

        where:
        month | day | hour | minute
        0     | 1   | 0    | 0
        13    | 1   | 0    | 0
        1     | 0   | 0    | 0
        1     | 32  | 0    | 0
        1     | 1   | 24   | 0
        1     | 1   | 0    | 60
    }

    def "decodes the flags byte 0x#flags"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Full(conn)
        conn.setRegister(0x10, flags)

        expect:
        rtc.readFlags() == new PCF8573Full.Flags(noda: noda, comp: comp, powf: powf, secLevel: sec, minLevel: min)
        rtc.powerFailed() == powf
        rtc.alarmFlag() == comp

        where:
        flags | noda  | comp  | powf  | sec   | min
        0x01  | false | false | true  | false | false
        0x1E  | true  | true  | false | true  | true
        0x05  | true  | false | true  | false | false
        0x02  | false | true  | false | false | false
    }

    def "clearPowerFailed rewrites the time unchanged"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x07, 0x45, 0x28, 0x02)

        when:
        new PCF8573Full(conn).clearPowerFailed()

        then:
        writes(conn) == [[0x00], [0x00, 0x07, 0x45, 0x28, 0x02]]
    }

    def "alarm register round-trips and validates"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Full(conn)

        when:
        rtc.setAlarm(2, 29, 6, 5)

        then:
        writes(conn) == [[0x04, 0x06, 0x05, 0x29, 0x02]]
        rtc.getAlarm() == new PCF8573Minimal.Time(month: 2, day: 29, hour: 6, minute: 5)

        when:
        rtc.setAlarm(1, 1, 25, 0)

        then:
        thrown(IllegalArgumentException)
    }

    def "single-byte controls and setDay"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Full(conn)

        when:
        rtc.setCompareDate(true)
        rtc.setCompareDate(false)
        rtc.clearAlarmFlag()
        rtc.adjustTime()
        rtc.resetPrescaler()
        rtc.setDay(29)

        then:
        writes(conn) == [[0x40], [0x50], [0x60], [0x30], [0x20], [0x02, 0x29]]

        when:
        rtc.setDay(32)

        then:
        thrown(IllegalArgumentException)
    }

    def "pollInterrupt clears COMP only when set"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Full(conn)

        when:
        conn.setRegister(0x10, 0x00)
        def none = rtc.pollInterrupt()
        conn.setRegister(0x10, 0x0A)
        def fired = rtc.pollInterrupt()

        then:
        !none
        fired
        writes(conn) == [[0x10], [0x10], [0x60]]
    }

    def "onInterrupt arms the rising edge and passes the flags byte"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8573Full(conn)
        EdgeHandler handler = null
        EdgeTrigger trigger = null
        def pin = [
                onEdge : { EdgeHandler h, EdgeTrigger t -> handler = h; trigger = t },
                offEdge: { EdgeHandler h -> handler = null },
                isHigh : { -> false },
                close  : { -> },
        ] as InputPin
        def seen = []

        when:
        rtc.onInterrupt({ int f -> seen << f } as java.util.function.IntConsumer, pin)
        conn.setRegister(0x10, 0x02)
        handler.onEdge()
        conn.setRegister(0x10, 0x00)
        handler.onEdge()
        rtc.offInterrupt()

        then:
        trigger == EdgeTrigger.RISING
        seen == [0x02]
        handler == null
    }
}
