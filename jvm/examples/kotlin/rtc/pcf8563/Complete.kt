///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8563Full
import it.uhde.periph.chips.rtc.PCF8563Minimal

/** Exercises every method of the PCF8563 Full driver. */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, PCF8563Minimal.DEFAULT_ADDRESS).use { connection ->     // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = PCF8563Full(connection)                                   // construct Full driver, (connection) → PCF8563Full
                                                                            // reads the control registers as a bus check; no writes

        rtc.setDatetime(2026, 9, 23, 3, 14, 30, 0)                          // Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → Unit
                                                                            // one burst 0x02–0x08; clears VL, C = 0
        val dt = rtc.getDatetime()                                          // Read calendar clock, () → DateTime
                                                                            // one burst read; the counters are frozen during the access
        val valid = rtc.clockValid()                                        // Query clock integrity, () → Boolean
                                                                            // false after power-up or a brown-out (VL = 1)
        rtc.clearVl()                                                       // Clear voltage-low flag, () → Unit
                                                                            // rewrites the seconds value unchanged
        rtc.stop()                                                          // Stop the clock, () → Unit
                                                                            // STOP = 1; CLKOUT at 32.768 kHz keeps running
        rtc.start()                                                         // Release the clock, () → Unit

        rtc.setAlarm(PCF8563Full.Alarm(minute = 0, hour = 9))               // Configure alarm, (Alarm(minute, hour, day, weekday); null = ignored) → Unit
                                                                            // fires daily at 09:00
        val alarm = rtc.getAlarm()                                          // Read alarm, () → Alarm
                                                                            // disabled fields decode as null
        val af = rtc.alarmFlag()                                            // Read alarm flag, () → Boolean
        rtc.clearAlarmFlag()                                                // Clear alarm flag, () → Unit
                                                                            // writes AF = 0 and TF = 1 (unchanged)
        rtc.disableAlarm()                                                  // Disable alarm, () → Unit
                                                                            // all AE_x = 1 and AIE = 0

        rtc.configureTimer(10, PCF8563Full.SourceClock.HZ_1, pulsed = false) // Start countdown timer, (value 1–255, sourceClock, pulsed=false) → Unit
                                                                            // 10 / 1 Hz = 10 s period, then TF is set
        val remaining = rtc.readTimer()                                     // Read timer counter, () → Int
                                                                            // live value, read twice until consistent
        val tf = rtc.timerFlag()                                            // Read timer flag, () → Boolean
        rtc.clearTimerFlag()                                                // Clear timer flag, () → Unit
        rtc.disableTimer()                                                  // Stop timer, () → Unit
                                                                            // TE = 0, TD = 11 (1/60 Hz) for power saving

        rtc.setClockOutput(1)                                               // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → Unit
                                                                            // 1 Hz square wave on the open-drain CLKOUT pin
        rtc.setClockOutput(null)                                            // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → Unit
                                                                            // null = high impedance, saves power
        rtc.setCentury(0)                                                   // Write century bit, (value 0|1) → Unit
                                                                            // toggled by the chip at the 99 → 00 rollover

        rtc.onInterrupt({ flags -> println("interrupt flags=0x%02X".format(flags)) })  // Subscribe to interrupts, (callback, intPin=connection.intPin()) → Unit
                                                                            // falls back to 1 s polling when no INT pin is wired
        rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM or PCF8563Full.SOURCE_TIMER)   // Enable sources, (source) → Unit
                                                                            // sets AIE and TIE
        val flags = rtc.pollInterrupt()                                     // Poll & clear flags, () → Int
                                                                            // returns AF/TF and clears the ones that were set
        rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM or PCF8563Full.SOURCE_TIMER)  // Disable sources, (source) → Unit
        rtc.offInterrupt()                                                  // Unsubscribe, () → Unit

        println("%04d-%02d-%02d %02d:%02d:%02d valid=%b".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, valid))
        println("alarm $alarm af=$af timer=$remaining tf=$tf flags=0x%02X".format(flags))
    }
}
