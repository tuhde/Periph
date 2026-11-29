///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Ds1371Full
import it.uhde.periph.chips.rtc.Ds1371Minimal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun iso(dt: Ds1371Minimal.DateTime): String =
    "%04d-%02d-%02dT%02d:%02d:%02dZ".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Ds1371Full.DEFAULT_ADDRESS).use { connection ->         // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = Ds1371Full(connection)                                       // Create DS1371 Full driver, (connection) → Ds1371Full

        // --- A stopped oscillator means the counter is meaningless ---
        // OSF is set at first power-up and after any oscillator stop. The counter
        // has no epoch of its own, so seed it with the host's Unix time.
        if (rtc.oscillatorStopped()) {                                         // Read OSF, () → Boolean
            rtc.setSeconds(System.currentTimeMillis() / 1000)                  // Write counter, (seconds) → Unit
            println("oscillator was stopped - counter set from host time")
        }

        // --- Elapsed-time clock: the counter is plain Unix time ---
        repeat(10) {
            println("${rtc.getSeconds()}  ${iso(rtc.getDatetime())}")          // Read counter, () → Long; read UTC date/time, () → DateTime
            Thread.sleep(1000)
        }

        // --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
        rtc.setSquareWave(1)                                                   // Square wave, (frequencyHz) → Unit
        println("1 Hz square wave on SQW/INT, CONTROL=0x%02X".format(rtc.getControl()))  // Read CONTROL, () → Int
        Thread.sleep(3000)

        // --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
        val fired = CountDownLatch(1)
        rtc.onInterrupt({ fired.countDown() })                                 // Subscribe, (callback) → Unit
        rtc.setAlarm(5, true)                                                  // Periodic alarm, (seconds, enableInterrupt) → Unit
        rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM)                           // Alarm mode + INTCN/AIE/WACE, (source) → Unit
        println(if (fired.await(7, TimeUnit.SECONDS)) "alarm fired" else "alarm did not fire")
        rtc.offInterrupt()                                                     // Unsubscribe, () → Unit
        if (rtc.pollInterrupt() and Ds1371Full.STATUS_ALARM != 0) {            // Read STATUS and clear AF, () → Int
            println("AF was still set - cleared")
        }
        if (rtc.alarmFlag()) rtc.clearAlarmFlag()                              // Read AF, () → Boolean; clear AF, () → Unit
        rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM)                          // Clear AIE/WACE/INTCN, (source) → Unit

        // --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
        rtc.setWatchdog(2048)                                                  // Arm watchdog, (ticks) → Unit
        repeat(3) {
            Thread.sleep(200)
            rtc.feedWatchdog()                                                 // Reload watchdog, () → Unit
            println("fed watchdog, AF = ${rtc.alarmFlag()}")
        }
        println("watchdog seed ${rtc.getWatchdog()} ticks")                    // Read counter seed (also feeds), () → Int
        Thread.sleep(600)
        println("watchdog expired, AF = ${rtc.alarmFlag()}")                   // AF stays set during the 250 ms pulse
        Thread.sleep(300)
        println("after the 250 ms pulse, AF = ${rtc.alarmFlag()}")             // AF clears itself in watchdog mode
        rtc.disableInterrupt(Ds1371Full.SOURCE_WATCHDOG)                       // Clear AIE/WACE/INTCN, (source) → Unit

        // --- With the counter disabled its three bytes are RAM ---
        rtc.disableAlarm()                                                     // WACE = AIE = 0, () → Unit
        rtc.writeRam(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0x42))          // Write RAM, (data[3]) → Unit
        println("RAM ${rtc.readRam().joinToString(" ") { "%02X".format(it) }}") // Read RAM, () → ByteArray

        // --- Stopping the oscillator halts the counter and sets OSF ---
        rtc.stopOscillator()                                                   // EOSC = 1, () → Unit
        Thread.sleep(1000)
        println("OSF after stop: ${rtc.oscillatorStopped()}")
        rtc.startOscillator()                                                  // EOSC = 0, () → Unit
        rtc.clearOscillatorFlag()                                              // Clear OSF, () → Unit
        println("OSF after restart and clear: ${rtc.oscillatorStopped()}")

        // --- setDatetime takes calendar fields instead of seconds ---
        rtc.setDatetime(2027, 1, 1, 5, 0, 0, 0)                                // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → Unit
        println("counter set to ${iso(rtc.getDatetime())}")
    }
}
