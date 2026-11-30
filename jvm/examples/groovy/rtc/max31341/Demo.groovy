///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.Max31341Full

import java.util.function.IntConsumer

static String fmt(dt) {
    String.format("%04d-%02d-%02d %02d:%02d:%02d", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second)
}

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Max31341Full.DEFAULT_ADDRESS)            // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new Max31341Full(connection)                                       // Create MAX31341 Full driver, (connection) → Max31341Full
    println("MAX31341 revision ${rtc.revision()}")                             // Read REVID, () → int

    // --- A stopped oscillator means the time is not valid ---
    // OSF is set after the first power-up; the chip comes out of reset with the
    // oscillator off, which the constructor fixes. Set a known time once.
    if (rtc.oscillatorStopped()) {                                              // Read and consume OSF, () → boolean
        rtc.setDatetime(2027, 1, 1, 5, 12, 0, 0)                                // Write date/time, (year, month, day, weekday, hour, minute, second) → void
        println("oscillator had stopped - clock set")
    }
    rtc.clearFlags()                                                            // Drop stale flags, () → int
    rtc.setTimeout(true)                                                        // Keep the I²C bus timeout, (enabled) → void

    // --- The running clock ---
    10.times {
        println(fmt(rtc.getDatetime()))                                         // Read date/time, () → DateTime
        Thread.sleep(1000)
    }

    // --- Alarm 1 five seconds ahead (hour, minute and second match) ---
    def now = rtc.getDatetime()
    int total = now.hour * 3600 + now.minute * 60 + now.second + 5
    rtc.setAlarm(1, new Max31341Full.Alarm(second: total % 60, minute: total.intdiv(60) % 60,
            hour: total.intdiv(3600) % 24))                                     // Program alarm, (index, Alarm) → void
    println("alarm 1 set: ${rtc.getAlarm(1)}")                                 // Decode alarm, (index) → Alarm
    boolean fired = false
    rtc.onInterrupt({ int status ->                                             // Subscribe, (callback) → void
        if ((status & Max31341Full.SOURCE_ALARM1) != 0) fired = true
    } as IntConsumer)
    rtc.enableInterrupt(Max31341Full.SOURCE_ALARM1)                             // A1IE + INTCN = 1, (source) → void
    for (int i = 0; i < 16 && !fired; i++) {
        int status = rtc.pollInterrupt()                                        // Read and clear flags, () → int
        println(String.format("flags 0x%02X", status))
        if ((status & Max31341Full.SOURCE_ALARM1) != 0) fired = true
        Thread.sleep(500)
    }
    println(fired ? "alarm 1 fired" : "alarm 1 did not fire")
    rtc.offInterrupt()                                                          // Unsubscribe, () → void
    rtc.disableInterrupt(Max31341Full.SOURCE_ALARM1)                            // Clear A1IE, (source) → void
    rtc.disableAlarm(1)                                                         // A1IE = 0, (index) → void
    println("alarm 1 flag now ${rtc.alarmFlag(1)}")                            // Read and consume A1F, (index) → boolean

    // --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
    rtc.setTimer(32, 16, true)                                                  // Countdown, (count, frequencyHz, repeat) → void
    3.times {
        Thread.sleep(2100)
        int flags = rtc.clearFlags()
        println("timer flag ${(flags & Max31341Full.SOURCE_TIMER) != 0} count ${rtc.readTimer()}") // Read Timer_Count, () → int
    }
    rtc.pauseTimer()                                                            // TPAUSE = 1, () → void
    int held = rtc.readTimer()
    Thread.sleep(1000)
    println("paused at $held -> still ${rtc.readTimer()}")
    rtc.resumeTimer()                                                           // TPAUSE = 0, () → void
    rtc.stopTimer()                                                             // TE = 0, () → void

    // --- 1 Hz square wave on INTB/CLKOUT ---
    rtc.setExternalClock(null)                                                  // Internal oscillator, (frequencyHz) → void
    rtc.setSquareWave(1)                                                        // Square wave, (frequencyHz) → void
    println("1 Hz square wave on INTB/CLKOUT")
    Thread.sleep(3000)

    // --- 64 bytes of RAM ---
    rtc.writeRam(0, 'hello MAX31341'.bytes)                                     // Write RAM, (address, data) → void
    println("RAM: ${new String(rtc.readRam(0, 14))}")                          // Read RAM, (address, length) → byte[]

    // --- Backup supply on AIN ---
    // Only with a super-capacitor or rechargeable cell on AIN: power management
    // with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
    boolean supercapAttached = false
    if (supercapAttached) {
        rtc.setPowerManagement(null)                                            // D_MODE = 01, automatic, (manualBackup) → void
        rtc.setTrickleCharger(3, false)                                         // 3 kΩ + Schottky, (resistorKohm, diode) → void
    } else {
        rtc.setTrickleCharger(null, false)                                      // Charger off
        println("trickle charger skipped (no super-capacitor)")
    }

    // --- Analog comparator and digital input ---
    // Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
    rtc.setComparator(1.7d, false)                                              // D_MODE = 00, BREF, AIP, (thresholdV, rising) → void
    rtc.setDigitalInterruptPolarity(false)                                      // D1 falling edge, (rising) → void
    rtc.clearFlags()
    Thread.sleep(3000)
    int flags = rtc.clearFlags()
    println("analog flag ${(flags & Max31341Full.SOURCE_ANALOG) != 0} digital flag ${(flags & Max31341Full.SOURCE_DIGITAL) != 0}")

    // --- Data retention: 5 nA, the clock stops ---
    def before = rtc.getDatetime()
    rtc.enterDataRetention()                                                    // DATA_RETEN, then OSCONZ, () → void
    Thread.sleep(2000)
    rtc.exitDataRetention()                                                     // back to normal operation, () → void
    println("before ${fmt(before)} after ${fmt(rtc.getDatetime())}")

    // --- Stopping the oscillator sets OSF ---
    rtc.stopOscillator()                                                        // OSCONZ = 1, () → void
    Thread.sleep(1000)
    rtc.startOscillator()                                                       // OSCONZ = 0, () → void
    println("OSF after stop/start: ${rtc.oscillatorStopped()}")
    rtc.softReset()                                                             // SWRSTN 0 → 1, () → void
} finally {
    connection.close()
}
