package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Ds1371Spec extends Specification {

    private static int reg(MockConnection c, int reg) {
        return c.registers()[reg] ?: 0
    }

    /** Register writes (register byte plus data) from index {@code from} on, as int lists. */
    private static List<List<Integer>> dataWrites(MockConnection c, int from) {
        return c.writes().subList(from, c.writes().size()).findAll { it.length >= 2 }
                .collect { w -> w.collect { (it as int) & 0xFF } }
    }

    private static MockConnection make(int control, int status) {
        def c = new MockConnection()
        c.setRegister(0x00, 0, 0, 0, 0, 0, 0, 0, control, status)
        return c
    }

    private static List<Integer> fields(Ds1371Minimal.DateTime dt) {
        return [dt.year, dt.month, dt.day, dt.weekday, dt.hour, dt.minute, dt.second]
    }

    def "constructor only reads STATUS"() {
        given:
        def conn = make(0x06, 0x80)

        when:
        new Ds1371Full(conn)

        then:
        conn.writes().size() == 1
        conn.writes()[0] == [0x08] as byte[]
    }

    def "converts seconds to UTC calendar values"() {
        expect:
        fields(Ds1371Minimal.secondsToDatetime(seconds)) == expected

        where:
        seconds     | expected
        0L          | [1970, 1, 1, 4, 0, 0, 0]
        0x7FFFFFFFL | [2038, 1, 19, 2, 3, 14, 7]
        0xFFFFFFFFL | [2106, 2, 7, 7, 6, 28, 15]
        951782400L  | [2000, 2, 29, 2, 0, 0, 0]
    }

    def "converts UTC calendar values to seconds"() {
        expect:
        Ds1371Minimal.datetimeToSeconds(2027, 1, 1, 12, 0, 0) == 1798804800L
        Ds1371Minimal.datetimeToSeconds(2106, 2, 7, 6, 28, 15) == 0xFFFFFFFFL
    }

    def "rejects calendar values outside the counter range"() {
        when:
        Ds1371Minimal.datetimeToSeconds(year, month, day, hour, minute, second)

        then:
        thrown(IllegalArgumentException)

        where:
        year | month | day | hour | minute | second
        2106 | 2     | 7   | 6    | 28     | 16
        2027 | 2     | 29  | 0    | 0      | 0
        1969 | 12    | 31  | 0    | 0      | 0
    }

    def "reads and writes the counter little-endian and clears OSF"() {
        given:
        def conn = make(0x06, 0x80)
        conn.setRegister(0x00, 0x80, 0x1C, 0x3E, 0x6B)
        def rtc = new Ds1371Minimal(conn)

        expect:
        rtc.getSeconds() == 0x6B3E1C80L

        when:
        int before = conn.writes().size()
        rtc.setSeconds(0x12345678L)

        then:
        dataWrites(conn, before) == [[0x00, 0x78, 0x56, 0x34, 0x12], [0x08, 0x01]]

        when:
        conn.setRegister(0x00, 0xC0, 0x87, 0x37, 0x6B)

        then:
        fields(rtc.getDatetime()) == [2027, 1, 1, 5, 11, 2, 24]

        when:
        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)

        then:
        rtc.getSeconds() == 1798804800L

        when:
        rtc.setDatetime(2027, 1, 1, 0, 12, 0, 0)

        then:
        thrown(IllegalArgumentException)
    }

    def "controls the oscillator and the square wave"() {
        given:
        def conn = make(0x06, 0x81)
        def rtc = new Ds1371Full(conn)

        expect:
        rtc.oscillatorStopped()

        when:
        int before = conn.writes().size()
        rtc.clearOscillatorFlag()
        rtc.stopOscillator()
        int stopped = reg(conn, 0x07)
        rtc.startOscillator()
        int started = reg(conn, 0x07)
        rtc.setSquareWave(4096)
        int sqw = reg(conn, 0x07)
        rtc.setSquareWave(null)

        then:
        dataWrites(conn, before)[0] == [0x08, 0x01]
        stopped == 0x86
        started == 0x06
        sqw == 0x02
        reg(conn, 0x07) == 0x0A
        rtc.getControl() == 0x0A

        when:
        rtc.setSquareWave(2)

        then:
        thrown(IllegalArgumentException)
    }

    def "sequences the alarm and watchdog writes"() {
        given:
        def conn = make(0x66, 0x00)
        def rtc = new Ds1371Full(conn)

        when:
        int before = conn.writes().size()
        rtc.setAlarm(5)

        then:
        dataWrites(conn, before) == [[0x07, 0x06], [0x04, 5, 0, 0], [0x07, 0x4F]]

        when:
        rtc.setAlarm(0x123456, false)

        then:
        reg(conn, 0x07) == 0x4E
        reg(conn, 0x06) == 0x12

        when:
        conn.setRegister(0x07, 0x46)
        before = conn.writes().size()
        rtc.setWatchdog(2048)

        then:
        dataWrites(conn, before) == [[0x07, 0x26], [0x04, 0x00, 0x08, 0x00], [0x07, 0x6F]]
        rtc.getWatchdog() == 2048

        when:
        rtc.disableAlarm()
        rtc.writeRam([1, 2, 3] as byte[])

        then:
        reg(conn, 0x07) == 0x2E
        rtc.readRam() == [1, 2, 3] as byte[]
    }

    def "rejects out-of-range counter values and RAM sizes"() {
        given:
        def rtc = new Ds1371Full(make(0x06, 0x00))

        when:
        action(rtc)

        then:
        thrown(IllegalArgumentException)

        where:
        action << [
                { Ds1371Full r -> r.setAlarm(0) },
                { Ds1371Full r -> r.setAlarm(0x1000000) },
                { Ds1371Full r -> r.setWatchdog(0) },
                { Ds1371Full r -> r.writeRam([1, 2] as byte[]) },
                { Ds1371Full r -> r.enableInterrupt(3) },
                { Ds1371Full r -> r.disableInterrupt(0) },
        ]
    }

    def "handles the alarm flag and the interrupt API"() {
        given:
        def conn = make(0x06, 0x81)
        def rtc = new Ds1371Full(conn)

        expect:
        rtc.alarmFlag()

        when:
        rtc.clearAlarmFlag()

        then:
        reg(conn, 0x08) == 0x80

        when:
        conn.setRegister(0x08, 0x01)
        int status = rtc.pollInterrupt()
        int before = conn.writes().size()
        int idle = rtc.pollInterrupt()

        then:
        status == Ds1371Full.STATUS_ALARM
        idle == 0
        dataWrites(conn, before).isEmpty()

        when:
        conn.setRegister(0x07, 0x06)
        before = conn.writes().size()
        rtc.enableInterrupt(Ds1371Full.SOURCE_WATCHDOG)

        then:
        dataWrites(conn, before) == [[0x07, 0x26], [0x07, 0x6F]]

        when:
        rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM)
        int enabled = reg(conn, 0x07)
        rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM)

        then:
        enabled == 0x4F
        reg(conn, 0x07) == 0x06
    }
}
