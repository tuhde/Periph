package it.uhde.periph.chips.rtc

import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class Max31341Spec extends Specification {

    private static int reg(MockConnection c, int reg) {
        return c.registers()[reg] ?: 0
    }

    /** Register writes (register byte plus data) from index {@code from} on, as int lists. */
    private static List<List<Integer>> dataWrites(MockConnection c, int from) {
        return c.writes().subList(from, c.writes().size()).findAll { it.length >= 2 }
                .collect { w -> w.collect { (it as int) & 0xFF } }
    }

    private static MockConnection make(int cfg1 = 0x07, int cfg2 = 0x0C, int revid = 0x10) {
        def c = new MockConnection()
        c.setRegister(0x00, cfg1, cfg2, 0, 0, 0, 0)
        c.setRegister(0x59, revid)
        return c
    }

    private static Max31341Full.Alarm alarm(Integer second, Integer minute, Integer hour, Integer day, Integer date) {
        return new Max31341Full.Alarm(second: second, minute: minute, hour: hour, day: day, date: date)
    }

    static class TestRtc extends Max31341Minimal {
        List<Long> delays = []

        TestRtc(MockConnection c) {
            super(c)
        }

        @Override
        protected void sleep(long ms) {
            delays << ms
        }
    }

    def "init leaves reset, starts the oscillator and keeps Rd_RTC"() {
        given:
        def c = make(0x0E, 0x08)

        when:
        new Max31341Minimal(c)

        then:
        dataWrites(c, 0) == [[0x00, 0x07], [0x01, 0x0C]]
    }

    def "init of a running clock writes nothing"() {
        given:
        def c = make()

        when:
        new Max31341Minimal(c)

        then:
        dataWrites(c, 0).isEmpty()
    }

    def "init rejects a wrong revision"() {
        when:
        new Max31341Minimal(make(0x0E, 0x0C, 0x20))

        then:
        thrown(IOException)
    }

    def "reads the BCD calendar with the century bit"() {
        given:
        def c = make()
        def rtc = new Max31341Minimal(c)
        c.setRegister(0x06, 0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26)

        expect:
        rtc.datetime == new Max31341Minimal.DateTime(year: 2026, month: 11, day: 30, weekday: 1, hour: 13, minute: 45, second: 7)

        when:
        c.setRegister(0x0B, 0x82, 0x05)

        then:
        rtc.datetime.year == 2105
    }

    def "setDatetime writes one burst and pulses Set_RTC"() {
        given:
        def c = make()
        def rtc = new TestRtc(c)
        def from = c.writes().size()

        when:
        rtc.setDatetime(2026, 11, 30, 1, 23, 59, 58)

        then:
        dataWrites(c, from) == [[0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26], [0x01, 0x0E], [0x01, 0x0C]]
        rtc.delays == [10L]

        when:
        from = c.writes().size()
        rtc.setDatetime(2199, 12, 31, 7, 0, 0, 0)

        then:
        dataWrites(c, from)[0] == [0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99]
    }

    def "setDatetime rejects #args"() {
        given:
        def rtc = new TestRtc(make())

        when:
        rtc.setDatetime(*args)

        then:
        thrown(IllegalArgumentException)

        where:
        args << [[1999, 1, 1, 1, 0, 0, 0], [2200, 1, 1, 1, 0, 0, 0], [2026, 13, 1, 1, 0, 0, 0],
                 [2026, 1, 1, 0, 0, 0, 0], [2026, 1, 1, 1, 24, 0, 0]]
    }

    def "keeps flags that a status read cleared"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)

        when:
        c.setRegister(0x05, Max31341Full.STATUS_OSC_STOP | Max31341Full.SOURCE_ALARM1)
        def osf = rtc.oscillatorStopped()
        c.setRegister(0x05, 0)

        then:
        osf
        !rtc.oscillatorStopped()
        rtc.alarmFlag(1)
        !rtc.alarmFlag(1)

        when:
        c.setRegister(0x05, Max31341Full.SOURCE_TIMER)
        def a2 = rtc.alarmFlag(2)
        c.setRegister(0x05, Max31341Full.SOURCE_ALARM2)
        def flags = rtc.clearFlags()
        c.setRegister(0x05, 0)

        then:
        !a2
        flags == (Max31341Full.SOURCE_TIMER | Max31341Full.SOURCE_ALARM2)
        rtc.pollInterrupt() == 0
    }

    def "oscillator control and soft reset"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        def from = c.writes().size()

        when:
        rtc.stopOscillator()
        rtc.startOscillator()
        rtc.softReset()

        then:
        dataWrites(c, from) == [[0x00, 0x0F], [0x00, 0x07], [0x00, 0x06], [0x00, 0x07]]
    }

    def "alarm #index #a encodes as #regs"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        def from = c.writes().size()

        when:
        rtc.setAlarm(index, a)

        then:
        dataWrites(c, from)[0] == regs
        (reg(c, 0x04) & index) == index
        rtc.getAlarm(index) == a

        where:
        index | a                                | regs
        1     | alarm(30, 15, 7, null, null)     | [0x0D, 0x30, 0x15, 0x07, 0x80]
        1     | alarm(0, 0, 12, 5, null)         | [0x0D, 0x00, 0x00, 0x12, 0x45]
        1     | alarm(null, null, null, null, null) | [0x0D, 0x80, 0x80, 0x80, 0x80]
        2     | alarm(null, 5, 6, null, 31)      | [0x11, 0x05, 0x06, 0x31]
    }

    def "disableAlarm clears only its enable bit"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        c.setRegister(0x04, 0x03)

        when:
        rtc.disableAlarm(2)

        then:
        reg(c, 0x04) == 0x01
    }

    def "setAlarm rejects index #index with #a"() {
        given:
        def rtc = new Max31341Full(make())

        when:
        rtc.setAlarm(index, a)

        then:
        thrown(IllegalArgumentException)

        where:
        index | a
        3     | alarm(null, null, null, null, null)
        2     | alarm(1, null, null, null, null)
        1     | alarm(null, 1, null, null, null)
        1     | alarm(0, 0, 0, 1, 1)
        1     | alarm(60, null, null, null, null)
        2     | alarm(null, 0, 0, 8, null)
    }

    def "square wave and external clock"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)

        when:
        rtc.setSquareWave(8192)
        then:
        reg(c, 0x00) == 0x05

        when:
        rtc.setSquareWave(null)
        then:
        reg(c, 0x00) == 0x45

        when:
        c.setRegister(0x00, 0x07)
        rtc.setExternalClock(50)
        then:
        reg(c, 0x00) == 0x97
        reg(c, 0x58) == 0x01

        when:
        rtc.setExternalClock(null)
        then:
        (reg(c, 0x00) & 0x80) == 0      // ECLK off; CLKSEL is left as is (ignored without ECLK)
        reg(c, 0x58) == 0x02

        when:
        rtc.setSquareWave(2)
        then:
        thrown(IllegalArgumentException)
    }

    def "countdown timer"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        def from = c.writes().size()

        when:
        rtc.setTimer(32, 16, true)
        then:
        dataWrites(c, from) == [[0x03, 0x07], [0x15, 32], [0x03, 0x17]]

        when:
        rtc.pauseTimer()
        then:
        reg(c, 0x03) == 0x37

        when:
        rtc.resumeTimer()
        rtc.stopTimer()
        c.setRegister(0x14, 0x2A)
        then:
        reg(c, 0x03) == 0x07
        rtc.readTimer() == 0x2A

        when:
        rtc.setTimer(10, 100, false)
        then:
        thrown(IllegalArgumentException)
    }

    def "comparator, power management, trickle charger and inputs"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        c.setRegister(0x56, 0x0D)

        when:
        rtc.setComparator(2.0d, true)
        then:
        reg(c, 0x56) == 0x0C
        (reg(c, 0x01) & 0x30) == 0x20
        (reg(c, 0x02) & 0x40) == 0x40

        when:
        rtc.setPowerManagement(true)
        then:
        reg(c, 0x56) == 0x0D

        when:
        rtc.setPowerManagement(null)
        rtc.setTrickleCharger(11, true)
        then:
        reg(c, 0x56) == 0x01
        reg(c, 0x57) == 0x0F

        when:
        rtc.setTrickleCharger(null, false)
        rtc.setDigitalInterruptPolarity(true)
        c.setRegister(0x01, 0x0C)
        rtc.setTimeout(false)
        then:
        reg(c, 0x57) == 0x00
        (reg(c, 0x02) & 0x20) == 0x20
        reg(c, 0x01) == 0x04

        when:
        rtc.setComparator(1.5d, false)
        then:
        thrown(IllegalArgumentException)
    }

    def "data retention sets DATA_RETEN before OSCONZ"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        def from = c.writes().size()

        when:
        rtc.enterDataRetention()
        rtc.exitDataRetention()

        then:
        dataWrites(c, from) == [[0x01, 0x4C], [0x00, 0x0F], [0x01, 0x0C], [0x00, 0x07]]
    }

    def "RAM, revision and interrupt enables"() {
        given:
        def c = make()
        def rtc = new Max31341Full(c)
        def from = c.writes().size()

        when:
        rtc.writeRam(60, 'abcd'.bytes)
        then:
        dataWrites(c, from) == [[0x52, 0x61, 0x62, 0x63, 0x64]]
        rtc.readRam(60, 4) == 'abcd'.bytes
        rtc.revision() == 1

        when:
        c.setRegister(0x00, 0x07)
        c.setRegister(0x04, 0x00)
        rtc.enableInterrupt(Max31341Full.SOURCE_TIMER | Max31341Full.SOURCE_DIGITAL | Max31341Full.SOURCE_ANALOG)
        then:
        reg(c, 0x04) == 0x34
        reg(c, 0x00) == 0x47

        when:
        rtc.disableInterrupt(Max31341Full.SOURCE_DIGITAL)
        then:
        reg(c, 0x04) == 0x24

        when:
        rtc.readRam(61, 4)
        then:
        thrown(IllegalArgumentException)

        when:
        rtc.enableInterrupt(0x08)
        then:
        thrown(IllegalArgumentException)
    }
}
