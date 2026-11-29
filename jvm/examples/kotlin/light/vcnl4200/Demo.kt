///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Vcnl4200Full
import it.uhde.periph.chips.light.Vcnl4200Minimal

/**
 * Presence-activated display light: prints the ID and settings, reads proximity and lux
 * every 0.2 s for 10 s, calibrates the cancellation with nothing in front of the sensor,
 * reports close/away and room-light events for 15 s, steps through the ALS integration
 * times, the PS resolutions and IRED currents, shows active-force mode and the logic
 * output, then powers both sensors down.
 */

const val ALL = Vcnl4200Minimal.SOURCE_PS_CLOSE or Vcnl4200Minimal.SOURCE_PS_AWAY or
    Vcnl4200Minimal.SOURCE_ALS_HIGH or Vcnl4200Minimal.SOURCE_ALS_LOW

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Vcnl4200Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x51) → I2CConnection
        val sensor = Vcnl4200Full(connection)                                                      // construct driver, (connection) → Vcnl4200Full
        println("ID 0x%04X".format(sensor.deviceId()))                                             // Read the ID register, () → int
        println("ALS integration " + sensor.getAlsIntegrationTime() + " ms")                       // ALS integration time, () → int ms

        /* Live readings: move a hand towards the sensor. The proximity count rises as
           more IRED light is reflected; the lux value follows the room light. */
        for (i in 0 until 50) {
            val p = sensor.readProximity()                                                         // Read proximity, () → int counts
            val lx = sensor.readLux()                                                              // Read ambient light, () → double lux
            val w = sensor.readWhite()                                                             // Read raw white channel, () → int counts
            val a = sensor.readAls()                                                               // Read raw ALS, () → int counts
            println("proximity %5d  %8.1f lx  white %5d  als %5d".format(p, lx, w, a))
            Thread.sleep(200)
        }

        /* Calibrate the cancellation: with nothing in front of the sensor the count is
           cross talk from the cover glass; subtracting it makes "no target" read close to 0. */
        println("remove any object in front of the sensor")
        Thread.sleep(3000)
        var sum = 0
        for (i in 0 until 8) sum += sensor.readProximity()
        sensor.setPsCancellation(sum / 8)                                                          // Cancellation, (level 0–65535) → void
        println("cancellation level " + sum / 8)

        /* Close/away window: above the high threshold the PS reports "close", below the
           low threshold "away"; persistence 2 ignores single noisy samples and smart
           persistence keeps the response fast. The ALS window reports a change of the
           room light. */
        sensor.setPsThresholds(300, 1000)                                                          // PS window, (low away, high close) → void
        println("PS window " + sensor.getPsThresholds())                                           // PS window, () → int[] {low, high}
        sensor.setPsPersistence(2)                                                                 // PS persistence, (count 1–4) → void
        sensor.setPsSmartPersistence(true)                                                         // Smart persistence, (on) → void
        sensor.setPsSunlight(true, true, false, false)                                             // Sunlight, (cancel, doubleImmunity, capability1_5x, outputFF) → void
        val als = sensor.readAls()
        sensor.setAlsThresholds(als / 2, minOf(65535, als * 2))                                    // ALS window, (low, high counts) → void
        println("ALS window " + sensor.getAlsThresholds())                                         // ALS window, () → int[] {low, high}
        sensor.setAlsPersistence(4)                                                                // ALS persistence, (count 1/2/4/8) → void
        sensor.setAlsInterruptChannel(false)                                                       // ALS interrupt channel, (white) → void
        sensor.status()                                                                            // Interrupt flags, () → int (clears stale flags)
        sensor.enableInterrupt(ALL)                                                                // Enable sources, (source) → void
        sensor.onInterrupt { flags ->                                                              // Subscribe, (callback(flags), intPin=null) → void
            if ((flags and Vcnl4200Minimal.SOURCE_PS_CLOSE) != 0) println("close: wake the display")
            if ((flags and Vcnl4200Minimal.SOURCE_PS_AWAY) != 0) println("away: dim the display")
            if ((flags and (Vcnl4200Minimal.SOURCE_ALS_HIGH or Vcnl4200Minimal.SOURCE_ALS_LOW)) != 0) {
                println("room light changed")
            }
            if ((flags and Vcnl4200Minimal.FLAG_SUNLIGHT_PROTECT) != 0) println("PS sunlight protection")
            if ((flags and Vcnl4200Minimal.FLAG_PS_SATURATED) != 0) println("PS saturated")
        }
        println("wave a hand in front of the sensor for 15 s")
        Thread.sleep(15000)
        sensor.offInterrupt()                                                                      // Unsubscribe, () → void
        println("pending " + sensor.pollInterrupt())                                               // Pending flags, () → int
        sensor.disableInterrupt(ALL)                                                               // Disable sources, (source) → void

        /* ALS integration times: longer integration gives finer resolution but a
           smaller range. */
        for (ms in intArrayOf(50, 100, 200, 400)) {
            sensor.setAlsIntegrationTime(ms)                                                       // ALS integration time, (milliseconds) → void
            Thread.sleep(ms * 2L)
            System.out.printf("%3d ms  %.4f lx/count  range %7.1f lx  %8.2f lx%n", ms,
                    Vcnl4200Minimal.alsSensitivity(ms), Vcnl4200Minimal.alsMaxRange(ms), sensor.readLux())  // ALS resolution / range, (milliseconds) → double
        }
        sensor.setAlsIntegrationTime(50)

        /* PS resolution and IRED current: 12-bit output saturates at 4095; a higher IRED
           current reaches further but costs current (average = pulse current × duty ratio). */
        for (bits in intArrayOf(12, 16)) {
            sensor.setPsResolution(bits)                                                           // PS resolution, (bits 12/16) → void
            for (ma in intArrayOf(50, 75, 100, 120, 140, 160, 180, 200)) {
                sensor.setLedCurrent(ma)                                                           // IRED current, (milliamperes) → void
                Thread.sleep(50)
                println("%d bit  %3d mA  proximity %5d".format(bits, ma, sensor.readProximity()))
            }
        }
        sensor.setLedCurrent(50)
        sensor.setPsDuty(320)                                                                      // IRED duty, (ratio 160/320/640/1280) → void
        sensor.setPsIntegrationTime(1.5)                                                           // PS integration time, (t) → void
        sensor.setPsMultiPulse(2)                                                                  // Multi-pulse, (count 1/2/4/8) → void

        /* Active force: the PS stays in standby and measures only when triggered, the
           lowest-power way to sample proximity. */
        sensor.setPsActiveForce(true)                                                              // Active-force mode, (on) → void
        for (i in 0 until 5) {
            println("triggered proximity " + sensor.triggerPs())                                   // One PS measurement, () → int counts
            Thread.sleep(500)
        }
        sensor.setPsActiveForce(false)

        /* Logic output: INT follows the close/away state directly, e.g. to gate a
           backlight without the host. */
        sensor.setPsLogicOutput(true)                                                              // Logic-output mode, (on) → void
        println("INT is now a close/away output for 5 s")
        Thread.sleep(5000)
        sensor.setPsLogicOutput(false)

        /* Shut down: both sensors stop measuring; the IRED is off. */
        sensor.psDisable()                                                                         // PS off, () → void
        sensor.alsDisable()                                                                        // ALS off, () → void
        sensor.psEnable()                                                                          // PS on, () → void
        sensor.alsEnable()                                                                         // ALS on, () → void
        sensor.psDisable()
        sensor.alsDisable()
        println("both sensors shut down")
    }
}
