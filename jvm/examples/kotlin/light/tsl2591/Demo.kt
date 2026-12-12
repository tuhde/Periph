///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Tsl2591Full
import it.uhde.periph.chips.light.Tsl2591Minimal

// Demo: a wide-range light meter. Prints the ID, reads raw counts and lux once a second for
// 15 s at medium gain, auto-gains while you cover and uncover the sensor, compares the lux
// estimate across all gains and three integration times, sets a threshold window with
// persistence 3 and reports the lux whenever it is left, shows the no-persist interrupt, forced
// interrupts, sleep-after-interrupt, power control and reset.

fun gainName(gain: Int): String = when (gain) {
    Tsl2591Minimal.GAIN_LOW -> "low"
    Tsl2591Minimal.GAIN_MEDIUM -> "medium"
    Tsl2591Minimal.GAIN_HIGH -> "high"
    else -> "max"
}

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Tsl2591Minimal.DEFAULT_ADDRESS).use { connection ->                         // open I²C bus, device address, (bus, address=0x29) → I2CConnection
        val sensor = Tsl2591Full(connection)                                                       // construct driver, (connection) → Tsl2591Full
        println("ID 0x%02X".format(sensor.deviceId()))                                             // Read the ID register, () → Int

        // --- Light meter at the default medium gain ---
        // Medium gain and 100 ms suit indoor light; both channels are read in one
        // block so the pair always belongs to the same integration.
        repeat(15) {
            val (ch0, ch1) = sensor.readRaw()                                                      // Read both channels, () → Pair(ch0, ch1)
            val lux = sensor.read()                                                                // Read illuminance, () → Double lux
            println("ch0 %5d  ch1 %5d  %9.2f lx".format(ch0, ch1, lux))
            Thread.sleep(1000)
        }

        // --- Auto-gain: cover and uncover the sensor ---
        // The gain steps up in darkness and down in bright light until channel 0
        // lies between 100 and 30 000 counts.
        repeat(10) {
            val gain = sensor.autoGain()                                                           // Auto-gain, (minCount=100, maxCount=30000) → Int
            val lux = sensor.readLux()                                                             // Read illuminance, () → Double lux
            println("gain %-6s  %.1f s  %9.2f lx".format(gainName(gain), sensor.integrationTime(), lux))  // Integration time, () → Double s
            Thread.sleep(1000)
        }

        // --- Compare the lux estimate across settings on a constant light ---
        // Every gain/integration pair should give about the same lux; saturated
        // settings are reported instead of a meaningless value.
        for (atime in intArrayOf(Tsl2591Minimal.ATIME_100MS, Tsl2591Minimal.ATIME_200MS, Tsl2591Minimal.ATIME_400MS)) {
            sensor.setIntegrationTime(atime)                                                       // Set integration time, (atime 0–5) → Unit
            for (gain in intArrayOf(Tsl2591Minimal.GAIN_LOW, Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Minimal.GAIN_HIGH, Tsl2591Minimal.GAIN_MAX)) {
                sensor.setGain(gain)                                                               // Set ADC gain, (gain) → Unit
                val (ch0, ch1) = sensor.readRaw()                                                  // Read both channels, () → Pair(ch0, ch1)
                val ms = (sensor.getIntegrationTime() + 1) * 100                                   // Current integration setting, () → Int
                try {
                    val lux = sensor.readLux()                                                     // Read illuminance, () → Double lux
                    val calc = sensor.luxFromRaw(ch0, ch1, gain, atime)                            // Lux from counts, (ch0, ch1, gain, atime) → Double lux
                    println("%d ms  %-6s  %9.2f lx  (formula %9.2f)".format(ms, gainName(sensor.getGain()), lux, calc))  // Current gain, () → Int
                } catch (e: Tsl2591Minimal.SaturatedException) {
                    println("%d ms  %-6s  saturated".format(ms, gainName(gain)))
                }
            }
        }
        sensor.setIntegrationTime(Tsl2591Minimal.ATIME_100MS)
        sensor.setGain(Tsl2591Minimal.GAIN_MEDIUM)

        // --- Alarm: report the lux whenever the window is left ---
        // A window of ±50 % around the current channel-0 count with persistence 3
        // ignores short flickers; cover the sensor to trigger it.
        val ch0 = sensor.readRaw().first
        val low = ch0 / 2
        val high = minOf(65535, ch0 * 3 / 2)
        sensor.setThresholds(low, high)                                                            // Set persist window, (low, high, noPersist=false) → Unit
        sensor.setPersistence(3)                                                                   // Persist filter, (cycles 0–60) → Unit
        sensor.clearInterrupt(both = true)                                                         // Clear interrupts, (noPersist=false, both=false) → Unit
        sensor.enableInterrupt(Tsl2591Full.SOURCE_ALS)                                             // Enable interrupt source, (source) → Unit
        sensor.onInterrupt {                                                                       // Subscribe, (intPin=null, callback(status)) → Unit
            println("left window: %.2f lx".format(sensor.readLux()))
        }
        println("cover the sensor now")
        Thread.sleep(10000)
        sensor.offInterrupt()                                                                      // Unsubscribe, () → Unit
        repeat(5) {
            println("pending 0x%02X".format(sensor.pollInterrupt()))                               // Pending sources, () → Int
            Thread.sleep(1000)
        }
        sensor.disableInterrupt(Tsl2591Full.SOURCE_ALS)                                            // Disable interrupt source, (source) → Unit

        // --- No-persist interrupt ---
        // The no-persist window fires after a single integration outside it.
        sensor.setThresholds(low, high, noPersist = true)                                          // Set no-persist window, (low, high, noPersist=true) → Unit
        sensor.enableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST)                                      // Enable interrupt source, (source) → Unit
        println("cover the sensor briefly")
        repeat(5) {
            println("no-persist pending ${sensor.status().npintr}")                                // Decoded status, () → Status
            Thread.sleep(1000)
        }
        sensor.clearInterrupt(noPersist = true)                                                    // Clear interrupts, (noPersist=false, both=false) → Unit
        sensor.disableInterrupt(Tsl2591Full.SOURCE_NO_PERSIST)                                     // Disable interrupt source, (source) → Unit

        // --- Forced interrupt and sleep-after-interrupt ---
        // 0xE4 sets both interrupt flags by software; with SAI set the chip powers
        // down after an interrupt cycle until the interrupt is cleared.
        sensor.forceInterrupt()                                                                    // Force an interrupt, () → Unit
        println("forced ${sensor.status()}")                                                       // Decoded status, () → Status
        sensor.clearInterrupt(both = true)                                                         // Clear interrupts, (noPersist=false, both=false) → Unit
        sensor.setSleepAfterInterrupt(true)                                                        // Sleep after interrupt, (enabled) → Unit
        sensor.setSleepAfterInterrupt(false)                                                       // Sleep after interrupt, (enabled) → Unit

        // --- Power control and reset ---
        // disable() powers the chip down; enable() restarts conversion and the first
        // reading waits one integration. reset() restores the Minimal defaults.
        sensor.disable()                                                                           // Power down, () → Unit
        println("valid after disable ${sensor.dataValid()}")                                       // Integration complete, () → Boolean
        sensor.enable()                                                                            // Power up, () → Unit
        println("%.2f lx".format(sensor.read()))                                                   // Read illuminance, () → Double lux
        sensor.reset()                                                                             // Reset the chip, () → Unit
        println("after reset gain ${gainName(sensor.getGain())} atime ${sensor.getIntegrationTime()}")  // Current settings, () → Int
    }
}
