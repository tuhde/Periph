package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class BQ32000Spec extends Specification {

    private static int reg(MockConnection c, int reg) {
        return c.registers()[reg] ?: 0
    }

    /** Register writes (register byte plus data) from index {@code from} on, as int lists. */
    private static List<List<Integer>> dataWrites(MockConnection c, int from) {
        return c.writes().subList(from, c.writes().size()).findAll { it.length >= 2 }
                .collect { w -> w.collect { (it as int) & 0xFF } }
    }

    def "constructor only reads the clock registers"() {
        given:
        def conn = new MockConnection()

        when:
        new BQ32000Minimal(conn)

        then:
        conn.writes().size() == 1
        conn.writes()[0] == [0x00] as byte[]
    }

    def "decodes and writes the datetime"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26)
        def rtc = new BQ32000Minimal(conn)

        when:
        def dt = rtc.getDatetime()

        then:
        [dt.year, dt.month, dt.day, dt.weekday, dt.hour, dt.minute, dt.second] == [2026, 11, 28, 6, 14, 30, 45]

        when:
        conn.setRegister(0x03, 0x01)

        then:
        rtc.getDatetime().weekday == 0

        when:
        int before = conn.writes().size()
        rtc.setDatetime(2026, 11, 28, 6, 23, 59, 58)

        then:
        dataWrites(conn, before) == [[0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26]]

        when:
        rtc.setDatetime(2000, 1, 2, 0, 0, 0, 0)

        then:
        reg(conn, 0x03) == 0x01
    }

    def "rejects year #year weekday #weekday without writing"() {
        given:
        def conn = new MockConnection()
        def rtc = new BQ32000Minimal(conn)
        int n = conn.writes().size()

        when:
        rtc.setDatetime(year, 1, 1, weekday, 0, 0, 0)

        then:
        thrown(IllegalArgumentException)
        conn.writes().size() == n

        where:
        year | weekday
        2100 | 5
        1999 | 5
        2026 | 7
    }

    def "oscillator-fail flag, STOP and century bits"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x00, 0x42, 0xB7, 0x23)
        def rtc = new BQ32000Full(conn)

        expect:
        rtc.oscillatorFailed()

        when:
        rtc.clearOscillatorFail()
        then:
        reg(conn, 0x01) == 0x37
        !rtc.oscillatorFailed()

        when:
        rtc.stopOscillator()
        then:
        reg(conn, 0x00) == 0xC2

        when:
        rtc.startOscillator()
        then:
        reg(conn, 0x00) == 0x42

        when:
        rtc.setCentury(true, 1)
        def c = rtc.getCentury()
        then:
        reg(conn, 0x02) == 0xE3
        c.enabled && c.century == 1

        when:
        rtc.setCentury(false, 0)
        then:
        reg(conn, 0x02) == 0x23
    }

    def "calibration ppm #ppm encodes to #bits"() {
        expect:
        BQ32000Full.ppmToCalibration(ppm) == bits

        where:
        ppm    | bits
        12.2   | 0x06
        -20.0  | 0x25
        63.0   | 0x1F
        -126.0 | 0x3F
        -1.0   | 0x00
    }

    def "calibration range, decoding and register update"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x07, 0x80)
        def rtc = new BQ32000Full(conn)

        expect:
        Math.abs(BQ32000Full.calibrationToPpm(0x1E) - 61.035) < 0.001
        Math.abs(BQ32000Full.calibrationToPpm(0x3F) + 126.139) < 0.001
        BQ32000Full.calibrationToPpm(0xC0) == 0.0d

        when:
        rtc.setCalibration(-20.0d)
        then:
        reg(conn, 0x07) == 0xA5
        Math.abs(rtc.getCalibration() + 20.345) < 0.001

        when:
        rtc.setCalibration(100.0d)
        then:
        thrown(IllegalArgumentException)

        when:
        BQ32000Full.ppmToCalibration(-127.0d)
        then:
        thrown(IllegalArgumentException)
    }

    def "IRQ level and calibration output with the key sequence"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x07, 0xC5)
        def rtc = new BQ32000Full(conn)

        when:
        rtc.setIrq(false)
        then:
        reg(conn, 0x07) == 0x05

        when:
        rtc.setIrq(true)
        int before = conn.writes().size()
        rtc.setCalibrationOutput(1)
        then:
        dataWrites(conn, before).take(3) == [[0x20, 0x5E], [0x21, 0xC7], [0x22, 0x01]]
        reg(conn, 0x07) == 0xC5

        when:
        before = conn.writes().size()
        rtc.setCalibrationOutput(512)
        then:
        dataWrites(conn, before)[2] == [0x22, 0x00]

        when:
        rtc.setCalibrationOutput(null)
        then:
        reg(conn, 0x07) == 0x85

        when:
        rtc.setCalibrationOutput(32768)
        then:
        thrown(IllegalArgumentException)
    }

    def "trickle charger and raw access keep reserved bits"() {
        given:
        def conn = new MockConnection()
        conn.setRegister(0x08, 0x90, 0xAA)
        def rtc = new BQ32000Full(conn)

        when:
        rtc.enableTrickleCharge(false)
        then:
        reg(conn, 0x09) == 0xA5
        reg(conn, 0x08) == 0xB0

        when:
        rtc.enableTrickleCharge(true)
        then:
        reg(conn, 0x09) == 0xE5

        when:
        rtc.disableTrickleCharge()
        then:
        reg(conn, 0x08) == 0x90
        reg(conn, 0x09) == 0xAA

        when:
        rtc.writeRegister(0x08, 0xFF)
        rtc.writeRegister(0x09, 0x00)
        rtc.writeRegister(0x07, 0x5A)
        then:
        reg(conn, 0x08) == 0xB0
        reg(conn, 0x09) == 0xA0
        rtc.readRegister(0x07) == 0x5A

        when:
        rtc.readRegister(0x0A)
        then:
        thrown(IllegalArgumentException)
    }
}
