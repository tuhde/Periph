package it.uhde.periph.chips.rtc

import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch
import it.uhde.periph.connection.EdgeHandler
import it.uhde.periph.connection.EdgeTrigger
import it.uhde.periph.connection.InputPin
import it.uhde.periph.connection.MockConnection
import spock.lang.Specification

class MCP7940NSpec extends Specification {

    private static int reg(MockConnection c, int reg) {
        return c.registers()[reg] ?: 0
    }

    private static List<Integer> regs(MockConnection c, int start, int n) {
        return (0..<n).collect { reg(c, start + it) }
    }

    private static List<List<Integer>> dataWrites(MockConnection c) {
        return c.writes().findAll { it.length >= 2 }.collect { w -> w.collect { (it as int) & 0xFF } }
    }

    private static MockConnection make() {
        def c = new MockConnection()
        c.setRegister(0x00, new int[0x20])
        c.setRegister(0x07, 0x80)
        return c
    }

    private static MCP7940NFull.Alarm alarm(Map args) {
        Map full = [second: 0, minute: 0, hour: 0, weekday: 0, date: 1, month: 1, match: AlarmMatch.ALL, activeHigh: false] + args
        return new MCP7940NFull.Alarm(full)
    }

    static class FakePin implements InputPin {
        EdgeHandler handler
        EdgeTrigger trigger

        void onEdge(EdgeHandler h, EdgeTrigger t) { handler = h; trigger = t }
        void offEdge(EdgeHandler h) { handler = null }
        boolean isHigh() { true }
        void close() {}
    }

    def "constructor only reads"() {
        given:
        def c = make()
        when:
        new MCP7940NMinimal(c)
        then:
        dataWrites(c).isEmpty()
        c.writes().size() == 2
    }

    def "datetime decode, 12-hour conversion and burst write"() {
        given:
        def c = make()
        c.setRegister(0x00, 0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26)
        def rtc = new MCP7940NMinimal(c)

        expect:
        rtc.getDatetime() == new MCP7940NMinimal.DateTime(year: 2026, month: 11, day: 29, weekday: 0, hour: 13, minute: 45, second: 7)

        when:
        c.setRegister(0x03, 0x07)
        then:
        rtc.getDatetime().weekday == 6

        when:
        c.setRegister(0x02, 0x52)
        def h12am = rtc.getDatetime().hour
        c.setRegister(0x02, 0x72)
        def h12pm = rtc.getDatetime().hour
        c.setRegister(0x02, 0x71)
        def h11pm = rtc.getDatetime().hour
        then:
        [h12am, h12pm, h11pm] == [0, 12, 23]

        when:
        c.setRegister(0x03, 0x1B)
        c.writes().clear()
        rtc.setDatetime(2027, 1, 2, 6, 23, 59, 58)
        then:
        dataWrites(c) == [[0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27]]
    }

    def "setDatetime rejects #args without writing"() {
        given:
        def c = make()
        def rtc = new MCP7940NMinimal(c)
        c.writes().clear()
        when:
        rtc.setDatetime(*args)
        then:
        thrown(IllegalArgumentException)
        c.writes().isEmpty()
        where:
        args << [[2100, 1, 1, 0, 0, 0, 0], [2027, 1, 1, 7, 0, 0, 0], [2027, 13, 1, 0, 0, 0, 0]]
    }

    def "oscillator, battery, power fail, leap year and time-stamps"() {
        given:
        def c = make()
        def rtc = new MCP7940NFull(c)
        c.setRegister(0x00, 0x45)
        c.setRegister(0x03, 0x34)

        expect:
        rtc.oscillatorRunning()

        when:
        rtc.startOscillator()
        then:
        reg(c, 0x00) == 0xC5

        when:
        rtc.stopOscillator()
        c.setRegister(0x03, 0x14)
        then:
        reg(c, 0x00) == 0x45
        rtc.powerFailed()

        when:
        rtc.enableBattery(true)
        then:
        reg(c, 0x03) == 0x0C

        when:
        rtc.enableBattery(false)
        then:
        reg(c, 0x03) == 0x04

        when:
        c.setRegister(0x03, 0x1C)
        rtc.clearPowerFail()
        c.setRegister(0x05, 0x22)
        c.setRegister(0x18, 0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63)
        def t = rtc.readPowerFailTimes()
        then:
        reg(c, 0x03) == 0x0C
        rtc.isLeapYear()
        t.powerDown == new MCP7940NFull.PowerFailTime(month: 3, day: 14, hour: 9, minute: 26)
        t.powerUp == new MCP7940NFull.PowerFailTime(month: 3, day: 15, hour: 21, minute: 5)
    }

