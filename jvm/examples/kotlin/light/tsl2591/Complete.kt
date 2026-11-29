///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-kotlin:1.6.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Tsl2591Full
import it.uhde.periph.chips.light.Tsl2591Minimal

// Complete example: exercise every method in the public API. Reads lux and the raw channel
// counts, changes gain and integration time, auto-gains, computes lux from raw counts, reads
// the status, programs both threshold windows, persistence and sleep-after-interrupt, uses the
// special-function interrupt commands and interrupt delivery, then powers down, up and resets.
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Tsl2591Minimal.DEFAULT_ADDRESS).use { connection ->                         // open I²C bus, device address, (bus, address=0x29) → I2CConnection
        val sensor = Tsl2591Full(connection)                                                       // construct driver, (connection) → Tsl2591Full
        // checks ID 0x50, CONFIG ← 0x10 (medium, 100 ms), ENABLE ← 0x03, waits for AVALID

        println("ID 0x%02X".format(sensor.deviceId()))                                             // Read the ID register, () → Int
        // 0x50 for the TSL2591 / TSL25911
        println(sensor.read())                                                                     // Read illuminance, () → Double lux
        // throws SaturatedException on a saturated channel
        println(sensor.readLux())                                                                  // Read illuminance, () → Double lux
        // same as read()
        val (ch0, ch1) = sensor.readRaw()                                                          // Read both channels, () → Pair(ch0, ch1)
        // one block read at 0xB4: ch0 visible+IR, ch1 IR
        println("$ch0 $ch1")
        println(sensor.luxFromRaw(ch0, ch1, Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Minimal.ATIME_100MS))  // Lux from counts, (ch0, ch1, gain, atime) → Double lux
        // pure computation of the ams formula, no bus access
        println(Tsl2591Minimal.calculateLux(ch0, ch1, Tsl2591Minimal.GAIN_MEDIUM, Tsl2591Minimal.ATIME_100MS))  // Lux from counts, (ch0, ch1, gain, atime) → Double lux
        // companion form of luxFromRaw()
        println(Tsl2591Minimal.saturationCount(Tsl2591Minimal.ATIME_100MS))                        // Full-scale count, (atime) → Int
        // 36863 at 100 ms, 65535 at 200 ms and longer

        sensor.setGain(Tsl2591Minimal.GAIN_HIGH)                                                   // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → Unit
        // ≈ 428×; restarts the integration
        println(sensor.getGain())                                                                  // Current gain, () → Int
        // GAIN_LOW 0x00 … GAIN_MAX 0x30
        sensor.setIntegrationTime(Tsl2591Minimal.ATIME_300MS)                                      // Set integration time, (atime 0–5) → Unit
        // 300 ms; restarts the integration
        println(sensor.getIntegrationTime())                                                       // Current integration setting, () → Int
        // ATIME_100MS 0 … ATIME_600MS 5
        println(sensor.integrationTime())                                                          // Integration time, () → Double s
        // (ATIME + 1) × 0.1
        println(sensor.autoGain())                                                                 // Auto-gain, (minCount=100, maxCount=30000) → Int
        // steps the gain until ch0 lies within the limits
        sensor.setIntegrationTime(Tsl2591Minimal.ATIME_100MS)

        println(sensor.dataValid())                                                                // Integration complete, () → Boolean
        // STATUS.AVALID
        println(sensor.status())                                                                   // Decoded status, () → Status
        // avalid, aint, npintr

        sensor.setThresholds(100, 20000)                                                           // Set persist window, (low, high counts, noPersist=false) → Unit
        // AILT/AIHT, compared with channel 0
        sensor.setThresholds(50, 30000, noPersist = true)                                          // Set no-persist window, (low, high, noPersist=true) → Unit
        // NPAILT/NPAIHT, bypasses the persist filter
        sensor.setPersistence(3)                                                                   // Persist filter, (cycles 0–60) → Unit
        // 3 consecutive out-of-range cycles raise AINT
        sensor.setSleepAfterInterrupt(false)                                                       // Sleep after interrupt, (enabled) → Unit
        // ENABLE.SAI: power down after an interrupt cycle
        sensor.enableInterrupt(Tsl2591Full.SOURCE_ALS)                                             // Enable interrupt source, (source) → Unit
        // ENABLE.AIEN drives INT on AINT
        sensor.forceInterrupt()                                                                    // Force an interrupt, () → Unit
        // special function 0xE4 sets AINT and NPINTR
        println(sensor.pollInterrupt())                                                            // Pending sources, () → Int
        // reads STATUS and clears what it reports
        sensor.clearInterrupt(both = true)                                                         // Clear interrupts, (noPersist=false, both=false) → Unit
        // 0xE6 ALS, 0xEA no-persist, 0xE7 both
        sensor.onInterrupt { s -> println("interrupt 0x%02X".format(s)) }                          // Subscribe, (intPin=null, callback(status)) → Unit
        // falling edge on INT, or a polling thread once per integration
        Thread.sleep(10000)
        sensor.offInterrupt()                                                                      // Unsubscribe, () → Unit
        sensor.disableInterrupt(Tsl2591Full.SOURCE_ALS or Tsl2591Full.SOURCE_NO_PERSIST)           // Disable interrupt sources, (source) → Unit
        // clears ENABLE.AIEN / NPIEN

        sensor.disable()                                                                           // Power down, () → Unit
        // ENABLE.PON = AEN = 0
        sensor.enable()                                                                            // Power up, () → Unit
        // ENABLE.PON | AEN; first data after one integration
        sensor.setGain(Tsl2591Minimal.GAIN_LOW)
        sensor.reset()                                                                             // Reset the chip, () → Unit
        // CONFIG.SRESET, then the Minimal defaults again
        println(sensor.read())
    }
}
