///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.MCP7940NFull
import it.uhde.periph.chips.rtc.MCP7940NMinimal
import it.uhde.periph.chips.rtc.MCP7940NFull.Alarm
import it.uhde.periph.chips.rtc.MCP7940NFull.AlarmMatch

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, MCP7940NMinimal.DEFAULT_ADDRESS).use { connection ->         // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = MCP7940NFull(connection)                                       // Create MCP7940N Full driver, (connection) → MCP7940NFull
                                                                                 // reads RTCSEC/RTCWKDAY; no writes

        val failed = rtc.powerFailed()                                           // Read PWRFAIL, () → Boolean
        val stamps = rtc.readPowerFailTimes()                                    // Read time-stamps, () → PowerFailTimes
                                                                                 // month, day, hour, minute; zero when PWRFAIL is clear
        rtc.clearPowerFail()                                                     // PWRFAIL = 0, () → Unit
                                                                                 // also resets the time-stamps

        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)                                 // Write date/time, (year, month, day, weekday, hour, minute, second) → Unit
                                                                                 // 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
        val dt = rtc.getDatetime()                                               // Read date/time, () → DateTime
        val leap = rtc.isLeapYear()                                              // Read LPYR, () → Boolean

        rtc.enableBattery(true)                                                  // VBATEN, (on) → Unit
                                                                                 // without it the clock stops when VCC fails
        rtc.stopOscillator()                                                     // ST = 0, () → Unit
        rtc.startOscillator()                                                    // ST = 1, () → Unit
        val running = rtc.oscillatorRunning()                                    // Read OSCRUN, () → Boolean

        rtc.setAlarm(0, Alarm(second = 30, hour = 12, weekday = 5))              // Program alarm, (index, Alarm(second, minute, hour, weekday, date=1, month=1, match=ALL, activeHigh=false)) → Unit
                                                                                 // clears ALMxIF and sets ALMxEN; match selects the compared fields
        rtc.setAlarm(1, Alarm(minute = 15, match = AlarmMatch.MINUTES, activeHigh = true))  // activeHigh sets ALMPOL, shared by both alarms
        val alarm0 = rtc.getAlarm(0)                                             // Decode alarm, (index) → AlarmStatus
        val flag = rtc.alarmFlag(0)                                              // Read ALMxIF, (index) → Boolean
        rtc.clearAlarmFlag(0)                                                    // ALMxIF = 0, (index) → Unit
        rtc.disableAlarm(1)                                                      // ALMxEN = 0, (index) → Unit

        rtc.setSquareWave(1)                                                     // MFP square wave, (frequencyHz: 1/4096/8192/32768/64/null) → Unit
                                                                                 // clears both alarm enables; 64 = coarse-trim output
        rtc.setSquareWave(null)                                                  // SQWEN = 0
        rtc.disableAlarm(0)
        rtc.setOutput(true)                                                      // MFP general-purpose output, (level) → Unit
                                                                                 // only with SQWEN = 0 and both alarms off

        rtc.setTrim(10.0)                                                        // Digital trim, (ppm, coarse=false) → Unit
                                                                                 // ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
        val trim = rtc.getTrim()                                                 // Read trim, () → Double ppm
        rtc.useExternalClock(false)                                              // EXTOSC, (on) → Unit

        rtc.writeSram(0, "Periph".toByteArray())                                 // Write SRAM, (address: 0..63, data) → Unit
        val sram = rtc.readSram(0, 6)                                            // Read SRAM, (address, length) → ByteArray

        rtc.onInterrupt({ f -> println("alarm flags 0x%02X".format(f)) })        // Subscribe, (callback, intPin = connection.intPin()) → Unit
                                                                                 // MFP edge per ALMPOL, else 1 s polling thread
        val both = MCP7940NFull.SOURCE_ALARM0 or MCP7940NFull.SOURCE_ALARM1
        rtc.enableInterrupt(both)                                                // ALMxEN = 1, SQWEN = 0, (source) → Unit
        val flags = rtc.pollInterrupt()                                          // Read and clear alarm flags, () → Int
        rtc.disableInterrupt(both)                                               // ALMxEN = 0, (source) → Unit
        rtc.offInterrupt()                                                       // Unsubscribe, () → Unit

        println("power failed $failed $stamps")
        println("datetime $dt leap $leap running $running alarm0 $alarm0 flag $flag")
        println("trim %.2f ppm sram %s flags 0x%02X".format(trim, String(sram), flags))
    }
}