    def "alarm registers, shared polarity, match codes and flags"() {
        given:
        def c = make()
        def rtc = new MCP7940NFull(c)

        when:
        rtc.setAlarm(0, alarm(second: 30, minute: 15, hour: 7, weekday: 1, date: 24, month: 12))
        then:
        regs(c, 0x0A, 6) == [0x30, 0x15, 0x07, 0x72, 0x24, 0x12]
        reg(c, 0x07) == 0x90
        rtc.getAlarm(0) == new MCP7940NFull.AlarmStatus(second: 30, minute: 15, hour: 7, weekday: 1, date: 24, month: 12,
                match: AlarmMatch.ALL, activeHigh: false, flag: false, enabled: true)

        when:
        c.setRegister(0x0D, 0x7A)
        rtc.setAlarm(1, alarm(second: 5, match: AlarmMatch.SECONDS, activeHigh: true))
        then:
        regs(c, 0x11, 6) == [0x05, 0x00, 0x00, 0x01, 0x01, 0x01]
        reg(c, 0x0D) == 0xFA
        reg(c, 0x07) == 0xB0

        when:
        def codes = [AlarmMatch.SECONDS, AlarmMatch.MINUTES, AlarmMatch.HOURS, AlarmMatch.WEEKDAY, AlarmMatch.DATE].collect { m ->
            rtc.setAlarm(0, alarm(match: m))
            (reg(c, 0x0D) & 0x70) >> 4
        }
        then:
        codes == [0, 1, 2, 3, 4]

        when:
        c.setRegister(0x0D, 0x51)
        then:
        rtc.getAlarm(0).match == null

        when:
        c.setRegister(0x0D, 0x7B)
        def f0 = rtc.alarmFlag(0)
        def f1 = rtc.alarmFlag(1)
        rtc.clearAlarmFlag(0)
        then:
        f0 && !f1
        reg(c, 0x0D) == 0x73

        when:
        c.setRegister(0x07, 0xB0)
        rtc.disableAlarm(1)
        then:
        reg(c, 0x07) == 0x90
    }

    def "setAlarm rejects index #index / #args without writing"() {
        given:
        def c = make()
        def rtc = new MCP7940NFull(c)
        c.writes().clear()
        when:
        rtc.setAlarm(index, alarm(args))
        then:
        thrown(IllegalArgumentException)
        c.writes().isEmpty()
        where:
        index | args
        2     | [:]
        0     | [hour: 24]
        0     | [weekday: 7]
        0     | [date: 0]
        0     | [month: 13]
    }

    def "square wave, output, external clock, trim and SRAM"() {
        given:
        def c = make()
        def rtc = new MCP7940NFull(c)
        c.setRegister(0x07, 0xB4)

        when:
        def ctrl = [4096, 64, 1, null].collect { hz -> rtc.setSquareWave(hz as Integer); reg(c, 0x07) }
        then:
        ctrl == [0xC1, 0xC4, 0xC0, 0x80]

        when:
        rtc.setSquareWave(2)
        then:
        thrown(IllegalArgumentException)

        when:
        rtc.setOutput(false)
        def low = reg(c, 0x07)
        rtc.setOutput(true)
        rtc.useExternalClock(true)
        def ext = reg(c, 0x07)
        rtc.useExternalClock(false)
        rtc.setTrim(10.0d, false)
        then:
        low == 0x00
        ext == 0x88
        reg(c, 0x08) == 0x8A
        Math.abs(rtc.getTrim() - 10 * MCP7940NFull.TRIM_FINE_PPM) < 1e-9

        when:
        rtc.setTrim(-5.2d, false)
        def minus = reg(c, 0x08)
        rtc.setTrim(2 * MCP7940NFull.TRIM_COARSE_PPM, true)
        then:
        minus == 0x05
        reg(c, 0x08) == 0x82
        reg(c, 0x07) == 0x84
        Math.abs(rtc.getTrim() - 2 * MCP7940NFull.TRIM_COARSE_PPM) < 1e-6
        Math.abs(MCP7940NFull.TRIM_FINE_PPM - 1.0173d) < 1e-4

        when:
        rtc.setTrim(130.0d, false)
        then:
        thrown(IllegalArgumentException)

        when:
        rtc.writeSram(0, [1, 2, 3] as byte[])
        rtc.writeSram(63, [0xAA] as byte[])
        then:
        regs(c, 0x20, 3) == [1, 2, 3]
        rtc.readSram(1, 2) == [2, 3] as byte[]
        reg(c, 0x5F) == 0xAA

        when:
        rtc.readSram(60, 5)
        then:
        thrown(IllegalArgumentException)
    }

    def "interrupt enable, poll and pin subscription"() {
        given:
        def c = make()
        def rtc = new MCP7940NFull(c)
        c.setRegister(0x07, 0x40)

        when:
        rtc.enableInterrupt(MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1)
        def enabled = reg(c, 0x07)
        rtc.disableInterrupt(MCP7940NFull.SOURCE_ALARM1)
        then:
        enabled == 0x30
        reg(c, 0x07) == 0x10

        when:
        rtc.enableInterrupt(0)
        then:
        thrown(IllegalArgumentException)

        when:
        c.setRegister(0x0D, 0xF9)
        c.setRegister(0x14, 0x09)
        def flags = rtc.pollInterrupt()
        then:
        flags == (MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1)
        reg(c, 0x0D) == 0xF1
        reg(c, 0x14) == 0x01
        rtc.pollInterrupt() == 0

        when:
        def pin = new FakePin()
        List<Integer> got = []
        c.setRegister(0x0D, 0x80)
        rtc.onInterrupt({ int f -> got << f } as java.util.function.IntConsumer, pin)
        def rising = pin.trigger
        c.setRegister(0x14, 0x08)
        pin.handler.onEdge()
        rtc.offInterrupt()
        then:
        rising == EdgeTrigger.RISING
        got == [MCP7940NFull.SOURCE_ALARM1]
        pin.handler == null

        when:
        c.setRegister(0x0D, 0x00)
        rtc.onInterrupt({ int f -> } as java.util.function.IntConsumer, pin)
        then:
        pin.trigger == EdgeTrigger.FALLING
        cleanup:
        rtc.offInterrupt()
    }
}
