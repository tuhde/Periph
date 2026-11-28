///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-kotlin:1.6.0

// Backup clock: checks the oscillator-fail flag and seeds the clock from the host time on first
// use, prints the time for 10 s, trims the oscillator by +12.2 ppm, outputs the 1 Hz calibration
// signal on IRQ for 5 s, and invites you to pull VCC to watch the clock keep running from the
// backup supply. Pass --supercap to enable the trickle charger (only with a supercap).

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.BQ32000Full
import it.uhde.periph.chips.rtc.BQ32000Minimal

fun show(rtc: BQ32000Full) {
    val dt = rtc.getDatetime()                                                  // Read calendar clock, () → DateTime
    println("%04d-%02d-%02d %02d:%02d:%02d".format(dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second))
}

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1
    val supercap = "--supercap" in args
    I2CConnection(bus, BQ32000Minimal.DEFAULT_ADDRESS).use { connection ->      // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = BQ32000Full(connection)                                       // Create BQ32000 Full driver, (connection) → BQ32000Full

        // --- Is the stored time valid? ---
        // OF is always set after the very first power-up and after any oscillator dropout. Then the
        // oscillator is force-started (STOP 1 → 0) and the clock seeded from the host time;
        // setDatetime also clears OF.
        val failed = rtc.oscillatorFailed()                                     // Query oscillator-fail flag, () → boolean
        println("oscillatorFailed: $failed")
        if (failed) {
            rtc.stopOscillator()                                                // Stop the oscillator, () → void
            rtc.startOscillator()                                               // Start the oscillator, () → void
            val t = java.time.LocalDateTime.now()
            rtc.setDatetime(t.year, t.monthValue, t.dayOfMonth, t.dayOfWeek.value % 7, // Set calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → void
                t.hour, t.minute, t.second)
            println("clock seeded from host time")
        }

        // --- Watch it tick ---
        repeat(10) {
            show(rtc)
            Thread.sleep(1000)
        }

        // --- Trim the crystal ---
        // +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm = +12.21 ppm). Verify the
        // direction with a frequency counter on the 1 Hz output.
        rtc.setCalibration(12.2)                                                // Set calibration, (ppm −126.5…+63.5) → void
        println("calibration: %.2f ppm".format(rtc.getCalibration()))           // Read calibration, () → double ppm

        // --- 1 Hz calibration signal on IRQ for 5 s ---
        // Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz output includes the
        // ppm adjustment; 512 Hz would not.
        rtc.setCalibrationOutput(1)                                             // Output test signal on IRQ, (hz 512|1|null) → void
        Thread.sleep(5000)
        rtc.setCalibrationOutput(null)                                          // Turn the test signal off, (null) → void

        // --- Optional: charge a supercap ---
        if (supercap) {
            rtc.enableTrickleCharge(false)                                      // Enable trickle charger, (fetBypass) → void
            println("trickle charger enabled (supercap)")
        }

        // --- Backup switchover ---
        // Manual step: disconnect VCC for a few seconds while VBACK (coin cell or supercap) stays
        // connected, then reconnect it. The clock keeps running; wait > 1 s after VCC returns before
        // trusting the registers.
        println("disconnect VCC briefly now, then reconnect it ...")
        Thread.sleep(16100)
        show(rtc)
    }
}
