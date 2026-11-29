package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Ds1307Spec extends Specification {

    private static int reg(MockConnection c, int reg) {
        return c.registers()[reg] ?: 0
    }

    /** Register writes (register byte plus data) from index {@code from} on, as int lists. */
    private static List<List<Integer>> dataWrites(MockConnection c, int from) {
        return c.writes().subList(from, c.writes().size()).findAll { it.length >= 2 }
                .collect { w -> w.collect { (it as int) & 0xFF } }
    }

    def "constructor only reads SECONDS"() {
        given:
        def conn = new MockConnection()

        when:
        new Ds1307Minimal(conn)

        then:
        conn.writes().size() == 1
        conn.writes()[0] == [0x00] as byte[]
    }

    def "decodes the datetime"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26)
        def rtc = new Ds1307Minimal(conn)

        when:
        def dt = rtc.getDatetime()

        then:
        [dt.year, dt.month, dt.day, dt.weekday, dt.hour, dt.minute, dt.second] == [2026, 11, 29, 7, 14, 30, 45]
    }

    def "decodes HOURS 0x#raw as #hour"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x00, 0x00, raw, 0x01, 0x01, 0x01, 0x00)
        def rtc = new Ds1307Minimal(conn)

        expect:
        rtc.getDatetime().hour == hour

        where:
        raw  | hour
        0x62 | 14
        0x52 | 0
        0x72 | 12
        0x51 | 11
        0x23 | 23
    }

    def "writes the datetime in one transaction with CH = 0 and 24-hour mode"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x80, 0x00, 0x40)
        def rtc = new Ds1307Minimal(conn)
        int before = conn.writes().size()

        when:
        rtc.setDatetime(2026, 11, 29, 7, 23, 59, 58)

        then:
        dataWrites(conn, before) == [[0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26]]
    }

    def "rejects out-of-range datetime #args without writing"() {
        given:
        def conn = new MockConnection()
        def rtc = new Ds1307Minimal(conn)
        int before = conn.writes().size()

        when:
        rtc.setDatetime(*args)

        then:
        thrown(IllegalArgumentException)
        dataWrites(conn, before).isEmpty()

        where:
        args << [
                [2100, 1, 1, 5, 0, 0, 0], [1999, 1, 1, 5, 0, 0, 0], [2026, 1, 1, 0, 0, 0, 0],
                [2026, 1, 1, 8, 0, 0, 0], [2026, 13, 1, 1, 0, 0, 0], [2026, 1, 32, 1, 0, 0, 0],
                [2026, 1, 1, 1, 24, 0, 0], [2026, 1, 1, 1, 0, 60, 0], [2026, 1, 1, 1, 0, 0, 60]]
    }

    def "halt and start toggle CH and keep the seconds"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x42)
        def rtc = new Ds1307Full(conn)

        expect:
        rtc.isRunning() && rtc.valid()

        when:
        rtc.halt()

        then:
        reg(conn, 0x00) == 0xC2
        !rtc.isRunning()
        !rtc.valid()

        when:
        rtc.start()

        then:
        reg(conn, 0x00) == 0x42
    }

    def "reads time and date separately"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99)
        def rtc = new Ds1307Full(conn)

        expect:
        rtc.getTime() == new Ds1307Full.Time(hour: 21, minute: 7, second: 5)
        rtc.getDate() == new Ds1307Full.Date(year: 2099, month: 12, day: 31, weekday: 3)
    }

    def "setTime keeps CH and 12-hour mode; setDate writes 0x03-0x06"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x80, 0x00, 0x40)
        def rtc = new Ds1307Full(conn)
        int before = conn.writes().size()

        when:
        rtc.setTime(13, 45, 30)

        then:
        dataWrites(conn, before) == [[0x00, 0xB0, 0x45, 0x61]]

        when:
        before = conn.writes().size()
        rtc.setDate(2024, 2, 29, 4)

        then:
        dataWrites(conn, before) == [[0x03, 0x04, 0x29, 0x02, 0x24]]

        when:
        rtc.setTime(24, 0, 0)

        then:
        thrown(IllegalArgumentException)

        when:
        rtc.setDate(2026, 0, 1, 1)

        then:
        thrown(IllegalArgumentException)
    }

    def "setHourMode re-enters HOURS 0x#before as 0x#after"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x02, before)
        def rtc = new Ds1307Full(conn)

        when:
        rtc.setHourMode(hour12)

        then:
        reg(conn, 0x02) == after

        where:
        before | hour12 | after
        0x00   | true   | 0x52
        0x12   | true   | 0x72
        0x23   | true   | 0x71
        0x71   | false  | 0x23
    }

    def "square wave #hz Hz sets SQWE and RS and keeps OUT"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x07, 0x83)
        def rtc = new Ds1307Full(conn)

        when:
        rtc.setSquareWave(hz)

        then:
        reg(conn, 0x07) == value

        where:
        hz    | value
        1     | 0x90
        4096  | 0x91
        8192  | 0x92
        32768 | 0x93
    }

    def "square wave off, invalid rate and static output"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x07, 0x93)
        def rtc = new Ds1307Full(conn)

        when:
        rtc.setSquareWave(null)

        then:
        reg(conn, 0x07) == 0x83

        when:
        rtc.setSquareWave(512)

        then:
        thrown(IllegalArgumentException)

        when:
        rtc.setSquareWave(1)
        rtc.setOutput(false)

        then:
        reg(conn, 0x07) == 0x00

        when:
        rtc.setOutput(true)

        then:
        reg(conn, 0x07) == 0x80
        rtc.getControl() == 0x80
    }

    def "RAM access at 0x08 + address with range checks"() {
        given:
        def conn = new MockConnection()
        def rtc = new Ds1307Full(conn)
        int before = conn.writes().size()

        when:
        rtc.writeRam(0, 'Hi'.bytes)

        then:
        dataWrites(conn, before) == [[0x08, 0x48, 0x69]]
        rtc.readRam(0, 2) == 'Hi'.bytes

        when:
        rtc.writeRam(55, [(byte) 0xA5] as byte[])

        then:
        reg(conn, 0x3F) == 0xA5
        rtc.readRam(55, 1) == [(byte) 0xA5] as byte[]
    }

    def "rejects RAM range #address/#length"() {
        given:
        def conn = new MockConnection()
        def rtc = new Ds1307Full(conn)

        when:
        rtc.readRam(address, length)

        then:
        thrown(IllegalArgumentException)

        where:
        address | length
        56      | 1
        50      | 7
        0       | 0
        -1      | 1
    }

    def "rejects RAM writes that wrap or are empty"() {
        given:
        def conn = new MockConnection()
        def rtc = new Ds1307Full(conn)
        int before = conn.writes().size()

        when:
        rtc.writeRam(55, [1, 2] as byte[])

        then:
        thrown(IllegalArgumentException)

        when:
        rtc.writeRam(0, new byte[0])

        then:
        thrown(IllegalArgumentException)
        conn.writes().size() == before
    }
}
