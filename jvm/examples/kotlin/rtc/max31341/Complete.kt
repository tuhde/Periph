///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Max31341Full
import it.uhde.periph.chips.rtc.Max31341Minimal

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Max31341Minimal.DEFAULT_ADDRESS).use { connection ->         // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = Max31341Full(connection)                                       // Create MAX31341 Full driver, (connection) → Max31341Full
                                                                                // checks REVID, leaves reset and starts the oscillator if needed

        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)                                // Write date/time, (year, month, day, weekday, hour, minute, second) → Unit
                                                                                // one burst, then Set_RTC pulse (10 ms); runs one second later
        val dt = rtc.getDatetime()                                              // Read date/time, () → DateTime
        val rev = rtc.revision()                                                // Read REVID, () → Int

        val stopped = rtc.oscillatorStopped()                                   // Read and consume OSF, () → Boolean
                                                                                // Int_status_reg clears on read; other flags are kept
        rtc.stopOscillator()                                                    // OSCONZ = 1, () → Unit
        rtc.startOscillator()                                                   // OSCONZ = 0, () → Unit
        rtc.softReset()                                                         // SWRSTN 0 → 1, () → Unit

        rtc.setAlarm(1, Max31341Full.Alarm(second = 30, minute = 0, hour = 12)) // Program alarm, (index, Alarm(second, minute, hour, day, date)) → Unit
                                                                                // null fields are masked; also sets A1IE/A2IE
        rtc.setAlarm(2, Max31341Full.Alarm(minute = 0, hour = 7, day = 1))      // Alarm 2 has no seconds; day = weekday match, date = day of month
        val alarm1 = rtc.getAlarm(1)                                            // Decode alarm, (index) → Alarm
        val flag = rtc.alarmFlag(1)                                             // Read and consume A1F/A2F, (index) → Boolean
        rtc.disableAlarm(2)                                                     // A2IE = 0, (index) → Unit
        val flags = rtc.clearFlags()                                            // Read all flags and drop them, () → Int

        rtc.setTimer(32, 16, repeat = true)                                     // Countdown, (count 1..255, frequencyHz 1024/256/64/16, repeat=false) → Unit
                                                                                // TIF every 32 / 16 Hz = 2 s
        rtc.pauseTimer()                                                        // TPAUSE = 1, () → Unit
        val count = rtc.readTimer()                                             // Read Timer_Count, () → Int
        rtc.resumeTimer()                                                       // TPAUSE = 0, () → Unit
        rtc.stopTimer()                                                         // TE = 0, () → Unit

        rtc.setSquareWave(1)                                                    // Square wave on INTB/CLKOUT, (frequencyHz 1/4096/8192/32768/null) → Unit
                                                                                // null = INTCN 1 (INTB carries interrupts)
        rtc.setExternalClock(null)                                              // Sync input on INTA/CLKIN, (frequencyHz 1/50/60/32768/null) → Unit
                                                                                // null = internal oscillator

        rtc.setComparator(2.0, rising = false)                                  // AIN comparator, (thresholdV 1.3/1.7/2.0/2.2, rising=false) → Unit
        rtc.setPowerManagement(null)                                            // AIN = backup supply, (manualBackup null/true/false) → Unit
                                                                                // null = automatic switch-over; analog flag = power fail
        rtc.setTrickleCharger(null)                                             // Trickle charger, (resistorKohm 3/6/11/null, diode=false) → Unit
                                                                                // null = off; only enable with a rechargeable cell on AIN
        rtc.setDigitalInterruptPolarity(true)                                   // D1 edge, (rising) → Unit
        rtc.setTimeout(true)                                                    // I²C bus timeout, (enabled) → Unit

        rtc.enterDataRetention()                                                // DATA_RETEN = 1, OSCONZ = 1, () → Unit
                                                                                // 5 nA; clock stops, RAM and registers are kept
        rtc.exitDataRetention()                                                 // DATA_RETEN = 0, OSCONZ = 0, () → Unit

        rtc.writeRam(0, "Periph".toByteArray())                                 // Write RAM, (address 0..63, data) → Unit
        val ram = rtc.readRam(0, 6)                                             // Read RAM, (address, length) → ByteArray

        rtc.onInterrupt({ status -> println("interrupt status 0x%02X".format(status)) }) // Subscribe, (callback, intPin=connection.intPin()) → Unit
                                                                                // intPin edge if wired, else a 5 ms polling thread
        rtc.enableInterrupt(Max31341Full.SOURCE_ALARM1 or Max31341Full.SOURCE_TIMER)  // Int_en bits + INTCN = 1, (source) → Unit
        val status = rtc.pollInterrupt()                                        // Read and clear flags, () → Int
        rtc.disableInterrupt(Max31341Full.SOURCE_ALARM1 or Max31341Full.SOURCE_TIMER) // Clear Int_en bits, (source) → Unit
        rtc.offInterrupt()                                                      // Unsubscribe, () → Unit

        println("$dt revision $rev osf $stopped alarm1 $alarm1 flag $flag flags 0x%02X".format(flags))
        println("timer $count ram ${String(ram)} status 0x%02X".format(status))
    }
}
