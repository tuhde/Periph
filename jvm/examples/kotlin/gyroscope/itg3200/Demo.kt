///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.ITG3200Full

/**
 * Turn-rate and heading integrator: calibrates at rest, integrates the Z rate at 100 Hz for 10 s, compares
 * the noise at three low-pass settings, reads the data-ready interrupt and exercises sleep and standby.
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, ITG3200Full.DEFAULT_ADDRESS).use { connection -> // open I²C bus, device address, (bus, address=0x68) → I2CConnection
        val s = ITG3200Full(connection) // construct driver, writes the defaults, (connection) → ITG3200Full

        println("WHO_AM_I 0x%02X".format(s.whoAmI()))                                                        // Read WHO_AM_I, () → int
        println("Keep the board still: calibrating...")
        Thread.sleep(500)
        println(s.calibrate(100).toList())                                                                   // Calibrate, (samples) → double[] {x, y, z} °/s
        s.setSampleRate(100.0)                                                                               // Set sample rate, (hz) → void
        println("Rotate the board about Z for 10 s")
        var heading = 0.0                                                                                    // Read angular rates, () → double[] {x, y, z} °/s
        repeat(1000) {
            heading += s.readGyro()[2] * 0.01
            Thread.sleep(10)
        }
        println("heading change %.1f °".format(heading))
        for (bw in intArrayOf(256, 42, 5)) {                                                                 // Set low-pass bandwidth, (bandwidthHz) → void
            s.setDlpf(bw)
            Thread.sleep(50)
            val z = DoubleArray(100) { val v = s.readGyro()[2]; Thread.sleep(10); v }
            val mean = z.average()
            val variance = z.sumOf { (it - mean) * (it - mean) } / 100
            println("%d Hz low-pass: noise %.3f °/s".format(bw, Math.sqrt(variance)))
        }
        println("temperature %.1f °C".format(s.readTemperature()))                                           // Read temperature, () → double °C
        s.configureInterrupt(false, false, true, true)                                                       // Configure INT pin, (activeLow, openDrain, latch, anyReadClear) → void
        s.enableInterrupt(ITG3200Full.SOURCE_DATA_READY)                                                     // Enable source, (source) → void
        s.onInterrupt({ })                                                                                   // Subscribe, (callback[, intPin]) → void
        Thread.sleep(1000)
        s.offInterrupt()                                                                                     // Unsubscribe, () → void
        s.disableInterrupt(ITG3200Full.SOURCE_DATA_READY)                                                    // Disable source, (source) → void
        s.sleep()                                                                                            // Enter sleep mode, () → void
        Thread.sleep(500)
        s.wake()                                                                                             // Leave sleep mode, () → void
        s.setStandby(true, false, false)                                                                     // Set axis standby, (x, y, z) → void
        Thread.sleep(500)
        s.setStandby(false, false, false)
        println(s.readRaw().toList())                                                                        // Read raw counts, () → int[] {x, y, z}
        s.reset()                                                                                            // Reset, () → void
    }
}
