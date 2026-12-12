///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.MCP7940NFull
import it.uhde.periph.chips.rtc.MCP7940NMinimal
import it.uhde.periph.chips.rtc.MCP7940NFull.Alarm
import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, MCP7940NMinimal.DEFAULT_ADDRESS).use { connection ->         // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = MCP7940NFull(connection)                                       // Create MCP7940N Full driver, (connection) → MCP7940NFull

        // --- Power-fail time-stamps ---
        // Read them first: writing the weekday register (setDatetime, enableBattery)
        // clears PWRFAIL and the stamps.
        if (rtc.powerFailed()) {                                                 // Read PWRFAIL, () → Boolean
            println("power failed: ${rtc.readPowerFailTimes()}")                // Read time-stamps, () → PowerFailTimes
        } else {
            println("no power failure logged")
        }

        // --- Set the clock from the host and start the oscillator ---
        val now = LocalDateTime.now()
        rtc.setDatetime(now.year, now.monthValue, now.dayOfMonth,                // Write date/time, ST = 1, (year, month, day, weekday, hour, minute, second) → Unit
            now.dayOfWeek.value % 7, now.hour, now.minute, now.second)
        rtc.enableBattery(true)                                                  // VBATEN = 1: keep time on VBAT, (on) → Unit
        var t0 = System.currentTimeMillis()
        while (!rtc.oscillatorRunning() && System.currentTimeMillis() - t0 < 5000) Thread.sleep(100)  // Read OSCRUN, () → Boolean
        println("oscillator running: ${rtc.oscillatorRunning()}")

        // --- The running clock ---
        repeat(10) {
            val dt = rtc.getDatetime()                                           // Read date/time, () → DateTime
            println("%04d-%02d-%02d %02d:%02d:%02d".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second))
            Thread.sleep(1000)
        }

        // --- Two alarms through the interrupt callback ---
        // Alarm 0 at the next full minute (minutes match), alarm 1 at the next second.
        val t = rtc.getDatetime()
        rtc.setAlarm(0, Alarm(minute = (t.minute + 1) % 60, match = AlarmMatch.MINUTES))  // Program alarm, (index, Alarm) → Unit
        rtc.setAlarm(1, Alarm(second = (t.second + 1) % 60, match = AlarmMatch.SECONDS))
        println("alarm 0: ${rtc.getAlarm(0)}")                                  // Decode alarm, (index) → AlarmStatus
        val seen = AtomicInteger()
        rtc.onInterrupt({ f -> seen.accumulateAndGet(f) { a, b -> a or b } })    // Subscribe, (callback) → Unit
        val both = MCP7940NFull.SOURCE_ALARM0 or MCP7940NFull.SOURCE_ALARM1
        rtc.enableInterrupt(both)                                                // ALMxEN = 1, SQWEN = 0, (source) → Unit
        t0 = System.currentTimeMillis()
        while (seen.get() != both && System.currentTimeMillis() - t0 < 65000) Thread.sleep(500)
        println("alarm 0 fired: ${seen.get() and MCP7940NFull.SOURCE_ALARM0 != 0} alarm 1 fired: ${seen.get() and MCP7940NFull.SOURCE_ALARM1 != 0}")
        rtc.offInterrupt()                                                       // Unsubscribe, () → Unit
        rtc.disableInterrupt(both)                                               // ALMxEN = 0, (source) → Unit

        // --- Battery-backed SRAM: a counter that survives VCC loss ---
        val count = (rtc.readSram(0, 1)[0] + 1) and 0xFF                         // Read SRAM, (address, length) → ByteArray
        rtc.writeSram(0, byteArrayOf(count.toByte()))                            // Write SRAM, (address, data) → Unit
        println("SRAM counter: $count")

        // --- Digital trimming ---
        rtc.setTrim(10.0)                                                        // +10 ppm (add clocks), (ppm, coarse=false) → Unit
        println("trim: %.2f ppm".format(rtc.getTrim()))                          // Read trim, () → Double
    }
}
