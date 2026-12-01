package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class PCF8563Spec extends Specification {

    private static int lastWrite(MockConnection c, int reg) {
        def w = c.writes().findAll { it.length == 2 && (it[0] & 0xFF) == reg }
        return w ? (w.last()[1] & 0xFF) : -1
    }

    private static int reg(MockConnection c, int reg) {
        return c.registers()[reg] ?: 0
    }

    private static List<byte[]> dataWrites(MockConnection c, int from) {
        return c.writes().subList(from, c.writes().size()).findAll { it.length > 1 }
    }

    def "constructor writes nothing"() {
        given:
        def conn = new MockConnection()

        when:
        new PCF8563Minimal(conn)

        then:
        dataWrites(conn, 0).isEmpty()
    }

    def "decodes datetime and writes it in one burst"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x02, 0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26)
        def rtc = new PCF8563Minimal(conn)

        expect:
        rtc.getDatetime() == new PCF8563Minimal.DateTime(year: 2026, month: 9, day: 23, weekday: 3, hour: 14, minute: 30, second: 45)

        when:
        int before = conn.writes().size()
        rtc.setDatetime(2026, 12, 31, 4, 23, 59, 58)
        def w = dataWrites(conn, before)

        then:
        w.size() == 1
        w[0] == [0x02, 0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26] as byte[]

        when:
        rtc.setDatetime(2100, 1, 1, 5, 0, 0, 0)

        then:
        thrown(IllegalArgumentException)
    }

    def "voltage-low flag and STOP bit"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8563Full(conn)
        conn.setRegister(0x02, 0xD9)

        expect:
        !rtc.clockValid()

        when:
        rtc.clearVl()

        then:
        reg(conn, 0x02) == 0x59
        rtc.clockValid()

        when:
        conn.setRegister(0x00, 0x88)
        rtc.stop()

        then:
        reg(conn, 0x00) == 0x28

        when:
        rtc.start()

        then:
        reg(conn, 0x00) == 0x08
    }

    def "alarm round trip and disable"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8563Full(conn)
        conn.setRegister(0x01, 0x0E)
        def alarm = new PCF8563Full.Alarm(minute: 45, weekday: 6)

        when:
        rtc.setAlarm(alarm)

        then:
        (0x09..0x0C).collect { reg(conn, it) } == [0x45, 0x80, 0x80, 0x06]
        rtc.getAlarm() == alarm
        lastWrite(conn, 0x01) == 0x06

        when:
        conn.setRegister(0x01, 0x02)
        rtc.disableAlarm()

        then:
        (0x09..0x0C).collect { reg(conn, it) } == [0x80, 0x80, 0x80, 0x80]
        lastWrite(conn, 0x01) == 0x0C
        rtc.getAlarm() == new PCF8563Full.Alarm()
    }

    def "countdown timer"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8563Full(conn)

        when:
        rtc.configureTimer(30, PCF8563Full.SourceClock.HZ_1, true)

        then:
        reg(conn, 0x0F) == 30
        reg(conn, 0x0E) == 0x82
        reg(conn, 0x01) == 0x1C

        when:
        rtc.disableTimer()
        conn.setRegister(0x0F, 17)

        then:
        reg(conn, 0x0E) == 0x03
        rtc.readTimer() == 17

        when:
        rtc.configureTimer(0, PCF8563Full.SourceClock.HZ_1)

        then:
        thrown(IllegalArgumentException)
    }

    def "CLKOUT and century bit"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8563Full(conn)

        when:
        rtc.setClockOutput(1)
        int oneHz = reg(conn, 0x0D)
        rtc.setClockOutput(1024)
        int k1 = reg(conn, 0x0D)
        rtc.setClockOutput(null)
        int off = reg(conn, 0x0D)
        conn.setRegister(0x07, 0x12)
        rtc.setCentury(1)

        then:
        oneHz == 0x83
        k1 == 0x81
        off == 0x00
        reg(conn, 0x07) == 0x92

        when:
        rtc.setClockOutput(2048)

        then:
        thrown(IllegalArgumentException)
    }

    def "flags and interrupts"() {
        given:
        def conn = new MockConnection()
        def rtc = new PCF8563Full(conn)
        conn.setRegister(0x01, 0x1F)

        expect:
        rtc.alarmFlag()
        rtc.timerFlag()

        when:
        rtc.clearAlarmFlag()

        then:
        lastWrite(conn, 0x01) == 0x17

        when:
        conn.setRegister(0x01, 0x1B)
        int alarmOnly = rtc.pollInterrupt()

        then:
        alarmOnly == PCF8563Full.SOURCE_ALARM
        lastWrite(conn, 0x01) == 0x17

        when:
        conn.setRegister(0x01, 0x0C)
        int both = rtc.pollInterrupt()

        then:
        both == (PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER)
        lastWrite(conn, 0x01) == 0x00

        when:
        conn.setRegister(0x01, 0x00)
        rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER)

        then:
        reg(conn, 0x01) == 0x0F

        when:
        conn.setRegister(0x01, 0x13)
        rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM)

        then:
        reg(conn, 0x01) == 0x1D
    }
}
