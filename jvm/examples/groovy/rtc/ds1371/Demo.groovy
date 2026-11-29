///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Ds1371Full

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.IntConsumer

def iso = { dt -> String.format("%04d-%02d-%02dT%02d:%02d:%02dZ", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second) }

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Ds1371Full.DEFAULT_ADDRESS)            // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new Ds1371Full(connection)                                       // Create DS1371 Full driver, (connection) → Ds1371Full

    // --- A stopped oscillator means the counter is meaningless ---
    // OSF is set at first power-up and after any oscillator stop. The counter
    // has no epoch of its own, so seed it with the host's Unix time.
    if (rtc.oscillatorStopped()) {                                             // Read OSF, () → boolean
        rtc.setSeconds(System.currentTimeMillis().intdiv(1000) as long)        // Write counter, (seconds) → void
        println("oscillator was stopped - counter set from host time")
    }

    // --- Elapsed-time clock: the counter is plain Unix time ---
    10.times {
        println("${rtc.getSeconds()}  ${iso(rtc.getDatetime())}")             // Read counter, () → long; read UTC date/time, () → DateTime
        Thread.sleep(1000)
    }

    // --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
    rtc.setSquareWave(1)                                                       // Square wave, (frequencyHz) → void
    println(String.format("1 Hz square wave on SQW/INT, CONTROL=0x%02X", rtc.getControl()))  // Read CONTROL, () → int
    Thread.sleep(3000)

    // --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
    def fired = new CountDownLatch(1)
    rtc.onInterrupt({ int s -> fired.countDown() } as IntConsumer)             // Subscribe, (callback) → void
    rtc.setAlarm(5, true)                                                      // Periodic alarm, (seconds, enableInterrupt) → void
    rtc.enableInterrupt(Ds1371Full.SOURCE_ALARM)                               // Alarm mode + INTCN/AIE/WACE, (source) → void
    println(fired.await(7, TimeUnit.SECONDS) ? "alarm fired" : "alarm did not fire")
    rtc.offInterrupt()                                                         // Unsubscribe, () → void
    if ((rtc.pollInterrupt() & Ds1371Full.STATUS_ALARM) != 0) {                // Read STATUS and clear AF, () → int
        println("AF was still set - cleared")
    }
    if (rtc.alarmFlag()) rtc.clearAlarmFlag()                                  // Read AF, () → boolean; clear AF, () → void
    rtc.disableInterrupt(Ds1371Full.SOURCE_ALARM)                              // Clear AIE/WACE/INTCN, (source) → void

    // --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
    rtc.setWatchdog(2048)                                                      // Arm watchdog, (ticks) → void
    3.times {
        Thread.sleep(200)
        rtc.feedWatchdog()                                                     // Reload watchdog, () → void
        println("fed watchdog, AF = ${rtc.alarmFlag()}")
    }
    println("watchdog seed ${rtc.getWatchdog()} ticks")                        // Read counter seed (also feeds), () → int
    Thread.sleep(600)
    println("watchdog expired, AF = ${rtc.alarmFlag()}")                       // AF stays set during the 250 ms pulse
    Thread.sleep(300)
    println("after the 250 ms pulse, AF = ${rtc.alarmFlag()}")                 // AF clears itself in watchdog mode
    rtc.disableInterrupt(Ds1371Full.SOURCE_WATCHDOG)                           // Clear AIE/WACE/INTCN, (source) → void

    // --- With the counter disabled its three bytes are RAM ---
    rtc.disableAlarm()                                                         // WACE = AIE = 0, () → void
    rtc.writeRam([0xCA, 0xFE, 0x42] as byte[])                                 // Write RAM, (data[3]) → void
    println("RAM " + rtc.readRam().collect { String.format("%02X", it) }.join(" "))  // Read RAM, () → byte[3]

    // --- Stopping the oscillator halts the counter and sets OSF ---
    rtc.stopOscillator()                                                       // EOSC = 1, () → void
    Thread.sleep(1000)
    println("OSF after stop: ${rtc.oscillatorStopped()}")
    rtc.startOscillator()                                                      // EOSC = 0, () → void
    rtc.clearOscillatorFlag()                                                  // Clear OSF, () → void
    println("OSF after restart and clear: ${rtc.oscillatorStopped()}")

    // --- setDatetime takes calendar fields instead of seconds ---
    rtc.setDatetime(2027, 1, 1, 5, 0, 0, 0)                                    // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → void
    println("counter set to ${iso(rtc.getDatetime())}")
} finally {
    connection.close()
}
