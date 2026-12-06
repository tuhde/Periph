///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml7700Full
import it.uhde.periph.chips.light.Veml7700Minimal

/**
 * Complete example: exercise every method of Veml7700Full — lux, raw and WHITE counts, gain,
 * integration time, persistence, threshold window and flags, power saving, shutdown/wake,
 * device ID and auto-ranging.
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Veml7700Minimal.DEFAULT_ADDRESS).use { connection ->                           // open I²C bus, device address, (bus, address=0x10) → I2CConnection
        val sensor = Veml7700Full(connection)                                                      // construct driver, (connection) → Veml7700Full
                                                                                                   // checks ID, gain ×1, 100 ms, powered on

        println("id 0x%04X".format(sensor.readId()))                                               // Read the ID register, () → Int
                                                                                                   // 0xC481 for the 0x10 part
        println("%.2f lx".format(sensor.readLux()))                                                // Read illuminance, () → Double lx
                                                                                                   // raw × resolution, linear
        println("raw ${sensor.readRaw()}")                                                         // Read ALS count, () → Int
                                                                                                   // 0–65535
        println("white ${sensor.readWhite()}")                                                     // Read WHITE count, () → Int
                                                                                                   // 0–65535, no lux conversion
        println("resolution ${sensor.resolution()}")                                               // Resolution, () → Double lx per count
                                                                                                   // 0.0672 at gain ×1, 100 ms

        sensor.setGain(2.0)                                                                        // Gain, (gain 0.125/0.25/1/2) → Unit
                                                                                                   // waits two integration times
        println("gain ${sensor.getGain()}")                                                        // Gain, () → Double
                                                                                                   // current ALS_GAIN
        sensor.setIntegrationTime(200)                                                             // Integration time, (ms 25/50/100/200/400/800) → Unit
                                                                                                   // waits two integration times
        println("integration ${sensor.getIntegrationTime()} ms")                                   // Integration time, () → Int ms
                                                                                                   // current ALS_IT
        sensor.setGain(1.0)                                                                        // Gain, (gain) → Unit
                                                                                                   // back to the default
        sensor.setIntegrationTime(100)                                                             // Integration time, (ms) → Unit
                                                                                                   // back to the default

        sensor.setPersistence(4)                                                                   // Persistence, (count 1/2/4/8) → Unit
                                                                                                   // crossings needed before a flag is set
        sensor.setThresholds(100, 20000)                                                           // Threshold window, (low, high) → Unit
                                                                                                   // raw counts, ALS_WL / ALS_WH
        println(sensor.getThresholds())                                                            // Threshold window, () → Thresholds(low, high)
                                                                                                   // raw counts
        sensor.enableThresholdFlags(true)                                                          // Threshold flags, (enable) → Unit
                                                                                                   // ALS_INT_EN; no interrupt pin
        Thread.sleep(500)
        println("flags 0x%04X".format(sensor.readInterruptFlags()))                                // Threshold flags, () → Int
                                                                                                   // 0x8000 low, 0x4000 high
        sensor.enableThresholdFlags(false)                                                         // Threshold flags, (enable) → Unit
                                                                                                   // flags off again

        sensor.setPowerSaving(2)                                                                   // Power saving, (mode 1–4, enable = true) → Unit
                                                                                                   // refresh 1100 ms at 100 ms integration
        sensor.setPowerSaving(2, false)                                                            // Power saving, (mode, enable) → Unit
                                                                                                   // back to continuous measurement

        sensor.shutdown()                                                                          // Shut down, () → Unit
                                                                                                   // ALS_SD = 1, 0.5 µA, last data kept
        sensor.wake()                                                                              // Wake, () → Unit
                                                                                                   // ALS_SD = 0, waits one integration time

        println("auto %.2f lx".format(sensor.autoRange()))                                         // Auto range, () → Double lx
                                                                                                   // keeps the count within 1000–30000
    }
}
