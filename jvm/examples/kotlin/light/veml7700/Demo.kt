///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml7700Full
import it.uhde.periph.chips.light.Veml7700Minimal

/**
 * Demo: daylight logger. Prints the ID, then once per second for 30 s the auto-ranged lux and
 * the WHITE count with the selected gain and integration time; sets a threshold window around
 * the current value with persistence 4 and prints the threshold flags while you cover and
 * uncover the sensor; finally shows the slow refresh of power-saving mode 4 and shuts down.
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Veml7700Minimal.DEFAULT_ADDRESS).use { connection ->                           // open I²C bus, device address, (bus, address=0x10) → I2CConnection
        val sensor = Veml7700Full(connection)                                                      // construct driver, (connection) → Veml7700Full
        println("ID 0x%04X".format(sensor.readId()))                                               // Read the ID register, () → Int

        // --- Daylight logger ---
        // autoRange() picks the gain and integration time that keep the count in 1000–30000,
        // so the same code works from a dark room to direct sunlight.
        repeat(30) {
            val lux = sensor.autoRange()                                                           // Auto range, () → Double lx
            val white = sensor.readWhite()                                                         // Read WHITE count, () → Int
            println("%10.2f lx  white %5d  gain x%s  %d ms".format(lux, white,
                sensor.getGain(), sensor.getIntegrationTime()))                                    // Gain, Integration time, () → Double, Int
            Thread.sleep(1000)
        }

        // --- Threshold window ---
        // The VEML7700 has no interrupt pin: crossing the window sets flags in ALS_INT, which
        // the driver polls. Persistence 4 ignores brief flickers.
        val raw = sensor.readRaw()                                                                 // Read ALS count, () → Int
        sensor.setThresholds(raw / 2, minOf(65535, raw * 2))                                       // Threshold window, (low, high) → Unit
        sensor.setPersistence(4)                                                                   // Persistence, (count) → Unit
        sensor.enableThresholdFlags(true)                                                          // Threshold flags, (enable) → Unit
        val window = sensor.getThresholds()                                                        // Threshold window, () → Thresholds
        println("window ${window.low}..${window.high} counts: cover and uncover the sensor")
        repeat(20) {
            val flags = sensor.readInterruptFlags()                                                // Threshold flags, () → Int
            val state = when {
                flags and Veml7700Full.FLAG_LOW != 0 -> "below"
                flags and Veml7700Full.FLAG_HIGH != 0 -> "above"
                else -> "inside"
            }
            println("count %5d  flags 0x%04X  %s".format(sensor.readRaw(), flags, state))
            Thread.sleep(500)
        }
        sensor.enableThresholdFlags(false)

        // --- Power saving ---
        // Mode 4 refreshes the result only every few seconds and draws a few µA.
        sensor.setPowerSaving(4)                                                                   // Power saving, (mode) → Unit
        println("power-saving mode 4: the value updates every few seconds")
        repeat(10) {
            println("%.2f lx".format(sensor.readLux()))                                            // Read illuminance, () → Double lx
            Thread.sleep(1000)
        }
        sensor.setPowerSaving(4, false)

        // --- Shutdown ---
        // In shutdown the sensor draws 0.5 µA and keeps the last value readable.
        sensor.shutdown()                                                                          // Shut down, () → Unit
        println("shut down, last value %.2f lx".format(sensor.readLux()))
    }
}
