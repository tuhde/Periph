///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-kotlin:1.6.0
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Ds1371Full

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Ds1371Full.DEFAULT_ADDRESS).use { connection ->         // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = Ds1371Full(connection)                                       // Create DS1371 Full driver, (connection) → Ds1371Full

        rtc.setSeconds(1798761600L)                                            // Write 32-bit counter, (seconds) → Unit
                                                                               // one 4-byte write; resets the divider chain and clears OSF
        val seconds = rtc.getSeconds()                                         // Read 32-bit counter, () → Long s
        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)                               // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → Unit
                                                                               // converted to Unix seconds; weekday is only range-checked
        val dt = rtc.getDatetime()                                             // Read UTC date/time, () → DateTime

        val stopped = rtc.oscillatorStopped()                                  // Read oscillator stop flag, () → Boolean
        rtc.clearOscillatorFlag()                                              // Clear OSF, () → Unit
        rtc.stopOscillator()                                                   // Stop oscillator (EOSC = 1), () → Unit
                                                                               // low-power standby; the counter halts and OSF is set
        rtc.startOscillator()                                                  // Start oscillator (EOSC = 0), () → Unit
        val control = rtc.getControl()                                         // Read CONTROL, () → Int

        rtc.setSquareWave(1)                                                   // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768/null) → Unit
                                                                               // INTCN = 0; null selects interrupt mode with AIE = 0 (pin idle)

        rtc.disableAlarm()                                                     // Disable counter (WACE = AIE = 0), () → Unit
        rtc.writeRam(byteArrayOf(0x12, 0x34, 0x56))                            // Write the 3 counter bytes as RAM, (data[3]) → Unit
        val ram = rtc.readRam()                                                // Read the 3 counter bytes as RAM, () → ByteArray

        rtc.setAlarm(5, true)                                                  // Periodic alarm, (seconds: 1..16777215, enableInterrupt = true) → Unit
                                                                               // AF is set every 5 s; SQW/INT low until AF is cleared
        val flag = rtc.alarmFlag()                                             // Read AF, () → Boolean
        rtc.clearAlarmFlag()                                                   // Clear AF, () → Unit

        rtc.setWatchdog(2048)                                                  // Arm watchdog, (ticks: 1..16777215) → Unit
                                                                               // timeout = ticks / 4096 s = 0.5 s; WDS must be low
        rtc.feedWatchdog()                                                     // Reload watchdog, () → Unit
        val ticks = rtc.getWatchdog()                                          // Read counter seed, () → Int
                                                                               // reading the counter also reloads the watchdog

        rtc.onInterrupt({ status -> println("alarm status 0x%02X".format(status)) })  // Subscribe to interrupts, (callback, intPin = connection.intPin()) → Unit
                                                                               // callback gets the pre-clear STATUS byte when AF was set
        rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM)                           // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → Unit
        val status = rtc.pollInterrupt()                                       // Read STATUS and clear AF, () → Int
        rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM)                          // Clear AIE, WACE and INTCN, (source) → Unit
        rtc.offInterrupt()                                                     // Unsubscribe, () → Unit

        println("seconds $seconds $dt osf $stopped control 0x%02X".format(control))
        println("ram ${ram.joinToString { "%02X".format(it) }} af $flag watchdog $ticks status 0x%02X".format(status))
    }
}
