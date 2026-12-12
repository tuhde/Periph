///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.MCP7940NFull
import it.uhde.periph.chips.rtc.MCP7940NFull.Alarm
import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch

import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.IntConsumer

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, MCP7940NFull.DEFAULT_ADDRESS)            // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new MCP7940NFull(connection)                                       // Create MCP7940N Full driver, (connection) → MCP7940NFull

    // --- Power-fail time-stamps ---
    // Read them first: writing the weekday register (setDatetime, enableBattery)
    // clears PWRFAIL and the stamps.
    if (rtc.powerFailed()) {                                                     // Read PWRFAIL, () → boolean
        println("power failed: ${rtc.readPowerFailTimes()}")                    // Read time-stamps, () → PowerFailTimes
    } else {
        println("no power failure logged")
    }

    // --- Set the clock from the host and start the oscillator ---
    def now = LocalDateTime.now()
    rtc.setDatetime(now.year, now.monthValue, now.dayOfMonth,                    // Write date/time, ST = 1, (year, month, day, weekday, hour, minute, second) → void
            now.dayOfWeek.value % 7, now.hour, now.minute, now.second)
    rtc.enableBattery(true)                                                      // VBATEN = 1: keep time on VBAT, (on) → void
    def t0 = System.currentTimeMillis()
    while (!rtc.oscillatorRunning() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(100)  // Read OSCRUN, () → boolean
    println("oscillator running: ${rtc.oscillatorRunning()}")

    // --- The running clock ---
    10.times {
        def dt = rtc.getDatetime()                                               // Read date/time, () → DateTime
        println(String.format("%04d-%02d-%02d %02d:%02d:%02d", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second))
        Thread.sleep(1000)
    }

    // --- Two alarms through the interrupt callback ---
    // Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
    def t = rtc.getDatetime()
    rtc.setAlarm(0, new Alarm(second: 0, minute: (t.minute + 1) % 60, hour: 0, weekday: 0, date: 1, month: 1,
            match: AlarmMatch.MINUTES, activeHigh: false))                       // Program alarm, (index, Alarm) → void
    rtc.setAlarm(1, new Alarm(second: (t.second + 1) % 60, minute: 0, hour: 0, weekday: 0, date: 1, month: 1,
            match: AlarmMatch.SECONDS, activeHigh: false))
    println("alarm 0: ${rtc.getAlarm(0)}")                                      // Decode alarm, (index) → AlarmStatus
    def seen = new AtomicInteger()
    rtc.onInterrupt({ int f -> seen.accumulateAndGet(f, { a, b -> a | b }) } as IntConsumer)  // Subscribe, (callback) → void
    def both = MCP7940NFull.SOURCE_ALARM0 | MCP7940NFull.SOURCE_ALARM1
    rtc.enableInterrupt(both)                                                    // ALMxEN = 1, SQWEN = 0, (source) → void
    t0 = System.currentTimeMillis()
    while (seen.get() != both && System.currentTimeMillis() - t0 < 65000) Thread.sleep(500)
    println("alarm 0 fired: ${(seen.get() & MCP7940NFull.SOURCE_ALARM0) != 0} alarm 1 fired: ${(seen.get() & MCP7940NFull.SOURCE_ALARM1) != 0}")
    rtc.offInterrupt()                                                           // Unsubscribe, () → void
    rtc.disableInterrupt(both)                                                   // ALMxEN = 0, (source) → void

    // --- Battery-backed SRAM: a counter that survives VCC loss ---
    def count = (rtc.readSram(0, 1)[0] + 1) & 0xFF                               // Read SRAM, (address, length) → byte[]
    rtc.writeSram(0, [(byte) count] as byte[])                                   // Write SRAM, (address, data) → void
    println("SRAM counter: $count")

    // --- Digital trimming ---
    rtc.setTrim(10.0d, false)                                                    // +10 ppm (add clocks), (ppm, coarse) → void
    printf("trim: %.2f ppm%n", rtc.getTrim())                                    // Read trim, () → double
} finally {
    connection.close()
}
