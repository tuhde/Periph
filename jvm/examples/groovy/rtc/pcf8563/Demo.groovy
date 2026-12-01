///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

// Alarm clock: checks whether the clock survived (voltage-low flag), sets it
// from the host time if not, prints the time for 10 s, arms an alarm for the
// next full minute and reports it through the interrupt callback, runs a 3 s
// one-shot countdown, then puts a 1 Hz square wave on CLKOUT for a few seconds.

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.PCF8563Full

import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.IntConsumer

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def fmt = { dt -> String.format("%04d-%02d-%02d %02d:%02d:%02d", dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second) }

def connection = new I2CConnection(bus, PCF8563Full.DEFAULT_ADDRESS)     // open I²C bus, fixed device address, (bus, address) → I2CConnection
try {
    def rtc = new PCF8563Full(connection)                                // construct Full driver, (connection) → PCF8563Full

    // --- Has the clock kept time? ---
    // VL is set at power-up and whenever VDD dropped below the low-voltage
    // threshold; the time can only be trusted again after it has been set.
    def valid = rtc.clockValid()                                         // Query clock integrity, () → boolean
    println("clock valid: $valid")
    if (!valid) {
        def now = LocalDateTime.now()
        rtc.setDatetime(now.year, now.monthValue, now.dayOfMonth, now.dayOfWeek.value % 7,
                now.hour, now.minute, now.second)                        // Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → void
        println("clock set from the host time")
    }

    // --- Show the time ---
    10.times {
        println(fmt(rtc.getDatetime()))                                  // Read calendar clock, () → DateTime
        Thread.sleep(1000)
    }

    // --- Alarm at the next full minute ---
    // The alarm has minute resolution: matching on the minute alone fires
    // once the seconds roll over to 00. Without an INT pin the callback runs
    // from a 1 s polling thread.
    def events = new AtomicInteger()
    rtc.onInterrupt({ int f -> events.updateAndGet { it | f } } as IntConsumer)  // Subscribe to interrupts, (callback) → void
    int next = (rtc.getDatetime().minute + 1) % 60                       // Read calendar clock, () → DateTime
    rtc.setAlarm(new PCF8563Full.Alarm(minute: next))                    // Configure alarm, (Alarm) → void
    rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM)                        // Enable sources, (source) → void
    println("alarm set for minute $next")
    long deadline = System.currentTimeMillis() + 65_000
    while ((events.get() & PCF8563Full.SOURCE_ALARM) == 0 && System.currentTimeMillis() < deadline) Thread.sleep(200)
    println("ALARM at ${fmt(rtc.getDatetime())}")
    rtc.disableAlarm()                                                   // Disable alarm, () → void

    // --- 3 s one-shot countdown ---
    // The timer reloads automatically; stop it after the first TF to make it
    // one-shot.
    events.set(0)
    long start = System.currentTimeMillis()
    rtc.configureTimer(3, PCF8563Full.SourceClock.HZ_1)                  // Start countdown timer, (value 1–255, sourceClock) → void
    rtc.enableInterrupt(PCF8563Full.SOURCE_TIMER)                        // Enable sources, (source) → void
    while ((events.get() & PCF8563Full.SOURCE_TIMER) == 0 && System.currentTimeMillis() - start < 5000) Thread.sleep(100)
    println("timer expired after ${System.currentTimeMillis() - start} ms")
    rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER)  // Disable sources, (source) → void
    rtc.disableTimer()                                                   // Stop timer, () → void
    rtc.offInterrupt()                                                   // Unsubscribe, () → void

    // --- 1 Hz on CLKOUT, then off ---
    // Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
    rtc.setClockOutput(1)                                                // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → void
    println("CLKOUT 1 Hz for 5 s")
    Thread.sleep(5000)
    rtc.setClockOutput(null)                                             // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → void
    println("CLKOUT off")
} finally {
    connection.close()
}
