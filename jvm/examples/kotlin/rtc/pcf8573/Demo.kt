///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8573Full
import it.uhde.periph.chips.rtc.PCF8573Minimal
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

// Minute alarm clock: checks whether the clock survived a power failure
// (POWF) and sets it from the host time if not, prints the time every second
// for 10 s, arms an alarm for the next full minute (hours and minutes only)
// and reports it when COMP fires, then rounds the time with adjustTime and
// restarts the seconds with resetPrescaler.

fun fmt(t: PCF8573Minimal.Time) = "%02d-%02d %02d:%02d".format(t.month, t.day, t.hour, t.minute)

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS).use { connection ->
        val rtc = PCF8573Full(connection)                                 // Create PCF8573 Full driver, (connection) → PCF8573Full

        // --- Has the clock kept time? ---
        // POWF is latched after a power failure; the counters are undefined then.
        val failed = rtc.powerFailed()                                    // Read the power-fail flag, () → Boolean
        println("power failed: $failed")
        if (failed) {
            val n = LocalDateTime.now()
            rtc.setTime(n.monthValue, n.dayOfMonth, n.hour, n.minute)     // Set the clock, (month, day, hour, minute) → Unit
            println("clock set from the host time, flags ${rtc.readFlags()}")  // Read the flags byte, () → Flags
        }

        // --- Show the time ---
        // The chip has no seconds register, so the minute changes without warning.
        repeat(10) {
            println(fmt(rtc.getTime()))                                   // Read the clock, () → Time
            Thread.sleep(1000)
        }

        // --- Alarm at the next full minute ---
        // With NODA set only hours and minutes are compared; COMP is set 4 ms
        // after the minute counter advances and stays set until cleared.
        val t = rtc.getTime()                                             // Read the clock, () → Time
        val minute = (t.minute + 1) % 60
        val hour = if (minute == 0) (t.hour + 1) % 24 else t.hour
        rtc.clearAlarmFlag()                                              // Clear the alarm flag, () → Unit
        rtc.setAlarm(t.month, t.day, hour, minute)                        // Set the alarm, (month, day, hour, minute) → Unit
        rtc.setCompareDate(false)                                         // Select date compare, (compareDate) → Unit
        println("alarm set for ${fmt(rtc.getAlarm())}")                   // Read the alarm, () → Time

        val fired = AtomicBoolean(false)
        rtc.onInterrupt({ fired.set(true) })                              // Subscribe to alarms, (callback, intPin=connection.intPin()) → Unit
        val deadline = System.currentTimeMillis() + 65_000
        while (!fired.get() && System.currentTimeMillis() < deadline) {
            if (rtc.pollInterrupt()) fired.set(true)                      // Poll & clear COMP, () → Boolean
            Thread.sleep(500)
        }
        rtc.offInterrupt()                                                // Unsubscribe, () → Unit
        println(if (fired.get()) "ALARM at ${fmt(rtc.getTime())}" else "no alarm within 65 s")
        println("alarm flag now: ${rtc.alarmFlag()}")                     // Read the alarm flag, () → Boolean
        rtc.clearAlarmFlag()                                              // Clear the alarm flag, () → Unit

        // --- Trim the time ---
        // adjustTime rounds to the nearest minute; resetPrescaler restarts the
        // seconds at 0 (call it on a known second boundary).
        rtc.adjustTime()                                                  // Round to the nearest minute, () → Unit
        rtc.resetPrescaler()                                              // Restart the seconds, () → Unit
        val after = rtc.getTime()                                         // Read the clock, () → Time
        println("after adjust: ${fmt(after)}")

        // --- Leap day ---
        // There is no year register: in a leap year write 29 February yourself on
        // 28 February before midnight. Here only the current day is rewritten.
        rtc.setDay(after.day)                                             // Write the days counter, (day 1–31) → Unit
        rtc.clearPowerFailed()                                            // Clear the power-fail flag, () → Unit
        println("done")
    }
}
