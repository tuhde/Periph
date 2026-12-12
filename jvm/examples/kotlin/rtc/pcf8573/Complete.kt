///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8573Full
import it.uhde.periph.chips.rtc.PCF8573Minimal

// Exercises every public method of the PCF8573 Full driver.
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, PCF8573Minimal.DEFAULT_ADDRESS).use { connection ->  // open I²C bus, (bus, address 0x68) → I2CConnection
        val rtc = PCF8573Full(connection)                                 // Create PCF8573 Full driver, (connection) → PCF8573Full
                                                                          // no bus access in the constructor

        rtc.setTime(9, 23, 14, 30)                                        // Set the clock, (month 1–12, day 1–31, hour 0–23, minute 0–59) → Unit
                                                                          // one execute-address write, then prescaler reset; clears POWF
        val now = rtc.getTime()                                           // Read the clock, () → Time
                                                                          // no seconds, weekday or year on this chip
        val failed = rtc.powerFailed()                                    // Read the power-fail flag, () → Boolean
                                                                          // latched; the counters are undefined after a power failure
        rtc.clearPowerFailed()                                            // Clear the power-fail flag, () → Unit
                                                                          // rewrites the time counter unchanged
        val flags = rtc.readFlags()                                       // Read the flags byte, () → Flags(noda, comp, powf, secLevel, minLevel)
                                                                          // secLevel / minLevel are the SEC and MIN output levels

        rtc.setAlarm(9, 24, 7, 0)                                         // Set the alarm, (month, day, hour, minute) → Unit
                                                                          // compared with the time counter once per minute
        val alarm = rtc.getAlarm()                                        // Read the alarm, () → Time
        rtc.setCompareDate(false)                                         // Select date compare, (compareDate) → Unit
                                                                          // false sets NODA: hours and minutes only, every day
        val alarmSet = rtc.alarmFlag()                                    // Read the alarm flag, () → Boolean
                                                                          // COMP; the COMP output is high while it is set
        rtc.clearAlarmFlag()                                              // Clear the alarm flag, () → Unit
                                                                          // control 0x60

        rtc.adjustTime()                                                  // Round to the nearest minute, () → Unit
                                                                          // seconds < 30: −seconds, ≥ 30: carry into the minutes
        rtc.resetPrescaler()                                              // Restart the seconds, () → Unit
                                                                          // seconds count from 0, no minute carry
        rtc.setDay(29)                                                    // Write the days counter, (day 1–31) → Unit
                                                                          // inserts 29 February in a leap year

        rtc.onInterrupt({ f -> println("alarm, flags=0x%02X".format(f)) })  // Subscribe to alarms, (callback, intPin=connection.intPin()) → Unit
                                                                          // COMP rising edge, or 1 s polling without a pin
        val fired = rtc.pollInterrupt()                                   // Poll & clear COMP, () → Boolean
        rtc.offInterrupt()                                                // Unsubscribe, () → Unit

        println("time $now power failed $failed flags $flags")
        println("alarm $alarm comp $alarmSet fired $fired")
    }
}
