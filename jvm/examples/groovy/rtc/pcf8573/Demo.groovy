///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0

// Minute alarm clock: checks whether the clock survived a power failure
// (POWF) and sets it from the host time if not, prints the time every second
// for 10 s, arms an alarm for the next full minute (hours and minutes only)
// and reports it when COMP fires, then rounds the time with adjustTime and
// restarts the seconds with resetPrescaler.

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8573Full
import it.uhde.periph.chips.rtc.PCF8573Minimal

import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.IntConsumer

def fmt = { PCF8573Minimal.Time t -> String.format("%02d-%02d %02d:%02d", t.month, t.day, t.hour, t.minute) }

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS)
try {
    def rtc = new PCF8573Full(connection)                                // Create PCF8573 Full driver, (connection) → PCF8573Full

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    def failed = rtc.powerFailed()                                       // Read the power-fail flag, () → boolean
    println("power failed: ${failed}")
    if (failed) {
        def n = LocalDateTime.now()
        rtc.setTime(n.monthValue, n.dayOfMonth, n.hour, n.minute)        // Set the clock, (month, day, hour, minute) → void
        println("clock set from the host time, flags ${rtc.readFlags()}")  // Read the flags byte, () → Flags
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    10.times {
        println(fmt(rtc.getTime()))                                      // Read the clock, () → Time
        Thread.sleep(1000)
    }

    // --- Alarm at the next full minute ---
    // With NODA set only hours and minutes are compared; COMP is set 4 ms
    // after the minute counter advances and stays set until cleared.
    def t = rtc.getTime()                                                // Read the clock, () → Time
    int minute = (t.minute + 1) % 60
    int hour = minute == 0 ? (t.hour + 1) % 24 : t.hour
    rtc.clearAlarmFlag()                                                 // Clear the alarm flag, () → void
    rtc.setAlarm(t.month, t.day, hour, minute)                           // Set the alarm, (month, day, hour, minute) → void
    rtc.setCompareDate(false)                                            // Select date compare, (compareDate) → void
    println("alarm set for ${fmt(rtc.getAlarm())}")                      // Read the alarm, () → Time

    def fired = new AtomicBoolean(false)
    rtc.onInterrupt({ int f -> fired.set(true) } as IntConsumer)         // Subscribe to alarms, (callback) → void
    long deadline = System.currentTimeMillis() + 65_000
    while (!fired.get() && System.currentTimeMillis() < deadline) {
        if (rtc.pollInterrupt()) fired.set(true)                         // Poll & clear COMP, () → boolean
        Thread.sleep(500)
    }
    rtc.offInterrupt()                                                   // Unsubscribe, () → void
    println(fired.get() ? "ALARM at ${fmt(rtc.getTime())}" : "no alarm within 65 s")
    println("alarm flag now: ${rtc.alarmFlag()}")                        // Read the alarm flag, () → boolean
    rtc.clearAlarmFlag()                                                 // Clear the alarm flag, () → void

    // --- Trim the time ---
    // adjustTime rounds to the nearest minute; resetPrescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    rtc.adjustTime()                                                     // Round to the nearest minute, () → void
    rtc.resetPrescaler()                                                 // Restart the seconds, () → void
    def after = rtc.getTime()                                            // Read the clock, () → Time
    println("after adjust: ${fmt(after)}")

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself on
    // 28 February before midnight. Here only the current day is rewritten.
    rtc.setDay(after.day)                                                // Write the days counter, (day 1–31) → void
    rtc.clearPowerFailed()                                               // Clear the power-fail flag, () → void
    println("done")
} finally {
    connection.close()
}
