///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Max31341Full
import it.uhde.periph.chips.rtc.Max31341Minimal

fun fmt(dt: Max31341Minimal.DateTime): String =
    "%04d-%02d-%02d %02d:%02d:%02d".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Max31341Minimal.DEFAULT_ADDRESS).use { connection ->         // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = Max31341Full(connection)                                       // Create MAX31341 Full driver, (connection) → Max31341Full
        println("MAX31341 revision ${rtc.revision()}")                         // Read REVID, () → Int

        // --- A stopped oscillator means the time is not valid ---
        // OSF is set after the first power-up; the chip comes out of reset with the
        // oscillator off, which the constructor fixes. Set a known time once.
        if (rtc.oscillatorStopped()) {                                          // Read and consume OSF, () → Boolean
            rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)                            // Write date/time, (year, month, day, weekday, hour, minute, second) → Unit
            println("oscillator had stopped - clock set")
        }
        rtc.clearFlags()                                                        // Drop stale flags, () → Int
        rtc.setTimeout(true)                                                    // Keep the I²C bus timeout, (enabled) → Unit

        // --- The running clock ---
        repeat(10) {
            println(fmt(rtc.getDatetime()))                                     // Read date/time, () → DateTime
            Thread.sleep(1000)
        }

        // --- Alarm 1 five seconds ahead (hour, minute and second match) ---
        val now = rtc.getDatetime()
        val total = now.hour * 3600 + now.minute * 60 + now.second + 5
        rtc.setAlarm(1, Max31341Full.Alarm(total % 60, total / 60 % 60, total / 3600 % 24)) // Program alarm, (index, Alarm) → Unit
        println("alarm 1 set: ${rtc.getAlarm(1)}")                             // Decode alarm, (index) → Alarm
        var fired = false
        rtc.onInterrupt({ status -> if (status and Max31341Full.SOURCE_ALARM1 != 0) fired = true }) // Subscribe, (callback) → Unit
        rtc.enableInterrupt(Max31341Full.SOURCE_ALARM1)                         // A1IE + INTCN = 1, (source) → Unit
        for (i in 0 until 16) {
            if (fired) break
            val status = rtc.pollInterrupt()                                    // Read and clear flags, () → Int
            println("flags 0x%02X".format(status))
            if (status and Max31341Full.SOURCE_ALARM1 != 0) fired = true
            Thread.sleep(500)
        }
        println(if (fired) "alarm 1 fired" else "alarm 1 did not fire")
        rtc.offInterrupt()                                                      // Unsubscribe, () → Unit
        rtc.disableInterrupt(Max31341Full.SOURCE_ALARM1)                        // Clear A1IE, (source) → Unit
        rtc.disableAlarm(1)                                                     // A1IE = 0, (index) → Unit
        println("alarm 1 flag now ${rtc.alarmFlag(1)}")                        // Read and consume A1F, (index) → Boolean

        // --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
        rtc.setTimer(32, 16, repeat = true)                                     // Countdown, (count, frequencyHz, repeat) → Unit
        repeat(3) {
            Thread.sleep(2100)
            val flags = rtc.clearFlags()
            println("timer flag ${flags and Max31341Full.SOURCE_TIMER != 0} count ${rtc.readTimer()}") // Read Timer_Count, () → Int
        }
        rtc.pauseTimer()                                                        // TPAUSE = 1, () → Unit
        val held = rtc.readTimer()
        Thread.sleep(1000)
        println("paused at $held -> still ${rtc.readTimer()}")
        rtc.resumeTimer()                                                       // TPAUSE = 0, () → Unit
        rtc.stopTimer()                                                         // TE = 0, () → Unit

        // --- 1 Hz square wave on INTB/CLKOUT ---
        rtc.setExternalClock(null)                                              // Internal oscillator, (frequencyHz) → Unit
        rtc.setSquareWave(1)                                                    // Square wave, (frequencyHz) → Unit
        println("1 Hz square wave on INTB/CLKOUT")
        Thread.sleep(3000)

        // --- 64 bytes of RAM ---
        rtc.writeRam(0, "hello MAX31341".toByteArray())                         // Write RAM, (address, data) → Unit
        println("RAM: ${String(rtc.readRam(0, 14))}")                          // Read RAM, (address, length) → ByteArray

        // --- Backup supply on AIN ---
        // Only with a super-capacitor or rechargeable cell on AIN: power management
        // with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
        val supercapAttached = false
        if (supercapAttached) {
            rtc.setPowerManagement(null)                                        // D_MODE = 01, automatic, (manualBackup) → Unit
            rtc.setTrickleCharger(3)                                            // 3 kΩ + Schottky, (resistorKohm, diode) → Unit
        } else {
            rtc.setTrickleCharger(null)                                         // Charger off
            println("trickle charger skipped (no super-capacitor)")
        }

        // --- Analog comparator and digital input ---
        // Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
        rtc.setComparator(1.7, rising = false)                                  // D_MODE = 00, BREF, AIP, (thresholdV, rising) → Unit
        rtc.setDigitalInterruptPolarity(false)                                  // D1 falling edge, (rising) → Unit
        rtc.clearFlags()
        Thread.sleep(3000)
        val flags = rtc.clearFlags()
        println("analog flag ${flags and Max31341Full.SOURCE_ANALOG != 0} digital flag ${flags and Max31341Full.SOURCE_DIGITAL != 0}")

        // --- Data retention: 5 nA, the clock stops ---
        val before = rtc.getDatetime()
        rtc.enterDataRetention()                                                // DATA_RETEN, then OSCONZ, () → Unit
        Thread.sleep(2000)
        rtc.exitDataRetention()                                                 // back to normal operation, () → Unit
        println("before ${fmt(before)} after ${fmt(rtc.getDatetime())}")

        // --- Stopping the oscillator sets OSF ---
        rtc.stopOscillator()                                                    // OSCONZ = 1, () → Unit
        Thread.sleep(1000)
        rtc.startOscillator()                                                   // OSCONZ = 0, () → Unit
        println("OSF after stop/start: ${rtc.oscillatorStopped()}")
        rtc.softReset()                                                         // SWRSTN 0 → 1, () → Unit
    }
}
